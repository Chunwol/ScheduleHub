package com.moa.schedulehub.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * 일정에 붙일 원본 사진을 앱 전용 저장소에 둔다.
 *
 * 갤러리에서 고른 사진의 Uri 는 그 화면에서만 통하는 임시 권한이라,
 * 그대로 저장해 두면 앱을 다시 켰을 때 목록에서 열지 못한다.
 * 스캐너·카메라가 만든 파일도 `cacheDir` 에 있어 시스템이 정리하면 사라진다.
 * 그래서 저장하는 시점에 `filesDir/posters` 로 복사해 두고 그 경로를 쓴다.
 */
interface ImageStore {

    /**
     * [source] 를 앱 전용 저장소로 복사하고 그 파일의 Uri 를 준다.
     * 복사에 실패하면 [source] 를 그대로 돌려준다 (사진 때문에 저장이 막히면 안 된다).
     */
    suspend fun persist(source: Uri): Uri

    /** 일정을 지울 때 같이 지운다. 앱이 만든 파일이 아니면 아무것도 안 한다 */
    fun remove(uri: Uri?)

    /**
     * 어느 일정도 참조하지 않는 포스터 파일을 지운다.
     *
     * @param referenced 지금 저장된 일정들의 imageUri 문자열. **일정을 읽지 못했으면 부르면 안 된다.**
     *                   빈 집합을 넘기면 오래된 포스터가 전부 지워진다.
     * @return 지운 파일 수
     */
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
            // 줄이지 못하는 형식이거나 메모리가 모자란 경우. 사진 때문에 일정 저장이 막히면 안 된다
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

    /**
     * 폰 카메라 원본은 긴 변이 4000px 을 넘고 한 장에 수 MB 다. 포스터 글자를 다시 알아보는 용도라
     * 긴 변 1600px 이면 충분하고, 그만큼 저장 공간과 상세 화면의 메모리를 아낀다.
     *
     * 사진이 돌아간 채로 저장되는 걸 막으려고 EXIF 방향을 실제 픽셀에 적용한다.
     * 우리가 다시 저장한 파일에는 EXIF 가 없어서, 방향을 적용하지 않으면 눕거나 뒤집힌 채로 남는다.
     *
     * @return 줄여 저장했으면 true. 이미지가 아니거나 디코딩이 안 되면 false
     */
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

    /** 이미 우리가 복사해 둔 파일이면 다시 손대지 않는다 */
    private fun isOurs(uri: Uri): Boolean =
        uri.scheme == "file" && uri.path?.contains("/$DIR_NAME/") == true

    private companion object {
        const val TAG = "ImageStore"
        const val DIR_NAME = "posters"
        const val JPEG_QUALITY = 85
    }
}
