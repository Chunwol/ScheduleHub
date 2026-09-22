package com.moa.schedulehub.core.llm

import java.io.File
import java.io.IOException

/** 네이티브 초기화가 끝난 캐시만 다음 실행에서 재사용한다. 호출은 엔진 생성 잠금 안에서 한다. */
internal class CpuModelCache(cacheDir: File, modelName: String, private val configuration: String) {
    init {
        require(modelName.isNotBlank() && modelName !in setOf(".", ".."))
        require('/' !in modelName && '\\' !in modelName)
    }

    private val directory = cacheDir.canonicalFile
    private val cache = File(directory, "$modelName.xnnpack_cache")
    private val receipt = File(directory, "$modelName.xnnpack_cache.ready")

    /** 중단된 빌드나 설정이 다른 캐시는 모델에 넘기기 전에 버린다. 다른 파일은 건드리지 않는다. */
    fun prepare(): Boolean {
        check(directory.isDirectory || directory.mkdirs()) { "AI 캐시 폴더를 만들지 못했습니다" }
        checkContained(cache)
        checkContained(receipt)
        val reusable = cache.isFile && cache.length() > 0L && receipt.isFile &&
            runCatching { receipt.readText() == stamp() }.getOrDefault(false)
        // 캐시를 읽다가 프로세스가 종료되어도 다음 실행에서 그대로 다시 읽지 않는다.
        removeFile(receipt)
        if (!reusable) removeFile(cache)
        return reusable
    }

    /** createFromOptions가 반환된 뒤에만 호출한다. 파일 생성 자체는 완료의 근거가 아니다. */
    fun markReady(): Boolean {
        checkContained(cache)
        checkContained(receipt)
        if (!cache.isFile || cache.length() == 0L) return false
        receipt.outputStream().use { stream ->
            stream.write(stamp().toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        return true
    }

    private fun stamp() = "cpu-cache-v1\n$configuration\n${cache.length()}\n${cache.lastModified()}\n"

    private fun checkContained(file: File) {
        check(file.canonicalFile == file.absoluteFile) { "AI 캐시 경로가 바뀌었습니다" }
    }

    private fun removeFile(file: File) {
        if (!file.exists()) return
        if (!file.isFile || !file.delete()) throw IOException("AI 캐시를 초기화하지 못했습니다: ${file.name}")
    }
}
