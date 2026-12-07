package co.id.lintasarta.tagpollinginventory.export

import co.id.lintasarta.tagpollinginventory.camera.calculateFileSha256
import co.id.lintasarta.tagpollinginventory.data.model.PhotoSyncRecordEntity
import co.id.lintasarta.tagpollinginventory.data.model.PoleCondition
import co.id.lintasarta.tagpollinginventory.data.model.PoleEntity
import co.id.lintasarta.tagpollinginventory.data.model.SegmentEntity
import co.id.lintasarta.tagpollinginventory.data.model.SegmentJsonSyncEntity
import co.id.lintasarta.tagpollinginventory.data.model.SegmentStatus
import co.id.lintasarta.tagpollinginventory.data.model.TagStatus
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SegmentJsonExporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun surveyor(
        slug: String = "amrin",
        deviceId: String = "7a9c",
        areaCode: String = "MPO"
    ) = SegmentExportSurveyor(
        displayName = "Amrin Alamsyah",
        username = slug,
        userSlug = slug,
        email = "$slug@lintasarta.co.id",
        deviceModel = "moto g67 power 5G",
        deviceShortId = deviceId,
        areaId = 18,
        areaCode = areaCode,
        areaName = "MALUKU PAPUA OPERATION",
        appVersion = "1.0"
    )

    private fun testSegment(id: String = "SEG-2843") = SegmentEntity(
        id = id,
        name = "SEGMENT_2843",
        lengthMeters = 11507.0,
        areaId = 18,
        orgSite = "ABNPABJB",
        dstSite = "ABNPSO",
        orgCity = "Kota Ambon",
        dstCity = "Kota Ambon",
        cityFilterKey = "Ambon",
        route = "ABNPABJB -> ABNPSO",
        projectId = "PRJ-MPO-18",
        poId = "PO-AREA18-2843",
        status = SegmentStatus.IN_PROGRESS
    )

    private fun createDummyPhoto(name: String, content: String): File {
        val f = tempFolder.newFile(name)
        f.writeBytes(content.toByteArray(Charsets.UTF_8))
        return f
    }

    @Test
    fun `json filename isolates multiple users and devices on same segment`() {
        val fileUserA = SegmentJsonExporter.buildJsonFileName("SEG-2843", "surveyor_offline", "7a9c")
        val fileUserB = SegmentJsonExporter.buildJsonFileName("SEG-2843", "surveyor_offline", "e201")
        val fileNamed = SegmentJsonExporter.buildJsonFileName("SEG-2843", "Amrin Bugis", "7a9c")

        assertEquals("SEG-2843_surveyor_offline_7a9c.json", fileUserA)
        assertEquals("SEG-2843_surveyor_offline_e201.json", fileUserB)
        assertEquals("SEG-2843_amrin_bugis_7a9c.json", fileNamed)
        assertNotEquals(fileUserA, fileUserB)
        assertEquals("Download/RNIMS/MPO/SEG-2843", SegmentJsonExporter.buildPublicRelativeFolder("MPO", "SEG-2843"))
    }

    @Test
    fun `builds multi-photo segment json without modifying original photo sha256`() {
        val photo1 = createDummyPhoto("photo_PL_ABN_0001_20261208_100001.jpg", "raw-uncompressed-jpeg-1")
        val photo2 = createDummyPhoto("photo_PL_ABN_0001_20261208_100005.jpg", "raw-uncompressed-jpeg-2")
        val sha1 = calculateFileSha256(photo1)
        val sha2 = calculateFileSha256(photo2)

        val pole = PoleEntity(
            id = "pole-uuid-1",
            segmentId = "SEG-2843",
            sequence = 1,
            assetUid = "PL-ABN-ABNPABJB-ABNPSO-0001",
            poleCode = "PL-ABN-ABNPABJB-ABNPSO-0001",
            latitude = -3.6891,
            longitude = 128.1871,
            photoPath = photo1.absolutePath,
            photoSha256 = sha1,
            photoPaths = listOf(photo1.absolutePath, photo2.absolutePath),
            capturedTimestamp = "08 Dec 2026 — 10:00",
            status = TagStatus.COMPLETED
        )

        val pkg = SegmentJsonExporter.buildSegmentExportPackage(
            segment = testSegment(),
            segmentId = "SEG-2843",
            poles = listOf(pole),
            surveyor = surveyor(),
            existingRecordsByKey = emptyMap(),
            exportedAtIso = "2026-12-08T10:05:00+09:00",
            resolvePhotoMeta = { f -> calculateFileSha256(f) to "3072x4096" }
        )

        assertEquals("SEG-2843_amrin_7a9c.json", pkg.jsonFileName)
        assertEquals(2, pkg.totalPhotosCount)
        assertEquals(2, pkg.photoDelta.toExport.size)
        assertEquals(0, pkg.photoDelta.skippedUnchanged.size)

        val root = JsonParser.parseString(pkg.jsonContent).asJsonObject
        assertEquals("2026-12-08T10:05:00+09:00", root.get("exported_at").asString)
        assertEquals(2, root.get("photos_count").asInt)
        val poleJson = root.getAsJsonArray("poles")[0].asJsonObject
        assertEquals("pole-uuid-1", poleJson.get("capture_id").asString)
        assertEquals(2, poleJson.get("photos_count").asInt)
        assertEquals(sha1, poleJson.get("photo_sha256").asString)
        val photosArr = poleJson.getAsJsonArray("photos")
        assertEquals(2, photosArr.size())
        assertEquals("images/${photo2.name}", photosArr[1].asJsonObject.get("relative_path").asString)
        assertEquals(sha2, photosArr[1].asJsonObject.get("sha256").asString)
    }

    @Test
    fun `delta skips unchanged photos and flags newly added or changed photos and attribute edits`() {
        val photo1 = createDummyPhoto("photo_PL_1_20261208_100001.jpg", "jpeg-bytes-one")
        val photo2 = createDummyPhoto("photo_PL_2_20261208_101500.jpg", "jpeg-bytes-two")
        val sha1 = calculateFileSha256(photo1)

        val pole1 = PoleEntity(
            id = "p1",
            segmentId = "SEG-2843",
            sequence = 1,
            assetUid = "PL-0001",
            photoPath = photo1.absolutePath,
            photoSha256 = sha1,
            photoPaths = listOf(photo1.absolutePath),
            capturedTimestamp = "08 Dec 2026 — 10:00",
            status = TagStatus.COMPLETED
        )

        val firstPkg = SegmentJsonExporter.buildSegmentExportPackage(
            segment = testSegment(),
            segmentId = "SEG-2843",
            poles = listOf(pole1),
            surveyor = surveyor(),
            existingRecordsByKey = emptyMap(),
            resolvePhotoMeta = { f -> calculateFileSha256(f) to "3072x4096" }
        )

        val rec1 = PhotoSyncRecordEntity(
            recordKey = PolePhotoAsset.buildPhotoRecordKey("SEG-2843", "p1", photo1.name),
            segmentId = "SEG-2843",
            poleId = "p1",
            fileName = photo1.name,
            localPath = photo1.absolutePath,
            photoSha256 = sha1,
            fileSizeBytes = photo1.length(),
            resolution = "3072x4096",
            syncState = "EXPORTED"
        )
        val jsonSync = SegmentJsonSyncEntity(
            segmentId = "SEG-2843",
            areaCode = "MPO",
            jsonFileName = firstPkg.jsonFileName,
            publicFolderPath = firstPkg.publicRelativeFolder,
            totalPoles = 1,
            totalPhotos = 1,
            exportedPhotosCount = 1,
            snapshotSha256 = firstPkg.snapshotSha256,
            exportedAtIso = firstPkg.exportedAtIso,
            syncState = "EXPORTED"
        )

        // Sama persis -> status EXPORTED_READY
        val readySummary = SegmentJsonExporter.buildSegmentSyncSummary(
            segmentId = "SEG-2843",
            segment = testSegment(),
            poles = listOf(pole1),
            surveyor = surveyor(),
            existingJsonSync = jsonSync,
            existingRecordsByKey = mapOf(rec1.recordKey to rec1),
            resolvePhotoMeta = { f -> calculateFileSha256(f) to "3072x4096" }
        )
        assertEquals(SegmentSyncUiState.EXPORTED_READY, readySummary.uiState)
        assertEquals(0, readySummary.pendingPhotosCount)

        // Edit catatan tiang #1 tanpa ganti foto -> perlu update JSON, foto #1 tetap di-skip
        val editedPole1 = pole1.copy(notes = "Bracket agak miring", condition = PoleCondition.FAIR)
        val pole2 = PoleEntity(
            id = "p2",
            segmentId = "SEG-2843",
            sequence = 2,
            assetUid = "PL-0002",
            photoPath = photo2.absolutePath,
            photoSha256 = calculateFileSha256(photo2),
            photoPaths = listOf(photo2.absolutePath),
            capturedTimestamp = "08 Dec 2026 — 10:15",
            status = TagStatus.COMPLETED
        )

        val secondPkg = SegmentJsonExporter.buildSegmentExportPackage(
            segment = testSegment(),
            segmentId = "SEG-2843",
            poles = listOf(editedPole1, pole2),
            surveyor = surveyor(),
            existingRecordsByKey = mapOf(rec1.recordKey to rec1),
            resolvePhotoMeta = { f -> calculateFileSha256(f) to "3072x4096" }
        )
        assertEquals(1, secondPkg.photoDelta.skippedUnchanged.size)
        assertEquals(photo1.name, secondPkg.photoDelta.skippedUnchanged.first().fileName)
        assertEquals(1, secondPkg.photoDelta.toExport.size)
        assertEquals(photo2.name, secondPkg.photoDelta.toExport.first().fileName)

        // Jika file publik terhapus dari Downloads -> delta langsung mendeteksi perlu salin ulang photo1
        val missingPublicPkg = SegmentJsonExporter.buildSegmentExportPackage(
            segment = testSegment(),
            segmentId = "SEG-2843",
            poles = listOf(pole1),
            surveyor = surveyor(),
            existingRecordsByKey = mapOf(rec1.recordKey to rec1),
            publicFileExists = { false },
            resolvePhotoMeta = { f -> calculateFileSha256(f) to "3072x4096" }
        )
        assertEquals(1, missingPublicPkg.photoDelta.toExport.size)
        assertEquals(0, missingPublicPkg.photoDelta.skippedUnchanged.size)

        // Jika sudah di-UPLOADED dan dibersihkan dari lokal -> status tetap UPLOADED_CONFIRMED
        val cleanedRec = rec1.copy(syncState = "UPLOADED_CLEANED")
        assertTrue(photo1.delete())
        val cleanedJsonSync = jsonSync.copy(syncState = "UPLOADED", uploadedAtIso = "2026-12-08T11:00:00+09:00")
        val cleanedSummary = SegmentJsonExporter.buildSegmentSyncSummary(
            segmentId = "SEG-2843",
            segment = testSegment(),
            poles = listOf(pole1),
            surveyor = surveyor(),
            existingJsonSync = cleanedJsonSync,
            existingRecordsByKey = mapOf(cleanedRec.recordKey to cleanedRec),
            resolvePhotoMeta = { f -> calculateFileSha256(f) to "3072x4096" }
        )
        assertEquals(SegmentSyncUiState.UPLOADED_CONFIRMED, cleanedSummary.uiState)
        assertEquals(1, cleanedSummary.uploadedPhotosCount)
    }
}
