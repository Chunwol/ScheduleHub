package com.moa.schedulehub.core.llm

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * 모델 파일을 안전하게 옮겨 담는다. 안드로이드 없이 돌아가서 기기 없이 시험한다.
 *
 * 수백 MB 를 복사하다가 앱이 꺼지거나 저장 공간이 모자라면 반쯤 쓴 파일이 남는다.
 * 그 파일을 모델로 착각해 열면 MediaPipe 가 네이티브 쪽에서 죽을 수 있다.
 * 그래서 다른 이름(.part)에 끝까지 쓰고, 크기가 정확히 맞을 때만 제 이름으로 바꾼다.
 */
internal object ModelFileCopier {

    /** 저장 공간을 이만큼은 남겨 둔다. 꽉 채우면 DB 쓰기 같은 다른 동작이 실패한다 */
    const val SPACE_MARGIN_BYTES = 50L * 1024 * 1024

    class NotEnoughSpaceException(val neededBytes: Long, val availableBytes: Long) :
        IOException("저장 공간이 부족합니다 (필요 ${neededBytes / MB}MB, 남은 공간 ${availableBytes / MB}MB)")

    class SizeMismatchException(val expected: Long, val actual: Long) :
        IOException("모델 파일 크기가 맞지 않습니다 (예상 $expected, 실제 $actual)")

    /**
     * @param availableBytes 대상 폴더의 남은 공간. 테스트에서 바꿔 넣을 수 있게 밖에서 받는다.
     *                       null 이면 폴더를 만든 뒤에 잰다
     * @param onProgress 0~100. 같은 값은 두 번 부르지 않는다
     */
    suspend fun copyVerified(
        input: InputStream,
        target: File,
        expectedBytes: Long,
        availableBytes: Long? = null,
        onProgress: (Int) -> Unit = {},
    ): File {
        // 폴더부터 만든다. 없는 폴더의 usableSpace 는 0 이라, 먼저 재면 공간이 넉넉해도 "부족" 으로 나온다.
        // 첫 실행에서 models 폴더가 없어 에뮬레이터에서 실제로 이렇게 설치가 막혔다
        val parent = target.absoluteFile.parentFile
        parent?.mkdirs()
        val available = availableBytes ?: parent?.usableSpace ?: Long.MAX_VALUE
        val needed = expectedBytes + SPACE_MARGIN_BYTES
        if (available < needed) {
            input.close()
            throw NotEnoughSpaceException(needed, available)
        }

        val part = File(parent, "${target.name}.part")
        part.delete()

        try {
            var written = 0L
            var lastPercent = -1
            input.use { source ->
                part.outputStream().use { sink ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer)
                        if (read < 0) break
                        sink.write(buffer, 0, read)
                        written += read
                        if (expectedBytes > 0) {
                            val percent = (written * 100 / expectedBytes).toInt().coerceIn(0, 100)
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
            if (written != expectedBytes) throw SizeMismatchException(expectedBytes, written)

            if (!part.renameTo(target)) {
                // 윈도우처럼 덮어쓰기가 안 되는 파일 시스템이 있다. 비우고 한 번 더
                target.delete()
                if (!part.renameTo(target)) {
                    // 다른 쪽이 먼저 같은 파일을 넣었을 수 있다. 내용이 같으니 그걸 쓴다
                    if (target.length() == expectedBytes) return target
                    throw IOException("모델 파일을 제자리로 옮기지 못했습니다")
                }
            }
            return target
        } catch (e: Throwable) {
            // 취소든 오류든 반쯤 쓴 파일은 남기지 않는다
            part.delete()
            throw e
        }
    }

    private const val BUFFER_SIZE = 1 shl 20
    private const val MB = 1024L * 1024
}
