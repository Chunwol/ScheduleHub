package com.moa.schedulehub.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface ImageStore {

    suspend fun persist(source: Uri): Uri

    fun remove(uri: Uri?)

    suspend fun cleanupOrphans(referenced: Set<String>): Int
}

fun createImageStore(context: Context): ImageStore = FileImageStore(context.applicationContext)

internal class FileImageStore(private val context: Context) : ImageStore {

    private val dir: File get() = File(context.filesDir, DIR_NAME).apply { mkdirs() }

    override suspend fun persist(source: Uri): Uri = withContext(Dispatchers.IO) {
        if (isOurs(source)) return@withContext source

        val target = File(dir, "${OrphanPolicy.FILE_PREFIX}${UUID.randomUUID()}${OrphanPolicy.FILE_EXTENSION}")
        val saved = runCatching { shrinkInto(source, target) }
            .onFailure { Log.w(TAG, "사진을 줄여 저장하지 못함, 원본을 그대로 복사한다: ${it.message}") }
            .getOrDefault(false)

        if (!saved) {

            val copied = runCatching { rawCopy(source, target) }
                .onFailure { Log.w(TAG, "사진을 복사하지 못함: ${it.message}") }
                .getOrDefault(false)
            if (!copied) {
                target.delete()
                return@withContext source
            }
        }
        Uri.fromFile(target)
    }

    override fun remove(uri: Uri?) {
        val path = uri?.takeIf { isOurs(it) }?.path ?: return
        runCatching { File(path).delete() }
    }

    override suspend fun cleanupOrphans(referenced: Set<String>): Int = withContext(Dispatchers.IO) {
        val files = dir.listFiles().orEmpty().map { OrphanPolicy.StoredFile(it.name, it.lastModified()) }
        val doomed = OrphanPolicy.filesToDelete(files, referenced, System.currentTimeMillis())
        doomed.count { name -> File(dir, name).delete() }
    }

    private fun shrinkInto(source: Uri, target: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openStream(source).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

        val options = BitmapFactory.Options().apply {
            inSampleSize = ImageSizing.inSampleSize(bounds.outWidth, bounds.outHeight)
        }
        val decoded = openStream(source).use { BitmapFactory.decodeStream(it, null, options) } ?: return false

        val rotated = applyExifRotation(source, decoded)
        val target1 = ImageSizing.targetSize(rotated.width, rotated.height)
        val scaled = if (target1 != null && (target1.width != rotated.width || target1.height != rotated.height)) {
            Bitmap.createScaledBitmap(rotated, target1.width, target1.height, true)
        } else {
            rotated
        }

        target.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }

        if (scaled !== rotated) scaled.recycle()
        if (rotated !== decoded) rotated.recycle()
        decoded.recycle()
        return target.length() > 0
    }

    private fun applyExifRotation(source: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            openStream(source).use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun rawCopy(source: Uri, target: File): Boolean {
        openStream(source).use { input -> target.outputStream().use(input::copyTo) }
        return target.length() > 0
    }

    private fun openStream(source: Uri): InputStream =
        context.contentResolver.openInputStream(source) ?: error("사진을 열지 못했습니다")

    private fun isOurs(uri: Uri): Boolean =
        uri.scheme == "file" && uri.path?.contains("/$DIR_NAME/") == true

    private companion object {
        const val TAG = "ImageStore"
        const val DIR_NAME = "posters"
        const val JPEG_QUALITY = 85
    }
}

internal data class PixelSize(val width: Int, val height: Int)

internal object ImageSizing {

    const val MAX_LONG_EDGE = 1600

    fun inSampleSize(width: Int, height: Int, maxLongEdge: Int = MAX_LONG_EDGE): Int {
        if (width <= 0 || height <= 0 || maxLongEdge <= 0) return 1
        val longEdge = maxOf(width, height).toLong()

        var sample = 1L
        while (longEdge / (sample * 2) >= maxLongEdge) sample *= 2
        return sample.toInt()
    }

    fun targetSize(width: Int, height: Int, maxLongEdge: Int = MAX_LONG_EDGE): PixelSize? {
        if (width <= 0 || height <= 0 || maxLongEdge <= 0) return null
        val longEdge = maxOf(width, height)
        if (longEdge <= maxLongEdge) return PixelSize(width, height)

        val shortEdge = minOf(width, height)
        val scaledShort = ((shortEdge.toLong() * maxLongEdge + longEdge / 2) / longEdge)
            .toInt()
            .coerceAtLeast(1)
        return if (width >= height) {
            PixelSize(maxLongEdge, scaledShort)
        } else {
            PixelSize(scaledShort, maxLongEdge)
        }
    }
}

internal object OrphanPolicy {

    const val FILE_PREFIX = "poster_"
    const val FILE_EXTENSION = ".jpg"

    const val DEFAULT_GRACE_MILLIS: Long = 10 * 60 * 1000L

    data class StoredFile(val name: String, val lastModifiedMillis: Long)

    fun isPosterFileName(name: String): Boolean =
        name.length > FILE_PREFIX.length + FILE_EXTENSION.length &&
            name.startsWith(FILE_PREFIX) &&
            name.endsWith(FILE_EXTENSION)

    fun filesToDelete(
        files: List<StoredFile>,
        referenced: Set<String>,
        nowMillis: Long,
        graceMillis: Long = DEFAULT_GRACE_MILLIS,
    ): List<String> {
        val grace = graceMillis.coerceAtLeast(0L)
        val references = referenced.filter { it.isNotBlank() }
        return files
            .asSequence()
            .filter { isPosterFileName(it.name) }
            .filter { it.lastModifiedMillis > 0L && nowMillis - it.lastModifiedMillis > grace }

            .filter { file -> references.none { it.contains(file.name) } }
            .map { it.name }
            .toList()
    }
}
