package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.R

private const val TAG = "ImageUtils"

object ImageUtils {
    fun resolveDrawableId(imageRef: String): Int? = when (imageRef) {
        "drawable:img_cam_driveway_far" -> R.drawable.img_cam_driveway_far
        "drawable:img_cam_walkway_side" -> R.drawable.img_cam_walkway_side
        "drawable:img_cam_porch_clear" -> R.drawable.img_cam_porch_clear
        "drawable:img_cam_night_gate" -> R.drawable.img_cam_night_gate
        else -> null
    }

    fun decodeScaledBitmap(context: Context, imageRef: String, maxEdgePx: Int): Bitmap? {
        return try {
            val drawableId = resolveDrawableId(imageRef)
            val raw = if (drawableId != null) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeResource(context.resources, drawableId, bounds)
                val sample = calculateSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
                BitmapFactory.decodeResource(
                    context.resources,
                    drawableId,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
            } else {
                val uri = Uri.parse(imageRef)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
                val sample = calculateSampleSize(bounds.outWidth, bounds.outHeight, maxEdgePx)
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(
                        stream,
                        null,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                }
            } ?: return null

            val longest = maxOf(raw.width, raw.height)
            val scaled = if (longest > maxEdgePx) {
                val scale = maxEdgePx.toFloat() / longest.toFloat()
                Bitmap.createScaledBitmap(
                    raw,
                    (raw.width * scale).toInt().coerceAtLeast(1),
                    (raw.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== raw) raw.recycle() }
            } else {
                raw
            }
            ensureSoftwareBitmap(scaled)
        } catch (e: Exception) {
            Log.e(TAG, "Failed decoding imageRef=$imageRef", e)
            null
        }
    }

    /**
     * Decodes the full saved image without downscaling and applies EXIF orientation when present
     * so on-device face detection always inspects the complete image upright.
     */
    fun decodeFullBitmap(context: Context, imageRef: String): Bitmap? {
        return try {
            val drawableId = resolveDrawableId(imageRef)
            val raw = if (drawableId != null) {
                BitmapFactory.decodeResource(context.resources, drawableId)
            } else {
                val uri = Uri.parse(imageRef)
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } ?: return null
            val software = ensureSoftwareBitmap(raw)
            val orientation = if (drawableId == null) {
                readExifOrientation(context, Uri.parse(imageRef))
            } else {
                android.media.ExifInterface.ORIENTATION_NORMAL
            }
            applyExifOrientation(software, orientation)
        } catch (e: Exception) {
            Log.e(TAG, "Failed decoding full imageRef=$imageRef", e)
            null
        }
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return runCatching {
            val path = uri.path
            val exif = if (uri.scheme == "file" && !path.isNullOrBlank()) {
                android.media.ExifInterface(path)
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    android.media.ExifInterface(stream)
                }
            }
            exif?.getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL
            ) ?: android.media.ExifInterface.ORIENTATION_NORMAL
        }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                if (it !== bitmap) bitmap.recycle()
            }
        }.getOrDefault(bitmap)
    }

    private fun calculateSampleSize(width: Int, height: Int, reqMaxEdge: Int): Int {
        var inSampleSize = 1
        val longest = maxOf(width, height)
        if (longest > reqMaxEdge) {
            var half = longest / 2
            while (half / inSampleSize >= reqMaxEdge) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    fun savePrivateThumbnail(context: Context, bitmap: Bitmap, maxEdgePx: Int = 0): String? {
        return try {
            val dir = java.io.File(context.filesDir, "captured_thumbs").apply { mkdirs() }
            val softwareSource = ensureSoftwareBitmap(bitmap)
            val longest = maxOf(softwareSource.width, softwareSource.height)
            val toSave = if (maxEdgePx > 0 && longest > maxEdgePx) {
                val scale = maxEdgePx.toFloat() / longest.toFloat()
                Bitmap.createScaledBitmap(
                    softwareSource,
                    (softwareSource.width * scale).toInt().coerceAtLeast(1),
                    (softwareSource.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                softwareSource
            }
            val file = java.io.File(dir, "thumb_${java.util.UUID.randomUUID().toString().take(12)}.png")
            java.io.FileOutputStream(file).use { out ->
                toSave.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            if (toSave !== softwareSource && toSave !== bitmap) {
                toSave.recycle()
            }
            if (softwareSource !== bitmap) {
                softwareSource.recycle()
            }
            Uri.fromFile(file).toString()
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving private thumbnail", e)
            null
        }
    }

    /**
     * Copies the original bytes from [uri] into filesDir/captured_thumbs without resizing,
     * cropping, or recompressing, preserving the image's extension (jpg, png, or webp).
     * Returns the resulting file:// URI string, or null if the copy fails.
     */
    fun copyUriToPrivateThumbnail(context: Context, uri: Uri): String? {
        var tempFile: java.io.File? = null
        return try {
            val dir = java.io.File(context.filesDir, "captured_thumbs").apply { mkdirs() }
            val uniqueId = java.util.UUID.randomUUID().toString()
            val candidateTemp = java.io.File(dir, "thumb_${uniqueId}.tmp")
            tempFile = candidateTemp

            val header = ByteArray(12)
            var headerBytesRead = 0
            var totalBytes = 0L

            val inputStream = context.contentResolver.openInputStream(uri) ?: return null
            inputStream.use { input ->
                java.io.FileOutputStream(candidateTemp).use { output ->
                    val buffer = ByteArray(8 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (headerBytesRead < header.size) {
                            val toCopy = minOf(read, header.size - headerBytesRead)
                            System.arraycopy(buffer, 0, header, headerBytesRead, toCopy)
                            headerBytesRead += toCopy
                        }
                        output.write(buffer, 0, read)
                        totalBytes += read
                    }
                    output.flush()
                }
            }

            if (totalBytes <= 0L) {
                candidateTemp.delete()
                return null
            }

            val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            val ext = detectImageExtension(mimeType, uri, header, headerBytesRead)
            val finalFile = java.io.File(dir, "thumb_${uniqueId}.$ext")
            val moved = if (candidateTemp.renameTo(finalFile)) {
                true
            } else {
                candidateTemp.copyTo(finalFile, overwrite = true)
                candidateTemp.delete()
                true
            }
            if (!moved || !finalFile.exists() || finalFile.length() <= 0L) {
                candidateTemp.delete()
                finalFile.delete()
                return null
            }
            tempFile = null
            Uri.fromFile(finalFile).toString()
        } catch (e: Exception) {
            tempFile?.takeIf { it.exists() }?.delete()
            Log.e(TAG, "Failed copying photo URI to private thumbnail: $uri", e)
            null
        }
    }

    internal fun detectImageExtension(
        mimeType: String?,
        uri: Uri,
        headerBytes: ByteArray,
        headerLength: Int
    ): String {
        val normalizedMime = mimeType?.lowercase(java.util.Locale.US).orEmpty()
        when {
            normalizedMime.contains("png") -> return "png"
            normalizedMime.contains("webp") -> return "webp"
            normalizedMime.contains("jpeg") || normalizedMime.contains("jpg") -> return "jpg"
        }

        val cleanPath = (uri.lastPathSegment ?: uri.path.orEmpty())
            .substringBefore('?')
            .substringBefore('#')
            .lowercase(java.util.Locale.US)
        when {
            cleanPath.endsWith(".png") -> return "png"
            cleanPath.endsWith(".webp") -> return "webp"
            cleanPath.endsWith(".jpg") || cleanPath.endsWith(".jpeg") -> return "jpg"
        }

        // Magic byte fallback: PNG, WebP (RIFF....WEBP), JPEG
        if (headerLength >= 4 &&
            (headerBytes[0].toInt() and 0xFF) == 0x89 &&
            headerBytes[1] == 0x50.toByte() &&
            headerBytes[2] == 0x4E.toByte() &&
            headerBytes[3] == 0x47.toByte()
        ) {
            return "png"
        }
        if (headerLength >= 12 &&
            headerBytes[0] == 'R'.code.toByte() &&
            headerBytes[1] == 'I'.code.toByte() &&
            headerBytes[2] == 'F'.code.toByte() &&
            headerBytes[3] == 'F'.code.toByte() &&
            headerBytes[8] == 'W'.code.toByte() &&
            headerBytes[9] == 'E'.code.toByte() &&
            headerBytes[10] == 'B'.code.toByte() &&
            headerBytes[11] == 'P'.code.toByte()
        ) {
            return "webp"
        }
        if (headerLength >= 3 &&
            (headerBytes[0].toInt() and 0xFF) == 0xFF &&
            (headerBytes[1].toInt() and 0xFF) == 0xD8 &&
            (headerBytes[2].toInt() and 0xFF) == 0xFF
        ) {
            return "jpg"
        }
        return "jpg"
    }

    private fun ensureSoftwareBitmap(bitmap: Bitmap): Bitmap {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            bitmap.config == Bitmap.Config.HARDWARE
        ) {
            bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
        } else {
            bitmap
        }
    }

    fun deletePrivateThumbnail(imageRef: String) {
        if (!imageRef.startsWith("file://")) return
        runCatching {
            val path = Uri.parse(imageRef).path ?: return
            if (path.contains("/captured_thumbs/")) {
                java.io.File(path).takeIf { it.exists() }?.delete()
            }
        }
    }

    fun pruneUnusedThumbnails(context: Context, activeImageRefs: Set<String>) {
        runCatching {
            val dir = java.io.File(context.filesDir, "captured_thumbs")
            if (!dir.exists()) return
            val keepPaths = activeImageRefs
                .filter { it.startsWith("file://") }
                .mapNotNull { Uri.parse(it).path }
                .toSet()
            dir.listFiles()?.forEach { file ->
                if (file.absolutePath !in keepPaths) {
                    file.delete()
                }
            }
        }
    }
}
