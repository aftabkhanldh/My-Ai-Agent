package me.rerere.rikkahub.data.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

object SafeImageCompressor {
    private const val TAG = "SafeImageCompressor"

    data class CompressedImage(
        val bytes: ByteArray,
        val mimeType: String,
        val width: Int,
        val height: Int,
        val originalWidth: Int,
        val originalHeight: Int
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is CompressedImage) return false
            return bytes.contentEquals(other.bytes) &&
                mimeType == other.mimeType &&
                width == other.width &&
                height == other.height &&
                originalWidth == other.originalWidth &&
                originalHeight == other.originalHeight
        }

        override fun hashCode(): Int {
            var result = bytes.contentHashCode()
            result = 31 * result + mimeType.hashCode()
            result = 31 * result + width
            result = 31 * result + height
            result = 31 * result + originalWidth
            result = 31 * result + originalHeight
            return result
        }
    }

    suspend fun compressForVision(
        context: Context,
        uri: Uri,
        maxDimension: Int = 1024,
        maxBytes: Int = 600_000
    ): CompressedImage = withContext(Dispatchers.IO) {
        require(maxDimension > 0) { "maxDimension must be > 0" }
        require(maxBytes > 0) { "maxBytes must be > 0" }
        val toRecycle = mutableListOf<Bitmap>()
        fun track(b: Bitmap): Bitmap {
            toRecycle.add(b)
            return b
        }
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, bounds)
            } ?: throw IllegalArgumentException("Could not open input stream for $uri")
            val origW = bounds.outWidth
            val origH = bounds.outHeight
            if (origW <= 0 || origH <= 0) {
                throw IllegalArgumentException("Could not decode image bounds for $uri")
            }
            var sample = calculateInSampleSize(origW, origH, maxDimension)
            var bitmap: Bitmap? = null
            var config: Bitmap.Config = Bitmap.Config.ARGB_8888
            var attempts = 0
            while (bitmap == null && attempts < 3) {
                val opts = BitmapFactory.Options().apply {
                    inJustDecodeBounds = false
                    inSampleSize = sample
                    inPreferredConfig = config
                }
                try {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        bitmap = BitmapFactory.decodeStream(input, null, opts)
                    }
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "OOM decoding, retrying with RGB_565 and larger sample", e)
                    if (config == Bitmap.Config.ARGB_8888) {
                        config = Bitmap.Config.RGB_565
                    } else {
                        sample *= 2
                    }
                    attempts++
                    continue
                }
                if (bitmap == null) {
                    if (config == Bitmap.Config.ARGB_8888) {
                        config = Bitmap.Config.RGB_565
                        attempts++
                        continue
                    } else {
                        sample *= 2
                        attempts++
                        if (attempts >= 3) throw IllegalArgumentException("Could not decode image from $uri")
                        continue
                    }
                }
                bitmap?.let { track(it) }
            }
            var current = bitmap ?: throw IllegalArgumentException("Could not decode image from $uri")
            val orientation = readExifOrientation(context, uri)
            if (orientation != ExifInterface.ORIENTATION_NORMAL) {
                val rotated = applyOrientation(current, orientation)
                if (rotated != null && rotated !== current) {
                    track(rotated)
                    current = rotated
                }
            }
            val maxSide = maxOf(current.width, current.height)
            if (maxSide > maxDimension) {
                val scale = maxDimension.toFloat() / maxSide.toFloat()
                val newW = (current.width * scale).toInt().coerceAtLeast(1)
                val newH = (current.height * scale).toInt().coerceAtLeast(1)
                try {
                    val scaled = Bitmap.createScaledBitmap(current, newW, newH, true)
                    if (scaled !== current) {
                        track(scaled)
                        current = scaled
                    }
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "OOM scaling, converting to RGB_565", e)
                    if (current.config == Bitmap.Config.ARGB_8888) {
                        val rgb = current.copy(Bitmap.Config.RGB_565, false)
                        if (rgb != null) {
                            track(rgb)
                            current = rgb
                            val scaled = Bitmap.createScaledBitmap(current, newW, newH, true)
                            if (scaled !== current) {
                                track(scaled)
                                current = scaled
                            }
                        } else {
                            throw e
                        }
                    } else {
                        throw e
                    }
                }
            }
            var quality = 85
            var bytes: ByteArray? = null
            var downscaleAttempts = 0
            while (true) {
                val baos = ByteArrayOutputStream()
                val ok = current.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                if (!ok) throw IllegalStateException("Bitmap compress failed")
                bytes = baos.toByteArray()
                if (bytes.size <= maxBytes) break
                if (quality > 30) {
                    quality -= 10
                    continue
                }
                if (current.width <= 64 || current.height <= 64 || downscaleAttempts >= 5) break
                val newW = (current.width * 0.8).toInt().coerceAtLeast(64)
                val newH = (current.height * 0.8).toInt().coerceAtLeast(64)
                if (newW == current.width && newH == current.height) break
                try {
                    val scaled = Bitmap.createScaledBitmap(current, newW, newH, true)
                    if (scaled !== current) {
                        track(scaled)
                        current = scaled
                    }
                } catch (e: OutOfMemoryError) {
                    Log.w(TAG, "OOM during downscale, stopping", e)
                    break
                }
                quality = 85
                downscaleAttempts++
            }
            val finalBytes = bytes ?: throw IllegalStateException("Compression produced no bytes")
            val finalW = current.width
            val finalH = current.height
            return@withContext CompressedImage(finalBytes, "image/jpeg", finalW, finalH, origW, origH)
        } finally {
            toRecycle.forEach { b ->
                if (!b.isRecycled) {
                    try {
                        b.recycle()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
        var sample = 1
        while (width / sample > maxDimension || height / sample > maxDimension) {
            sample *= 2
        }
        return sample
    }

    private fun readExifOrientation(context: Context, uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            Log.w(TAG, "EXIF read failed", e)
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap? {
        if (orientation == ExifInterface.ORIENTATION_NORMAL) return bitmap
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(-90f)
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "OOM applying EXIF orientation", e)
            null
        }
    }
}
