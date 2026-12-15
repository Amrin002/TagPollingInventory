package co.id.lintasarta.tagpollinginventory

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import co.id.lintasarta.tagpollinginventory.data.auth.UserSessionManager
import co.id.lintasarta.tagpollinginventory.data.model.PoleEntity
import co.id.lintasarta.tagpollinginventory.data.model.SegmentEntity
import co.id.lintasarta.tagpollinginventory.data.repository.InventoryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SharePointDeviceTest {
    @Test
    fun saveQaTagAndPrepareBatch(): Unit = runBlocking(Dispatchers.IO) {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue("Run only on a dedicated QA Android device", arguments.getString("rnimsDeviceQa") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repository = InventoryRepository(context)
        val dao = repository.dao
        check(dao.getPendingSharePointInspections().isEmpty()) { "Use an emulator with an empty SharePoint queue." }
        check(dao.getAllPolesSync().isEmpty()) { "Use an emulator without existing tagging data." }

        val assetId = "QA-EMULATOR-${UUID.randomUUID().toString().take(8)}"
        val segment = SegmentEntity(id = "SEG-$assetId", name = "QA Android SharePoint", isAlpacaProject = false)
        val pole = PoleEntity(id = UUID.randomUUID().toString(), segmentId = segment.id, assetUid = assetId)
        val photo = File(context.filesDir, "$assetId.jpg")
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            drawText("RNIMS QA - SIMULASI", 30f, 190f, Paint().apply { color = Color.BLACK; textSize = 40f })
            drawText(assetId, 30f, 250f, Paint().apply { color = Color.BLACK; textSize = 31f })
        }
        photo.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        bitmap.recycle()

        dao.insertSegment(segment)
        dao.insertPole(pole)
        withTimeout(30_000) { repository.poles.first { it.containsKey(pole.id) } }
        assertNotNull(
            repository.saveQuickTagPole(
                poleId = pole.id, latitude = -2.5337, longitude = 140.7181,
                photoPath = photo.absolutePath, notes = "QA SIMULASI EMULATOR. Bukan data survei lapangan."
            )
        )
        val inspection = withTimeout(30_000) {
            var pending = dao.getPendingSharePointInspections()
            while (pending.isEmpty()) {
                delay(100)
                pending = dao.getPendingSharePointInspections()
            }
            pending.single()
        }
        val batch = repository.sharePointInspections.prepareBatch()
        assertEquals(batch, repository.sharePointInspections.prepareBatch())
        assertEquals(1, batch.inspectionCount)
        assertEquals(1, batch.photoCount)

        val safeSegmentId = segment.id.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "SEGMENT" }
        val jsonName = "${safeSegmentId}_${batch.id}.json"
        val photoName = inspection.photoNames.single()
        val json = JSONObject(downloadBytes(batch.relativeFolder, jsonName).toString(Charsets.UTF_8))
        val polesArray = json.getJSONArray("poles")
        assertEquals(1, polesArray.length())
        val poleJson = polesArray.getJSONObject(0)
        assertEquals(assetId, poleJson.getString("asset_id"))
        assertEquals(inspection.captureId, poleJson.getString("capture_id"))
        assertEquals(photoName, poleJson.getJSONArray("photos").getString(0))
        assertArrayEquals(photo.readBytes(), downloadBytes(batch.relativeFolder, photoName))
        assertEquals(batch.id, dao.getPendingSharePointInspections().single().batchId)

        arguments.getString("requestUrl")?.let { url ->
            UserSessionManager(context).apply {
                loginOffline()
                setSharePointRequestUrl(url)
            }
        }
        Log.i("RnimsDeviceQA", "asset=$assetId capture=${inspection.captureId} folder=${batch.relativeFolder}")
    }

    private fun downloadBytes(folder: String, name: String): ByteArray {
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.query(
            collection, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf("$folder/", name), null
        )!!.use { entries ->
            check(entries.moveToFirst()) { "Exported file unavailable in Android Downloads: $name" }
            ContentUris.withAppendedId(collection, entries.getLong(0))
        }
        return resolver.openInputStream(uri)!!.use { it.readBytes() }
    }
}
