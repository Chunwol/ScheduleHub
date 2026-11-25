package com.moa.schedulehub.core.llm

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

/** Streams a model to a verified temporary file, then commits it. Cancellation ends at the final pre-commit check. */
internal object ModelFileCopier {
    const val SPACE_MARGIN_BYTES = 50L * 1024 * 1024

    class NotEnoughSpaceException(val neededBytes: Long, val availableBytes: Long) :
        IOException("저장 공간이 부족합니다 (필요 ${neededBytes / MB}MB, 남은 공간 ${availableBytes / MB}MB)")

    class SizeMismatchException(val expected: Long, val actual: Long) :
        IOException("모델 파일 크기가 맞지 않습니다 (예상 $expected, 실제 $actual)")

    class HashMismatchException : IOException("모델 파일 SHA-256이 맞지 않습니다")

    @OptIn(InternalCoroutinesApi::class)
    suspend fun copyVerified(
        input: InputStream,
        target: File,
        metadata: ModelFileMetadata,
        availableBytes: Long? = null,
        onProgress: (Int) -> Unit = {},
        beforeActivate: () -> Unit = {},
        onCommitStarted: () -> Unit = {},
        afterActivateBeforeCleanup: () -> Unit = {},
    ): File {
        require(metadata.expectedBytes > 0) { "모델 크기는 양수여야 합니다" }
        require(metadata.sha256.matches(Regex("[0-9a-f]{64}"))) { "SHA-256 형식이 올바르지 않습니다" }

        val parent = target.absoluteFile.parentFile
        parent?.mkdirs()
        val available = availableBytes ?: parent?.usableSpace ?: Long.MAX_VALUE
        val needed = metadata.expectedBytes + SPACE_MARGIN_BYTES
        if (available < needed) {
            input.close()
            throw NotEnoughSpaceException(needed, available)
        }

        val part = File(parent, "${target.name}.part")
        part.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        val cancellationClose = currentCoroutineContext()[Job]?.invokeOnCompletion(
            onCancelling = true,
            invokeImmediately = false,
        ) { cause ->
            if (cause is CancellationException) runCatching { input.close() }
        }
        try {
            var written = 0L
            var lastPercent = -1
            input.use { source ->
                FileOutputStream(part).use { sink ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        if (written + read > metadata.expectedBytes) {
                            throw SizeMismatchException(metadata.expectedBytes, written + read)
                        }
                        sink.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        written += read
                        val percent = (written * 100 / metadata.expectedBytes).toInt().coerceIn(0, 100)
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                    sink.fd.sync()
                }
            }
            currentCoroutineContext().ensureActive()
            if (written != metadata.expectedBytes) throw SizeMismatchException(metadata.expectedBytes, written)
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (actualHash != metadata.sha256) throw HashMismatchException()

            currentCoroutineContext().ensureActive()
            beforeActivate()
            currentCoroutineContext().ensureActive()
            onCommitStarted()
            // This is the commit boundary: cancellation is honored before it and the
            // synchronous backup/rename transaction completes once it begins.
            currentCoroutineContext().ensureActive()
            replaceKeepingBackup(part, target, afterActivateBeforeCleanup)
            return target
        } catch (error: Throwable) {
            part.delete()
            try {
                currentCoroutineContext().ensureActive()
            } catch (cancel: CancellationException) {
                throw cancel
            }
            throw error
        } finally {
            cancellationClose?.dispose()
        }
    }

    /** Restore a backup left by a process death during the non-atomic replacement fallback. */
    fun recover(target: File, metadata: ModelFileMetadata? = null) {
        val part = File(target.parentFile, "${target.name}.part")
        val backup = File(target.parentFile, "${target.name}.backup")
        part.delete()
        if (!backup.exists()) return
        val targetValid = target.exists() && (metadata == null || isValid(target, metadata))
        val backupValid = metadata == null || isValid(backup, metadata)
        if (!targetValid && backup.exists() && (backupValid || !target.exists())) {
            target.delete()
            if (!backup.renameTo(target)) throw IOException("이전 모델을 복원하지 못했습니다")
        } else if (targetValid) {
            backup.delete()
        }
    }

    private fun isValid(file: File, metadata: ModelFileMetadata): Boolean {
        if (file.length() != metadata.expectedBytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).buffered().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == metadata.sha256
    }

    private fun replaceKeepingBackup(part: File, target: File, onActivated: () -> Unit) {
        val backup = File(target.parentFile, "${target.name}.backup")
        backup.delete()
        val hadTarget = target.exists()
        if (hadTarget && !target.renameTo(backup)) throw IOException("기존 모델을 임시 보관하지 못했습니다")
        try {
            if (!part.renameTo(target)) throw IOException("검증된 모델을 활성 경로로 옮기지 못했습니다")
            onActivated()
            backup.delete()
        } catch (error: Throwable) {
            if (hadTarget && backup.exists()) {
                target.delete()
                if (!backup.renameTo(target)) {
                    throw IOException("가져오기 실패 후 기존 모델을 복원하지 못했습니다", error)
                }
            } else if (!hadTarget) {
                target.delete()
            }
            throw error
        }
    }

    private const val BUFFER_SIZE = 1 shl 20
    private const val MB = 1024L * 1024
}
