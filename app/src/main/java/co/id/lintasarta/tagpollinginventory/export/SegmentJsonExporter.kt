package co.id.lintasarta.tagpollinginventory.export

import android.graphics.BitmapFactory
import co.id.lintasarta.tagpollinginventory.camera.calculateFileSha256
import co.id.lintasarta.tagpollinginventory.data.auth.UserSessionManager
import co.id.lintasarta.tagpollinginventory.data.model.PhotoSyncRecordEntity
import co.id.lintasarta.tagpollinginventory.data.model.Pole
import co.id.lintasarta.tagpollinginventory.data.model.SegmentEntity
import co.id.lintasarta.tagpollinginventory.data.model.SegmentJsonSyncEntity
import com.google.gson.GsonBuilder
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SegmentExportSurveyor(
    val displayName: String,
    val username: String,
    val userSlug: String,
    val email: String,
    val deviceModel: String,
    val deviceShortId: String,
    val areaId: Int,
    val areaCode: String,
    val areaName: String,
    val appVersion: String = "1.0"
)

data class PolePhotoAsset(
    val index: Int,
    val poleId: String,
    val segmentId: String,
    val fileName: String,
    val relativePath: String,
    val localFile: File,
    val fileSizeBytes: Long,
    val resolution: String,
    val sha256: String
) {
    val recordKey: String
        get() = buildPhotoRecordKey(segmentId, poleId, fileName)

    companion object {
        fun buildPhotoRecordKey(segmentId: String, poleId: String, fileName: String): String {
            return "$segmentId::$poleId::$fileName"
        }
    }
}

data class PhotoDeltaPlan(
    val toExport: List<PolePhotoAsset>,
    val skippedUnchanged: List<PolePhotoAsset>
)

data class SegmentExportPackage(
    val segmentId: String,
    val areaCode: String,
    val jsonFileName: String,
    val publicRelativeFolder: String,
    val publicImagesRelativeFolder: String,
    val jsonContent: String,
    val snapshotSha256: String,
    val exportedAtIso: String,
    val polesCount: Int,
    val totalPhotosCount: Int,
    val allPhotos: List<PolePhotoAsset>,
    val photoDelta: PhotoDeltaPlan
)

enum class SegmentSyncUiState {
    NOT_EXPORTED,
    NEEDS_UPDATE,
    EXPORTED_READY,
    UPLOADED_CONFIRMED
}

data class SegmentJsonSyncSummary(
    val segmentId: String,
    val segmentName: String,
    val routeLabel: String,
    val areaCode: String,
    val jsonFileName: String,
    val publicRelativeFolder: String,
    val polesCount: Int,
    val totalPhotosCount: Int,
    val totalPhotosSizeBytes: Long,
    val exportedPhotosCount: Int,
    val uploadedPhotosCount: Int,
    val pendingPhotosCount: Int,
    val uiState: SegmentSyncUiState,
    val lastExportedAtIso: String?,
    val lastUploadedAtIso: String?
)

data class SegmentJsonExportResult(
    val segmentId: String,
    val jsonFileName: String,
    val publicRelativeFolder: String,
    val polesCount: Int,
    val totalPhotosCount: Int,
    val newPhotosExported: Int,
    val skippedUnchangedPhotos: Int,
    val failedPhotosCount: Int,
    val exportedAtIso: String,
    val jsonUriString: String
)

/**
 * Builder murni untuk paket JSON per segmen dan rencana delta foto tanpa kompresi.
 * Foto tidak pernah dikodekan ulang sehingga resolusi, byte asli, dan EXIF GPS/SHA-256 tetap utuh.
 */
object SegmentJsonExporter {

    private val prettyGson = GsonBuilder().serializeNulls().setPrettyPrinting().create()
    private val compactGson = GsonBuilder().serializeNulls().create()

    fun buildJsonFileName(segmentId: String, userSlug: String, deviceShortId: String): String {
        val cleanSeg = sanitizeSegmentPart(segmentId)
        val cleanUser = UserSessionManager.sanitizeSlug(userSlug)
        val cleanDev = deviceShortId.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "").ifBlank { "dev0" }
        return "${cleanSeg}_${cleanUser}_${cleanDev}.json"
    }

    fun buildPublicRelativeFolder(areaCode: String, segmentId: String): String {
        val cleanArea = sanitizePathPart(areaCode).uppercase(Locale.ROOT).ifBlank { "MPO" }
        val cleanSeg = sanitizeSegmentPart(segmentId)
        return "Download/RNIMS/$cleanArea/$cleanSeg"
    }

    fun sanitizeSegmentPart(segmentId: String): String {
        return segmentId.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "SEGMENT" }
    }

    fun sanitizePathPart(value: String): String {
        return value.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "MPO" }
    }

    fun computeStringSha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun computeSnapshotSha256(
        segmentId: String,
        poles: List<Pole>,
        resolvePhotoMeta: (File) -> Pair<String, String> = ::defaultPhotoMeta
    ): String {
        val sortedPoles = poles.sortedWith(compareBy<Pole> { it.sequence }.thenBy { it.effectiveAssetUid })
        val poleInputs = sortedPoles.map { pole ->
            val photos = collectPolePhotos(segmentId, pole, resolvePhotoMeta)
            linkedMapOf<String, Any?>(
                "id" to pole.id,
                "pole_code" to pole.effectiveAssetUid,
                "sequence" to pole.sequence,
                "asset_class" to pole.assetClass,
                "asset_type" to pole.assetType,
                "pole_type" to pole.type.displayName,
                "height" to pole.height,
                "condition" to pole.condition.displayName,
                "ownership" to pole.ownership.displayName,
                "latitude" to pole.latitude,
                "longitude" to pole.longitude,
                "accuracy" to pole.accuracy,
                "has_fo_cable" to pole.hasFoCable,
                "cable_condition" to pole.cableCondition.displayName,
                "equipment" to pole.equipment.sorted(),
                "tag_number" to pole.tagNumber,
                "notes" to pole.notes,
                "status" to pole.status.displayName,
                "match_status" to pole.matchStatus,
                "is_existing_pole" to pole.isExistingPole,
                "is_location_locked" to pole.isLocationLocked,
                "is_safety_deferred" to pole.isSafetyDeferred,
                "safety_deferral_reason" to pole.safetyDeferralReason,
                "missing_reason" to pole.missingReason,
                "timestamp" to pole.capturedTimestamp,
                "photos" to photos.map { asset -> "${asset.fileName}:${asset.sha256}" }
            )
        }
        return computeStringSha256(compactGson.toJson(poleInputs))
    }

    fun collectPolePhotos(
        segmentId: String,
        pole: Pole,
        resolvePhotoMeta: (File) -> Pair<String, String> = ::defaultPhotoMeta
    ): List<PolePhotoAsset> {
        val rawPaths = (pole.photoPaths + listOfNotNull(pole.photoPath))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val result = mutableListOf<PolePhotoAsset>()
        var idx = 1
        for (path in rawPaths) {
            val file = File(path)
            if (!file.exists() || !file.isFile || file.length() <= 0L) continue
            val (sha, res) = resolvePhotoMeta(file)
            result.add(
                PolePhotoAsset(
                    index = idx++,
                    poleId = pole.id,
                    segmentId = segmentId,
                    fileName = file.name,
                    relativePath = "images/${file.name}",
                    localFile = file,
                    fileSizeBytes = file.length(),
                    resolution = res,
                    sha256 = sha
                )
            )
        }
        return result
    }

    fun computePhotoDelta(
        assets: List<PolePhotoAsset>,
        existingRecordsByKey: Map<String, PhotoSyncRecordEntity>,
        forceReexportAll: Boolean,
        publicFileExists: (PhotoSyncRecordEntity) -> Boolean
    ): PhotoDeltaPlan {
        if (forceReexportAll) {
            return PhotoDeltaPlan(toExport = assets, skippedUnchanged = emptyList())
        }
        val toExport = mutableListOf<PolePhotoAsset>()
        val skipped = mutableListOf<PolePhotoAsset>()
        for (asset in assets) {
            val existing = existingRecordsByKey[asset.recordKey]
            val alreadySynced = existing != null &&
                existing.photoSha256 == asset.sha256 &&
                (existing.syncState == "EXPORTED" || existing.syncState == "UPLOADED") &&
                publicFileExists(existing)
            if (alreadySynced) {
                skipped.add(asset)
            } else {
                toExport.add(asset)
            }
        }
        return PhotoDeltaPlan(toExport = toExport, skippedUnchanged = skipped)
    }

    fun buildSegmentExportPackage(
        segment: SegmentEntity?,
        segmentId: String,
        poles: List<Pole>,
        surveyor: SegmentExportSurveyor,
        existingRecordsByKey: Map<String, PhotoSyncRecordEntity>,
        forceReexportAll: Boolean = false,
        exportedAtIso: String = currentIsoTimestamp(),
        publicFileExists: (PhotoSyncRecordEntity) -> Boolean = { true },
        resolvePhotoMeta: (File) -> Pair<String, String> = ::defaultPhotoMeta
    ): SegmentExportPackage {
        val sortedPoles = poles.sortedWith(compareBy<Pole> { it.sequence }.thenBy { it.effectiveAssetUid })
        val jsonFileName = buildJsonFileName(segmentId, surveyor.userSlug, surveyor.deviceShortId)
        val publicFolder = buildPublicRelativeFolder(surveyor.areaCode, segmentId)
        val publicImagesFolder = "$publicFolder/images"

        val polePhotosMap = linkedMapOf<String, List<PolePhotoAsset>>()
        val allPhotos = mutableListOf<PolePhotoAsset>()
        for (pole in sortedPoles) {
            val assets = collectPolePhotos(segmentId, pole, resolvePhotoMeta)
            polePhotosMap[pole.id] = assets
            allPhotos.addAll(assets)
        }

        val uniqueAssets = allPhotos.distinctBy { it.recordKey }
        val deltaPlan = computePhotoDelta(
            assets = uniqueAssets,
            existingRecordsByKey = existingRecordsByKey,
            forceReexportAll = forceReexportAll,
            publicFileExists = publicFileExists
        )

        val toExportKeys = deltaPlan.toExport.map { it.recordKey }.toSet()
        val pendingCountAfterJson = deltaPlan.toExport.size

        val polePayloads = sortedPoles.map { pole ->
            val assets = polePhotosMap[pole.id].orEmpty()
            val primaryAsset = assets.firstOrNull()
            val tsIso = deriveTimestampIso(primaryAsset?.fileName, pole.capturedTimestamp.ifBlank { pole.timestamp }, exportedAtIso)
            val poleCode = pole.effectiveAssetUid
            val photosArray = assets.map { asset ->
                val existingState = existingRecordsByKey[asset.recordKey]?.syncState
                val plannedStatus = if (asset.recordKey in toExportKeys) {
                    "EXPORTED"
                } else {
                    existingState ?: "EXPORTED"
                }
                linkedMapOf<String, Any?>(
                    "index" to asset.index,
                    "filename" to asset.fileName,
                    "relative_path" to asset.relativePath,
                    "file_size_bytes" to asset.fileSizeBytes,
                    "resolution" to asset.resolution.ifBlank { null },
                    "sha256" to asset.sha256,
                    "upload_status" to plannedStatus
                )
            }

            linkedMapOf<String, Any?>(
                "id" to pole.id,
                "capture_id" to pole.id,
                "asset_uid" to poleCode,
                "pole_code" to poleCode,
                "segment_id" to pole.segmentId,
                "route_name" to (segment?.name ?: pole.routeName),
                "po_id" to (segment?.poId?.ifBlank { pole.poId } ?: pole.poId),
                "sequence" to pole.sequence,
                "asset_class" to pole.assetClass,
                "asset_type" to pole.assetType,
                "pole_type" to pole.type.displayName,
                "height" to pole.height,
                "condition" to pole.condition.displayName,
                "ownership" to pole.ownership.displayName,
                "latitude" to pole.latitude,
                "longitude" to pole.longitude,
                "raw_latitude" to (pole.rawLatitude ?: pole.latitude),
                "raw_longitude" to (pole.rawLongitude ?: pole.longitude),
                "accuracy" to pole.accuracy,
                "has_fo_cable" to pole.hasFoCable,
                "cable_condition" to pole.cableCondition.displayName,
                "equipment" to pole.equipment.sorted(),
                "tag_number" to pole.tagNumber,
                "notes" to pole.notes,
                "status" to pole.status.displayName,
                "match_status" to pole.matchStatus,
                "is_existing_pole" to pole.isExistingPole,
                "is_location_locked" to pole.isLocationLocked,
                "is_safety_deferred" to pole.isSafetyDeferred,
                "safety_deferral_reason" to pole.safetyDeferralReason,
                "missing_reason" to pole.missingReason,
                "timestamp" to pole.capturedTimestamp.ifBlank { pole.timestamp },
                "captured_at" to tsIso,
                "timestamp_iso" to tsIso,
                "photo_filename" to primaryAsset?.fileName,
                "photo_relative_path" to primaryAsset?.relativePath,
                "photo_file_size_bytes" to primaryAsset?.fileSizeBytes,
                "photo_resolution" to primaryAsset?.resolution?.ifBlank { null },
                "photo_sha256" to (primaryAsset?.sha256 ?: pole.photoSha256),
                "photos_count" to assets.size,
                "photos" to photosArray,
                "tagged_by" to "Di-tag oleh : ${surveyor.displayName} (${surveyor.deviceModel})",
                "sync_status" to pole.syncStatus,
                "infra_type_id" to 2,
                "infra_state" to 1,
                "infra_sys_id" to poleCode
            )
        }

        val segmentBlock = linkedMapOf<String, Any?>(
            "segment_id" to segmentId,
            "route_name" to (segment?.name ?: sortedPoles.firstOrNull()?.routeName ?: segmentId),
            "po_id" to (segment?.poId ?: sortedPoles.firstOrNull()?.poId ?: ""),
            "area_id" to (segment?.areaId ?: surveyor.areaId),
            "project_id" to (segment?.projectId ?: "PRJ-${surveyor.areaCode}-${segment?.areaId ?: surveyor.areaId}"),
            "route" to (segment?.route ?: ""),
            "origin_site" to (segment?.orgSite ?: ""),
            "destination_site" to (segment?.dstSite ?: ""),
            "origin_city" to (segment?.orgCity ?: ""),
            "destination_city" to (segment?.dstCity ?: ""),
            "city" to (segment?.cityFilterKey ?: ""),
            "length_meters" to (segment?.lengthMeters ?: 0.0),
            "status" to (segment?.status?.displayName ?: "In Progress"),
            "total_poles_tagged" to sortedPoles.size,
            "completed_poles" to sortedPoles.count { it.status.name == "COMPLETED" },
            "conflict_poles" to sortedPoles.count { it.status.name == "CONFLICT" },
            "route_points_count" to (segment?.routeCoordinates?.size ?: 0)
        )

        val rootPayload = linkedMapOf<String, Any?>(
            "schema_version" to "1.1",
            "source_app" to "TagPollingInventory",
            "app_version" to surveyor.appVersion,
            "area_id" to surveyor.areaId,
            "area_code" to surveyor.areaCode,
            "area_name" to surveyor.areaName,
            "json_filename" to jsonFileName,
            "folder_relative_path" to publicFolder,
            "surveyor" to linkedMapOf(
                "display_name" to surveyor.displayName,
                "username" to surveyor.username,
                "email" to surveyor.email,
                "device_model" to surveyor.deviceModel,
                "device_short_id" to surveyor.deviceShortId
            ),
            "segment" to segmentBlock,
            "exported_at" to exportedAtIso,
            "total_poles" to sortedPoles.size,
            "photos_count" to uniqueAssets.size,
            "sync_summary" to linkedMapOf(
                "new_or_changed_photos" to pendingCountAfterJson,
                "skipped_unchanged_photos" to deltaPlan.skippedUnchanged.size
            ),
            "poles" to polePayloads
        )

        val snapshotSha = computeSnapshotSha256(segmentId, sortedPoles, resolvePhotoMeta)
        val jsonContent = prettyGson.toJson(rootPayload)

        return SegmentExportPackage(
            segmentId = segmentId,
            areaCode = surveyor.areaCode,
            jsonFileName = jsonFileName,
            publicRelativeFolder = publicFolder,
            publicImagesRelativeFolder = publicImagesFolder,
            jsonContent = jsonContent,
            snapshotSha256 = snapshotSha,
            exportedAtIso = exportedAtIso,
            polesCount = sortedPoles.size,
            totalPhotosCount = uniqueAssets.size,
            allPhotos = uniqueAssets,
            photoDelta = deltaPlan
        )
    }

    fun currentIsoTimestamp(date: Date = Date()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        sdf.timeZone = TimeZone.getDefault()
        return sdf.format(date)
    }

    internal fun deriveTimestampIso(photoFilename: String?, capturedTimestamp: String, fallbackIso: String): String {
        if (!photoFilename.isNullOrBlank()) {
            val match = Regex("_(\\d{8})_(\\d{6})\\.jpg$", RegexOption.IGNORE_CASE).find(photoFilename)
            if (match != null) {
                try {
                    val parser = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
                    parser.timeZone = TimeZone.getDefault()
                    val parsed = parser.parse(match.groupValues[1] + match.groupValues[2])
                    if (parsed != null) return currentIsoTimestamp(parsed)
                } catch (_: Exception) {}
            }
        }
        val clean = capturedTimestamp.replace("—", "-").trim()
        if (clean.isNotEmpty()) {
            try {
                val parser = SimpleDateFormat("dd MMM yyyy - HH:mm", Locale.US)
                parser.timeZone = TimeZone.getDefault()
                val parsed = parser.parse(clean)
                if (parsed != null) return currentIsoTimestamp(parsed)
            } catch (_: Exception) {}
        }
        return fallbackIso
    }

    private fun defaultPhotoMeta(file: File): Pair<String, String> {
        val sha = calculateFileSha256(file)
        val resolution = readImageResolutionNoDecode(file)
        return sha to resolution
    }

    fun readImageResolutionNoDecode(file: File): String {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, opts)
            if (opts.outWidth > 0 && opts.outHeight > 0) "${opts.outWidth}x${opts.outHeight}" else ""
        } catch (_: Throwable) {
            ""
        }
    }

    fun buildSegmentSyncSummary(
        segmentId: String,
        segment: SegmentEntity?,
        poles: List<Pole>,
        surveyor: SegmentExportSurveyor,
        existingJsonSync: SegmentJsonSyncEntity?,
        existingRecordsByKey: Map<String, PhotoSyncRecordEntity>,
        publicFileExists: (PhotoSyncRecordEntity) -> Boolean = { true },
        resolvePhotoMeta: (File) -> Pair<String, String> = ::defaultPhotoMeta
    ): SegmentJsonSyncSummary {
        val sortedPoles = poles.sortedWith(compareBy<Pole> { it.sequence }.thenBy { it.effectiveAssetUid })
        val jsonFileName = buildJsonFileName(segmentId, surveyor.userSlug, surveyor.deviceShortId)
        val publicFolder = buildPublicRelativeFolder(surveyor.areaCode, segmentId)

        val assets = sortedPoles
            .flatMap { collectPolePhotos(segmentId, it, resolvePhotoMeta) }
            .distinctBy { it.recordKey }

        var exportedCount = 0
        var uploadedCount = 0
        var pendingCount = 0
        val assetKeys = assets.map { it.recordKey }.toSet()
        for (asset in assets) {
            val rec = existingRecordsByKey[asset.recordKey]
            val match = rec != null && rec.photoSha256 == asset.sha256
            if (match && (rec!!.syncState == "UPLOADED" || rec.syncState == "UPLOADED_CLEANED")) {
                uploadedCount++
                exportedCount++
            } else if (match && rec!!.syncState == "EXPORTED" && publicFileExists(rec)) {
                exportedCount++
            } else {
                pendingCount++
            }
        }
        val cleanedCount = existingRecordsByKey.values.count {
            it.segmentId == segmentId && it.syncState == "UPLOADED_CLEANED" && it.recordKey !in assetKeys
        }
        uploadedCount += cleanedCount
        exportedCount += cleanedCount
        val totalPhotosResolved = assets.size + cleanedCount

        val currentSnapshotSha = computeSnapshotSha256(segmentId, sortedPoles, resolvePhotoMeta)
        val snapshotMatches = existingJsonSync?.snapshotSha256 == currentSnapshotSha
        val cleanedOnly = pendingCount == 0 && existingJsonSync?.syncState == "UPLOADED" && cleanedCount > 0
        val state = when {
            existingJsonSync == null -> SegmentSyncUiState.NOT_EXPORTED
            pendingCount > 0 || (!cleanedOnly && !snapshotMatches) -> SegmentSyncUiState.NEEDS_UPDATE
            existingJsonSync.syncState == "UPLOADED" && uploadedCount >= totalPhotosResolved -> SegmentSyncUiState.UPLOADED_CONFIRMED
            else -> SegmentSyncUiState.EXPORTED_READY
        }

        val routeLabel = segment?.route?.takeIf { it.isNotBlank() }
            ?: segment?.name
            ?: sortedPoles.firstOrNull()?.routeName
            ?: segmentId

        return SegmentJsonSyncSummary(
            segmentId = segmentId,
            segmentName = segment?.name ?: sortedPoles.firstOrNull()?.routeName ?: segmentId,
            routeLabel = routeLabel,
            areaCode = surveyor.areaCode,
            jsonFileName = jsonFileName,
            publicRelativeFolder = publicFolder,
            polesCount = sortedPoles.size,
            totalPhotosCount = totalPhotosResolved,
            totalPhotosSizeBytes = assets.sumOf { it.fileSizeBytes },
            exportedPhotosCount = exportedCount,
            uploadedPhotosCount = uploadedCount,
            pendingPhotosCount = pendingCount,
            uiState = state,
            lastExportedAtIso = existingJsonSync?.exportedAtIso,
            lastUploadedAtIso = existingJsonSync?.uploadedAtIso
        )
    }
}
