package co.id.lintasarta.tagpollinginventory.export

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import co.id.lintasarta.tagpollinginventory.data.local.AppDatabase
import co.id.lintasarta.tagpollinginventory.data.model.Pole
import co.id.lintasarta.tagpollinginventory.data.model.SharePointInspection
import co.id.lintasarta.tagpollinginventory.data.model.TagStatus
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.UUID

data class SharePointInspectionBatch(
    val id: String,
    val relativeFolder: String,
    val inspectionCount: Int,
    val photoCount: Int,
    val missingPhotoInspectionCount: Int,
    val undatedInspectionCount: Int
)

class SharePointInspectionExporter(private val context: Context, private val db: AppDatabase) {
    private val dao = db.inventoryDao()
    private val archive = File(context.filesDir, "sharepoint-inspections")
    private val batchMutex = Mutex()

    suspend fun saveInspection(pole: Pole, capturedAt: String, savePole: suspend () -> Unit) {
        batchMutex.withLock {
            val inspection = snapshot(pole, UUID.randomUUID().toString(), capturedAt)
            db.withTransaction {
                savePole()
                dao.insertSharePointInspection(inspection)
            }
        }
    }

    suspend fun prepareBatch(): SharePointInspectionBatch =
        withContext(Dispatchers.IO) {
            batchMutex.withLock {
                val undatedCount = backfillLegacyInspections(dao.getAllPolesSync())
                val pending = dao.getPendingSharePointInspections()
                val missingCount = pending.count { !it.hasAvailablePhotos() }
                val existingBatchId = pending.firstNotNullOfOrNull { it.batchId }
                val batchId = existingBatchId ?: "${LocalDate.now()}-${UUID.randomUUID().toString().take(8)}"
                val inspections = if (existingBatchId != null) {
                    pending.filter { it.batchId == batchId }
                } else {
                    pending.filter { it.hasAvailablePhotos() }
                }
                check(inspections.isNotEmpty()) {
                    if (missingCount > 0) "$missingCount inspeksi menunggu foto asli yang belum ditemukan."
                    else if (undatedCount > 0) "$undatedCount inspeksi lama belum memiliki waktu pengambilan."
                    else "Tidak ada inspeksi yang menunggu unggah."
                }
                check(inspections.all { it.hasAvailablePhotos() }) {
                    "Foto asli untuk batch $batchId belum lengkap. Pulihkan foto sebelum mencoba lagi."
                }

                if (existingBatchId == null) {
                    db.withTransaction {
                        inspections.forEach { dao.assignSharePointBatch(it.captureId, batchId) }
                    }
                }

                val folder = "Download/RNIMS/$batchId"
                val gson = GsonBuilder().setPrettyPrinting().create()
                val segmentMap = mutableMapOf<String, JsonArray>()

                for (inspection in inspections) {
                    for ((name, path) in inspection.photoNames.zip(inspection.photoPaths)) {
                        if (!PublicDownloadsExporter.doesPublicFileExist(context, null, folder, name)) {
                            PublicDownloadsExporter.copyPhotoRawOverwrite(context, folder, name, File(path))
                                .getOrThrow()
                        }
                    }
                    try {
                        val obj = JsonParser.parseString(inspection.jsonContent).asJsonObject
                        val attributes = obj.getAsJsonObject("attributes")
                        val segmentId = attributes.get("segment_id")?.asString ?: "UNKNOWN_SEGMENT"
                        
                        val array = segmentMap.getOrPut(segmentId) { JsonArray() }
                        array.add(obj)
                    } catch (e: Exception) {
                        Log.e("SharePoint", "Gagal memproses JSON untuk inspeksi ${inspection.captureId}", e)
                    }
                }
                
                for ((segmentId, polesArray) in segmentMap) {
                    val segmentWrapper = JsonObject().apply {
                        addProperty("schema_version", 2)
                        addProperty("segment_id", segmentId)
                        addProperty("batch_id", batchId)
                        addProperty("exported_at", OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                        addProperty("total_poles", polesArray.size())
                        add("poles", polesArray)
                    }
                    val safeSegmentId = segmentId.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "SEGMENT" }
                    val jsonName = "${safeSegmentId}_${batchId}.json"
                    if (!PublicDownloadsExporter.doesPublicFileExist(context, null, folder, jsonName)) {
                        PublicDownloadsExporter.writeJsonOverwrite(context, folder, jsonName, gson.toJson(segmentWrapper))
                            .getOrThrow()
                    }
                }

                SharePointInspectionBatch(
                    batchId, folder, inspections.size, inspections.sumOf { it.photoNames.size }, missingCount,
                    undatedCount
                )
            }
        }

    suspend fun confirmBatch(batchId: String) {
        batchMutex.withLock { dao.confirmSharePointBatch(batchId) }
    }

    suspend fun clearInspections() {
        batchMutex.withLock {
            dao.clearSharePointInspections()
            archive.listFiles()?.forEach { it.delete() }
        }
    }

    private suspend fun backfillLegacyInspections(poles: Collection<Pole>): Int {
        val recordedPoleIds = dao.getSharePointInspectionPoleIds().toSet()
        var undatedCount = 0
        for (pole in poles) {
            if (pole.id in recordedPoleIds || pole.syncStatus == "DRAFT") continue
            if (pole.capturedTimestamp.isBlank() && pole.status != TagStatus.MISSING) continue
            val photoName = originalPhotoPaths(pole).firstOrNull()?.let { File(it).name }
            val capturedAt = try {
                OffsetDateTime.parse(pole.capturedTimestamp).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            } catch (_: DateTimeParseException) {
                val timestamp = pole.capturedTimestamp.replace('—', '-').replace('–', '-')
                SegmentJsonExporter.deriveTimestampIso(photoName, timestamp, "")
            }
            if (capturedAt.isBlank()) {
                undatedCount++
                continue
            }
            val legacyKey = "rnims-legacy:${pole.id}:$capturedAt"
            val captureId = UUID.nameUUIDFromBytes(legacyKey.toByteArray(Charsets.UTF_8)).toString()
            dao.insertSharePointInspection(snapshot(pole, captureId, capturedAt))
        }
        return undatedCount
    }

    private fun snapshot(pole: Pole, captureId: String, capturedAt: String): SharePointInspection {
        val sourcePaths = originalPhotoPaths(pole)
        val photoNames = sourcePaths.indices.map { index ->
            "${captureId}_${(index + 1).toString().padStart(2, '0')}.jpg"
        }
        // Keep the captured bytes available if the pole is retagged or its active photos are cleaned up.
        val photoPaths = photoNames.zip(sourcePaths).map { (name, sourcePath) ->
            val source = File(sourcePath)
            val destination = File(archive, name)
            if (!source.isFile || source.length() == 0L) {
                sourcePath
            } else {
                try {
                    archive.mkdirs()
                    source.copyTo(destination, overwrite = true)
                    destination.absolutePath
                } catch (error: IOException) {
                    destination.delete()
                    Log.w("SharePointInspection", "Gagal mengarsipkan foto $name", error)
                    sourcePath
                }
            }
        }
        val attributes = linkedMapOf(
            "segment_id" to pole.segmentId,
            "route_name" to pole.routeName,
            "po_id" to pole.poId,
            "sequence" to pole.sequence,
            "asset_class" to pole.assetClass,
            "material" to pole.assetType,
            "height" to pole.height,
            "ownership" to pole.ownership.name.lowercase(Locale.ROOT),
            "accuracy" to pole.accuracy,
            "raw_latitude" to pole.rawLatitude,
            "raw_longitude" to pole.rawLongitude,
            "tag_number" to pole.tagNumber,
            "has_fo_cable" to pole.hasFoCable,
            "cable_condition" to pole.cableCondition.name.lowercase(Locale.ROOT),
            "equipment" to pole.equipment.sorted(),
            "note" to pole.notes,
            "status" to pole.status.name.lowercase(Locale.ROOT),
            "match_status" to pole.matchStatus,
            "is_safety_deferred" to pole.isSafetyDeferred,
            "safety_deferral_reason" to pole.safetyDeferralReason,
            "missing_reason" to pole.missingReason
        )
        val json = gson.toJson(
            linkedMapOf(
                "schema_version" to 1,
                "capture_id" to captureId,
                "asset_id" to pole.effectiveAssetUid,
                "asset_type" to "pole",
                "captured_at" to capturedAt,
                "location" to mapOf("latitude" to pole.latitude, "longitude" to pole.longitude),
                "condition" to pole.condition.name.lowercase(Locale.ROOT),
                "attributes" to attributes,
                "photos" to photoNames
            )
        )
        return SharePointInspection(captureId, pole.id, json, photoNames, photoPaths)
    }

    private fun originalPhotoPaths(pole: Pole): List<String> =
        (pole.photoPaths + listOfNotNull(pole.photoPath)).filter { it.isNotBlank() }.distinct()

    private fun SharePointInspection.hasAvailablePhotos(): Boolean = photoPaths.all { path ->
        val file = File(path)
        file.isFile && file.length() > 0L
    }

    private companion object {
        val gson = GsonBuilder().setPrettyPrinting().create()
    }
}
