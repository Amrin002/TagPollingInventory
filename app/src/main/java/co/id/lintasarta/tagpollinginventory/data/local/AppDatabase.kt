package co.id.lintasarta.tagpollinginventory.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import co.id.lintasarta.tagpollinginventory.data.model.ExportFile
import co.id.lintasarta.tagpollinginventory.data.model.PhotoSyncRecordEntity
import co.id.lintasarta.tagpollinginventory.data.model.PoleEntity
import co.id.lintasarta.tagpollinginventory.data.model.SegmentEntity
import co.id.lintasarta.tagpollinginventory.data.model.SegmentJsonSyncEntity
import co.id.lintasarta.tagpollinginventory.data.model.SharePointInspection

@Database(
    entities = [
        SegmentEntity::class,
        PoleEntity::class,
        ExportFile::class,
        PhotoSyncRecordEntity::class,
        SegmentJsonSyncEntity::class,
        SharePointInspection::class
    ],
    version = 8,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun inventoryDao(): InventoryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `photo_sync_records` (
                        `recordKey` TEXT NOT NULL,
                        `segmentId` TEXT NOT NULL,
                        `poleId` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `localPath` TEXT NOT NULL,
                        `photoSha256` TEXT NOT NULL,
                        `fileSizeBytes` INTEGER NOT NULL,
                        `resolution` TEXT NOT NULL,
                        `syncState` TEXT NOT NULL,
                        `publicUri` TEXT,
                        `publicRelativePath` TEXT,
                        `lastError` TEXT,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`recordKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `segment_json_sync` (
                        `segmentId` TEXT NOT NULL,
                        `areaCode` TEXT NOT NULL,
                        `jsonFileName` TEXT NOT NULL,
                        `publicFolderPath` TEXT NOT NULL,
                        `publicUri` TEXT,
                        `totalPoles` INTEGER NOT NULL,
                        `totalPhotos` INTEGER NOT NULL,
                        `exportedPhotosCount` INTEGER NOT NULL,
                        `snapshotSha256` TEXT NOT NULL,
                        `exportedAtIso` TEXT NOT NULL,
                        `syncState` TEXT NOT NULL,
                        `uploadedAtIso` TEXT,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`segmentId`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS sharepoint_inspections (
                        captureId TEXT NOT NULL PRIMARY KEY,
                        poleId TEXT NOT NULL,
                        jsonContent TEXT NOT NULL,
                        photoNames TEXT NOT NULL,
                        photoPaths TEXT NOT NULL,
                        batchId TEXT,
                        submitted INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tagpolling_inventory_db"
                )
                .addMigrations(MIGRATION_6_7, MIGRATION_7_8)
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
