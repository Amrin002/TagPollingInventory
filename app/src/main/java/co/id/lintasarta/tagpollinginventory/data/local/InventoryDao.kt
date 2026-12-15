package co.id.lintasarta.tagpollinginventory.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import co.id.lintasarta.tagpollinginventory.data.model.ExportFile
import co.id.lintasarta.tagpollinginventory.data.model.PhotoSyncRecordEntity
import co.id.lintasarta.tagpollinginventory.data.model.PoleEntity
import co.id.lintasarta.tagpollinginventory.data.model.SegmentEntity
import co.id.lintasarta.tagpollinginventory.data.model.SegmentJsonSyncEntity
import co.id.lintasarta.tagpollinginventory.data.model.SharePointInspection
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSharePointInspection(inspection: SharePointInspection)

    @Query("SELECT DISTINCT poleId FROM sharepoint_inspections")
    suspend fun getSharePointInspectionPoleIds(): List<String>

    @Query("SELECT * FROM sharepoint_inspections WHERE submitted = 0 ORDER BY captureId")
    suspend fun getPendingSharePointInspections(): List<SharePointInspection>

    @Query("UPDATE sharepoint_inspections SET batchId = :batchId WHERE captureId = :captureId AND batchId IS NULL AND submitted = 0")
    suspend fun assignSharePointBatch(captureId: String, batchId: String)

    @Query("UPDATE sharepoint_inspections SET submitted = 1 WHERE batchId = :batchId")
    suspend fun confirmSharePointBatch(batchId: String)

    @Query("DELETE FROM sharepoint_inspections")
    suspend fun clearSharePointInspections()

    // --- Segments (Master Data MSFO RNIMS & Alpaca PRA) ---
    @Query("SELECT * FROM segments ORDER BY isPinned DESC, id ASC")
    fun getAllSegmentsSync(): List<SegmentEntity>

    @Query("SELECT * FROM segments ORDER BY isPinned DESC, id ASC")
    fun getAllSegmentsFlow(): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE areaId = :areaId ORDER BY isPinned DESC, id ASC")
    fun getSegmentsByAreaFlow(areaId: Int): Flow<List<SegmentEntity>>

    @Query("SELECT * FROM segments WHERE areaId = :areaId ORDER BY isPinned DESC, id ASC")
    fun getSegmentsByAreaSync(areaId: Int): List<SegmentEntity>

    @Query("SELECT DISTINCT areaId FROM segments ORDER BY areaId ASC")
    fun getDistinctAreaIdsSync(): List<Int>

    @Query("SELECT * FROM segments WHERE id = :id LIMIT 1")
    suspend fun getSegmentById(id: String): SegmentEntity?

    @Query("SELECT * FROM segments WHERE id = :id LIMIT 1")
    fun getSegmentByIdFlow(id: String): Flow<SegmentEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegment(segment: SegmentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegments(segments: List<SegmentEntity>)

    @Update
    suspend fun updateSegment(segment: SegmentEntity)

    @Query("UPDATE segments SET isPinned = :isPinned WHERE id = :id")
    suspend fun updateSegmentPin(id: String, isPinned: Boolean)

    @Query("UPDATE segments SET status = :status WHERE id = :id")
    suspend fun updateSegmentStatus(id: String, status: String)

    @Query("DELETE FROM segments WHERE id IN (:segmentIds)")
    suspend fun deleteSegments(segmentIds: List<String>)

    @Query("DELETE FROM segments")
    suspend fun clearSegments()

    // --- Poles (Quick Tagging Hasil Lapangan & Alpaca PRA) ---
    @Query("SELECT * FROM poles ORDER BY sequence ASC")
    fun getAllPolesSync(): List<PoleEntity>

    @Query("SELECT * FROM poles ORDER BY sequence ASC")
    fun getAllPolesFlow(): Flow<List<PoleEntity>>

    @Query("SELECT * FROM poles WHERE segmentId = :segmentId ORDER BY sequence ASC")
    fun getPolesBySegmentFlow(segmentId: String): Flow<List<PoleEntity>>

    @Query("SELECT * FROM poles WHERE segmentId = :segmentId ORDER BY sequence ASC")
    fun getPolesBySegmentSync(segmentId: String): List<PoleEntity>

    @Query("SELECT * FROM poles WHERE id = :id LIMIT 1")
    suspend fun getPoleById(id: String): PoleEntity?

    @Query("SELECT * FROM poles WHERE assetUid = :assetUid LIMIT 1")
    suspend fun getPoleByAssetUid(assetUid: String): PoleEntity?

    @Query("SELECT COUNT(*) FROM poles WHERE assetClass = 'pole_7'")
    suspend fun countPolesP7(): Int

    @Query("SELECT COUNT(*) FROM poles WHERE assetClass = 'pole_9'")
    suspend fun countPolesP9(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPole(pole: PoleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPoles(poles: List<PoleEntity>)

    @Update
    suspend fun updatePole(pole: PoleEntity)

    @Delete
    suspend fun deletePole(pole: PoleEntity)

    @Query("UPDATE poles SET syncStatus = :syncStatus WHERE id = :id")
    suspend fun updatePoleSyncStatus(id: String, syncStatus: String)

    @Query("UPDATE poles SET matchStatus = 'MISSING', status = 'MISSING', missingReason = :reason WHERE id = :poleId")
    suspend fun updatePoleMissing(poleId: String, reason: String? = null)

    @Query("SELECT COUNT(*) FROM poles WHERE segmentId = :segmentId")
    suspend fun countPolesInSegment(segmentId: String): Int

    @Query("SELECT COUNT(*) FROM poles WHERE segmentId = :segmentId AND isExistingPole = 1")
    suspend fun countExistingPolesInSegment(segmentId: String): Int

    @Query("SELECT COUNT(*) FROM poles WHERE segmentId = :segmentId AND matchStatus = 'MISSING'")
    suspend fun countMissingPolesInSegment(segmentId: String): Int

    @Query("DELETE FROM poles WHERE segmentId IN (:segmentIds)")
    suspend fun deletePolesBySegmentIds(segmentIds: List<String>)

    @Query("DELETE FROM poles WHERE id = :id")
    suspend fun deletePoleById(id: String)

    @Query("DELETE FROM poles WHERE id LIKE '089%' OR segmentId = 'SEG-089' OR (latitude < -7.0 AND longitude BETWEEN 127.0 AND 129.0)")
    suspend fun deleteTiakurPoles()

    @Query("DELETE FROM poles")
    suspend fun clearPoles()

    // --- Export Files ---
    @Query("SELECT * FROM export_files ORDER BY createdAt DESC")
    fun getAllExportFilesSync(): List<ExportFile>

    @Query("SELECT * FROM export_files ORDER BY createdAt DESC")
    fun getAllExportFilesFlow(): Flow<List<ExportFile>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExportFile(file: ExportFile)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExportFiles(files: List<ExportFile>)

    @Query("DELETE FROM export_files WHERE id = :id")
    suspend fun deleteExportFile(id: String)

    @Query("DELETE FROM export_files")
    suspend fun clearExportFiles()

    // --- Photo Sync Records (Pelacakan Foto per SHA-256) ---
    @Query("SELECT * FROM photo_sync_records ORDER BY updatedAtMs DESC")
    fun getAllPhotoSyncRecordsFlow(): Flow<List<PhotoSyncRecordEntity>>

    @Query("SELECT * FROM photo_sync_records ORDER BY updatedAtMs DESC")
    fun getAllPhotoSyncRecordsSync(): List<PhotoSyncRecordEntity>

    @Query("SELECT * FROM photo_sync_records WHERE segmentId = :segmentId")
    fun getPhotoSyncRecordsBySegmentSync(segmentId: String): List<PhotoSyncRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPhotoSyncRecords(records: List<PhotoSyncRecordEntity>)

    @Query("UPDATE photo_sync_records SET syncState = :syncState, updatedAtMs = :updatedAtMs WHERE segmentId = :segmentId AND syncState IN ('EXPORTED', 'UPLOADED')")
    suspend fun markSegmentPhotosSyncState(segmentId: String, syncState: String, updatedAtMs: Long)

    @Query("UPDATE photo_sync_records SET syncState = :syncState, updatedAtMs = :updatedAtMs WHERE recordKey IN (:recordKeys)")
    suspend fun updatePhotoSyncStatesByKeys(recordKeys: List<String>, syncState: String, updatedAtMs: Long)

    @Query("DELETE FROM photo_sync_records")
    suspend fun clearPhotoSyncRecords()

    // --- Segment JSON Sync Records ---
    @Query("SELECT * FROM segment_json_sync ORDER BY updatedAtMs DESC")
    fun getAllSegmentJsonSyncFlow(): Flow<List<SegmentJsonSyncEntity>>

    @Query("SELECT * FROM segment_json_sync WHERE segmentId = :segmentId LIMIT 1")
    suspend fun getSegmentJsonSync(segmentId: String): SegmentJsonSyncEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSegmentJsonSync(record: SegmentJsonSyncEntity)

    @Query("UPDATE segment_json_sync SET syncState = :syncState, uploadedAtIso = :uploadedAtIso, updatedAtMs = :updatedAtMs WHERE segmentId = :segmentId")
    suspend fun markSegmentJsonSyncState(segmentId: String, syncState: String, uploadedAtIso: String?, updatedAtMs: Long)

    @Query("DELETE FROM segment_json_sync")
    suspend fun clearSegmentJsonSync()
}
