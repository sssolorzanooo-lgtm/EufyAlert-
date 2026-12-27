package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private const val TAG = "ThumbnailExportManager"
private const val ROOT_FOLDER_NAME = "EufyAlert"
private const val THUMBNAILS_FOLDER_NAME = "Thumbnails"
private const val EXPORT_PREFIX = "eufyalert-"

data class CachedThumbnailItem(
    val eventId: String,
    val bundleId: String,
    val deviceLabel: String,
    val appName: String,
    val imageRef: String,
    val capturedAtMillis: Long,
    val isDismissed: Boolean,
    val widthPx: Int,
    val heightPx: Int
) {
    val hasKnownDimensions: Boolean
        get() = widthPx > 0 && heightPx > 0

    val aspectRatioValue: Float
        get() = if (hasKnownDimensions) {
            (widthPx.toFloat() / heightPx.toFloat()).coerceIn(0.4f, 3.0f)
        } else {
            16f / 9f
        }

    val dimensionLabel: String
        get() = if (hasKnownDimensions) {
            "$widthPx×$heightPx · ${ThumbnailExportManager.formatAspectRatio(widthPx, heightPx)}"
        } else {
            "Original aspect ratio"
        }
}

sealed interface ThumbnailExportResult {
    data class Success(
        val savedCount: Int,
        val failedCount: Int,
        val location: String,
        val lastFileName: String? = null
    ) : ThumbnailExportResult

    data class Error(val message: String) : ThumbnailExportResult
}

object ThumbnailExportManager {
    const val DISPLAY_FOLDER = "Documents/$ROOT_FOLDER_NAME/$THUMBNAILS_FOLDER_NAME"
    val RELATIVE_PATH = "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER_NAME/$THUMBNAILS_FOLDER_NAME/"

    fun loadCachedThumbnails(
        context: Context,
        bundles: List<BundleWithEvents>
    ): List<CachedThumbnailItem> {
        val seenRefs = mutableSetOf<String>()
        val items = mutableListOf<CachedThumbnailItem>()

        val candidates = bundles.flatMap { bundleWithEvents ->
            val bundle = bundleWithEvents.bundle
            val isDismissed = bundle.status == BundleStatus.DISMISSED
            bundleWithEvents.events.map { event -> Triple(bundle, event, isDismissed) }
        }.sortedByDescending { it.second.capturedAtMillis }

        for ((bundle, event, isDismissed) in candidates) {
            val ref = event.imageRef.trim()
            if (ref.isEmpty()) continue
            if (!seenRefs.add(ref)) continue

            val dimensions = readImageDimensions(context, ref) ?: continue
            val label = CameraPriorityMatcher.formatEventLabel(event)
                .ifBlank { bundle.appName.ifBlank { "Thumbnail" } }

            items.add(
                CachedThumbnailItem(
                    eventId = event.id,
                    bundleId = bundle.id,
                    deviceLabel = label,
                    appName = bundle.appName,
                    imageRef = ref,
                    capturedAtMillis = event.capturedAtMillis,
                    isDismissed = isDismissed,
                    widthPx = dimensions.first,
                    heightPx = dimensions.second
                )
            )
        }
        return items
    }

    internal fun formatAspectRatio(widthPx: Int, heightPx: Int): String {
        if (widthPx <= 0 || heightPx <= 0) return ""
        val ratio = widthPx.toDouble() / heightPx.toDouble()
        val common = listOf(
            16.0 / 9.0 to "16:9",
            4.0 / 3.0 to "4:3",
            3.0 / 2.0 to "3:2",
            5.0 / 4.0 to "5:4",
            1.0 to "1:1",
            4.0 / 5.0 to "4:5",
            3.0 / 4.0 to "3:4",
            2.0 / 3.0 to "2:3",
            9.0 / 16.0 to "9:16",
            21.0 / 9.0 to "21:9"
        )
        val matched = common.firstOrNull { abs(ratio - it.first) / it.first <= 0.025 }
        if (matched != null) return matched.second

        val g = gcd(widthPx, heightPx)
        val sw = widthPx / g
        val sh = heightPx / g
        return if (sw <= 25 && sh <= 25) {
            "$sw:$sh"
        } else {
            String.format(Locale.US, "%.2f:1", ratio)
        }
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = abs(a)
        var y = abs(b)
        while (y != 0) {
            val t = x % y
            x = y
            y = t
        }
        return x.coerceAtLeast(1)
    }

    internal fun formatThumbnailFileName(
        item: CachedThumbnailItem,
        extension: String = inferExtension(item.imageRef)
    ): String {
        val safeDevice = item.deviceLabel
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(24)
            .ifEmpty { "thumbnail" }
        val formatter = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
        val stamp = formatter.format(Date(item.capturedAtMillis))
        val safeSuffix = item.eventId
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]"), "")
            .takeLast(6)
            .ifEmpty { Integer.toHexString(item.imageRef.hashCode()).takeLast(6) }
        val cleanExt = extension.trimStart('.').lowercase(Locale.US).ifEmpty { "jpg" }
        return "$EXPORT_PREFIX$safeDevice-$stamp-$safeSuffix.$cleanExt"
    }

    internal fun inferExtension(imageRef: String, mimeType: String? = null): String {
        val normalizedMime = mimeType?.lowercase(Locale.US).orEmpty()
        when {
            normalizedMime.contains("png") -> return "png"
            normalizedMime.contains("webp") -> return "webp"
            normalizedMime.contains("jpeg") || normalizedMime.contains("jpg") -> return "jpg"
        }
        val cleanPath = imageRef.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return when {
            cleanPath.endsWith(".png") -> "png"
            cleanPath.endsWith(".webp") -> "webp"
            else -> "jpg"
        }
    }

    private fun mimeTypeForExtension(extension: String): String = when (extension.lowercase(Locale.US)) {
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }

    internal fun readImageDimensions(context: Context, imageRef: String): Pair<Int, Int>? {
        return try {
            val drawableId = ImageUtils.resolveDrawableId(imageRef)
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
                inScaled = false
            }
            if (drawableId != null) {
                BitmapFactory.decodeResource(context.resources, drawableId, bounds)
            } else {
                val uri = Uri.parse(imageRef)
                if (uri.scheme == "file") {
                    val path = uri.path ?: return null
                    val file = File(path)
                    if (!file.exists() || !file.isFile || file.length() <= 0L) return null
                    BitmapFactory.decodeFile(path, bounds)
                } else {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, bounds)
                    } ?: return null
                }
            }
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                bounds.outWidth to bounds.outHeight
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not inspect thumbnail dimensions for $imageRef", e)
            null
        }
    }

    private fun readOriginalBytesAndExt(context: Context, imageRef: String): Pair<ByteArray, String>? {
        return try {
            val drawableId = ImageUtils.resolveDrawableId(imageRef)
            if (drawableId != null) {
                val opts = BitmapFactory.Options().apply { inScaled = false }
                val bitmap = BitmapFactory.decodeResource(context.resources, drawableId, opts)
                    ?: return null
                val out = ByteArrayOutputStream()
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
                bitmap.recycle()
                if (!ok) null else out.toByteArray() to "jpg"
            } else {
                val uri = Uri.parse(imageRef)
                if (uri.scheme == "file") {
                    val path = uri.path ?: return null
                    val file = File(path)
                    if (!file.exists() || !file.isFile || file.length() <= 0L) return null
                    file.readBytes() to inferExtension(imageRef)
                } else {
                    val mime = context.contentResolver.getType(uri)
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return null
                    if (bytes.isEmpty()) return null
                    bytes to inferExtension(imageRef, mime)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed reading original bytes for $imageRef", e)
            null
        }
    }

    fun saveThumbnail(context: Context, item: CachedThumbnailItem): ThumbnailExportResult {
        val payload = readOriginalBytesAndExt(context, item.imageRef)
            ?: return ThumbnailExportResult.Error("Cached thumbnail file is no longer available.")
        val (bytes, ext) = payload
        val fileName = formatThumbnailFileName(item, ext)
        val mimeType = mimeTypeForExtension(ext)

        return try {
            writeBytesToThumbnailsFolder(context, fileName, mimeType, bytes)
            ThumbnailExportResult.Success(
                savedCount = 1,
                failedCount = 0,
                location = "$DISPLAY_FOLDER/$fileName",
                lastFileName = fileName
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving thumbnail $fileName", e)
            ThumbnailExportResult.Error(e.message ?: "Could not save thumbnail to $DISPLAY_FOLDER.")
        }
    }

    fun saveThumbnails(context: Context, items: List<CachedThumbnailItem>): ThumbnailExportResult {
        if (items.isEmpty()) {
            return ThumbnailExportResult.Error("No cached thumbnails to save.")
        }
        var savedCount = 0
        var failedCount = 0
        var lastFileName: String? = null
        for (item in items) {
            when (val result = saveThumbnail(context, item)) {
                is ThumbnailExportResult.Success -> {
                    savedCount += result.savedCount
                    lastFileName = result.lastFileName
                }
                is ThumbnailExportResult.Error -> {
                    failedCount++
                }
            }
        }
        return if (savedCount > 0) {
            ThumbnailExportResult.Success(
                savedCount = savedCount,
                failedCount = failedCount,
                location = DISPLAY_FOLDER,
                lastFileName = lastFileName
            )
        } else {
            ThumbnailExportResult.Error("Could not save thumbnails to $DISPLAY_FOLDER.")
        }
    }

    private fun writeBytesToThumbnailsFolder(
        context: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeViaMediaStore(context, fileName, mimeType, bytes)
        } else {
            writeViaLegacyFile(context, fileName, bytes)
        }
    }

    private fun writeViaMediaStore(
        context: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray
    ) {
        val resolver = context.contentResolver
        val collection = MediaStore.Files.getContentUri("external")
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
        val selectionArgs = arrayOf(RELATIVE_PATH, fileName)

        // Replace an existing export of the exact same alert instead of creating "(1)" duplicates.
        runCatching {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext()) {
                    val existingUri = ContentUris.withAppendedId(collection, cursor.getLong(idCol))
                    resolver.delete(existingUri, null, null)
                }
            }
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val itemUri = resolver.insert(collection, values)
            ?: error("MediaStore could not create $DISPLAY_FOLDER/$fileName")

        try {
            resolver.openOutputStream(itemUri, "w")?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: error("Could not open output stream for $DISPLAY_FOLDER/$fileName")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(itemUri, values, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun writeViaLegacyFile(context: Context, fileName: String, bytes: ByteArray) {
        val docsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        val folder = File(File(docsDir, ROOT_FOLDER_NAME), THUMBNAILS_FOLDER_NAME)
        val created = folder.exists() || folder.mkdirs()
        val targetFile = if (created && folder.canWrite()) {
            File(folder, fileName)
        } else {
            val fallbackDir = File(
                File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), ROOT_FOLDER_NAME),
                THUMBNAILS_FOLDER_NAME
            )
            fallbackDir.mkdirs()
            File(fallbackDir, fileName)
        }
        FileOutputStream(targetFile, false).use { out ->
            out.write(bytes)
            out.flush()
        }
    }
}
