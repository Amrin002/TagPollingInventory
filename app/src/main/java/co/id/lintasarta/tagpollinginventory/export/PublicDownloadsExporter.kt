package co.id.lintasarta.tagpollinginventory.export

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File

/**
 * Penulis file publik ke MediaStore Downloads (Android 10+ / API 29+) tanpa izin penyimpanan eksternal.
 * Menyalin foto JPG secara biner 1:1 (tanpa decode/re-encode/kompresi) dan menimpa file JSON segmen
 * agar folder `Downloads/RNIMS/<Area>/<SegmentId>/` tetap rapi hanya 1 JSON terbaru per user+HP.
 */
object PublicDownloadsExporter {

    private fun normalizeRelativePath(relativeFolder: String): String {
        val trimmed = relativeFolder.trim().trim('/')
        return "$trimmed/"
    }

    fun writeJsonOverwrite(
        context: Context,
        relativeFolder: String,
        fileName: String,
        jsonContent: String
    ): Result<Uri> {
        return writeBytesOverwrite(
            context = context,
            relativeFolder = relativeFolder,
            fileName = fileName,
            mimeType = "application/json",
            writer = { out ->
                out.write(jsonContent.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        )
    }

    fun copyPhotoRawOverwrite(
        context: Context,
        relativeFolder: String,
        fileName: String,
        sourceFile: File
    ): Result<Uri> {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            return Result.failure(IllegalArgumentException("File foto sumber tidak ditemukan: ${sourceFile.name}"))
        }
        return writeBytesOverwrite(
            context = context,
            relativeFolder = relativeFolder,
            fileName = fileName,
            mimeType = "image/jpeg",
            writer = { out ->
                sourceFile.inputStream().buffered(65536).use { input ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        out.write(buf, 0, read)
                    }
                }
                out.flush()
            }
        )
    }

    fun doesPublicFileExist(
        context: Context,
        uriString: String?,
        relativeFolder: String,
        fileName: String
    ): Boolean {
        val resolver = context.contentResolver
        if (!uriString.isNullOrBlank()) {
            try {
                val uri = Uri.parse(uriString)
                resolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val size = c.getLong(0)
                        if (size > 0L) return true
                    }
                }
            } catch (_: Exception) {}
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val relWithSlash = normalizeRelativePath(relativeFolder)
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        val args = arrayOf(relWithSlash, fileName)
        return try {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE),
                selection,
                args,
                null
            )?.use { c ->
                c.moveToFirst() && c.getLong(1) > 0L
            } ?: false
        } catch (_: Exception) {
            false
        }
    }

    private fun writeBytesOverwrite(
        context: Context,
        relativeFolder: String,
        fileName: String,
        mimeType: String,
        writer: (java.io.OutputStream) -> Unit
    ): Result<Uri> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result.failure(UnsupportedOperationException("MediaStore Downloads membutuhkan Android 10 (API 29+)"))
        }
        val resolver = context.contentResolver
        val relWithSlash = normalizeRelativePath(relativeFolder)
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI

        return try {
            // Hapus versi lama milik aplikasi ini jika sudah ada agar tidak menduplikasi nama menjadi ...(1).json
            val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
            val args = arrayOf(relWithSlash, fileName)
            resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), selection, args, null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val existingId = cursor.getLong(0)
                    val existingUri = ContentUris.withAppendedId(collection, existingId)
                    try {
                        resolver.delete(existingUri, null, null)
                    } catch (_: Exception) {}
                }
            }

            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relWithSlash)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }

            val insertedUri = resolver.insert(collection, values)
                ?: return Result.failure(IllegalStateException("Gagal membuat entri MediaStore untuk $fileName"))

            try {
                val outStream = resolver.openOutputStream(insertedUri, "w")
                    ?: throw IllegalStateException("Tidak bisa membuka stream tulis untuk $fileName")
                outStream.use(writer)

                val publishValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(insertedUri, publishValues, null, null)
                Result.success(insertedUri)
            } catch (e: Exception) {
                try {
                    resolver.delete(insertedUri, null, null)
                } catch (_: Exception) {}
                Result.failure(e)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
