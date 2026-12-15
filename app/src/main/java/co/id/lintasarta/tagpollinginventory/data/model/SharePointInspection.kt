package co.id.lintasarta.tagpollinginventory.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sharepoint_inspections")
data class SharePointInspection(
    @PrimaryKey val captureId: String,
    val poleId: String,
    val jsonContent: String,
    val photoNames: List<String>,
    val photoPaths: List<String>,
    val batchId: String? = null,
    val submitted: Boolean = false
)
