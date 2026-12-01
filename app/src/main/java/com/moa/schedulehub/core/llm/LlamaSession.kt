package com.moa.schedulehub.core.llm

import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** JNI를 감싸 JVM에서도 대기·취소·직렬 실행을 확인할 수 있게 한다. */
internal interface NativeLlama {
    fun load(path: String): Long
    fun generate(handle: Long, request: Long, prompt: String): String
    fun cancel(handle: Long, request: Long)
    fun release(handle: Long)
}

internal class LlamaSession(
    private val path: () -> String,
    private val native: NativeLlama = object : NativeLlama {
        override fun load(path: String) = LlamaBridge.load(path, Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
        override fun generate(handle: Long, request: Long, prompt: String) = LlamaBridge.generate(
            handle, request, prompt.toByteArray(Charsets.UTF_8), GgufPrompt.grammar.toByteArray(Charsets.UTF_8),
            512, 45_000,
        ).toString(Charsets.UTF_8)
        override fun cancel(handle: Long, request: Long) = LlamaBridge.cancel(handle, request)
        override fun release(handle: Long) = LlamaBridge.release(handle)
    },
) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "schedulehub-llama").apply { isDaemon = true } }
    private val sequence = AtomicLong()
    private val active = AtomicLong()
    private val handle = AtomicLong()
    private val closed = AtomicBoolean()

    suspend fun run(prompt: String?, onProgress: (String) -> Unit = {}): String = suspendCancellableCoroutine { continuation ->
        val requestId = AtomicLong()
        continuation.invokeOnCancellation {
            // 대기 중인 요청의 취소가 앞에서 실행 중인 다른 요청을 중단시키지 않게 한다.
            val request = requestId.get()
            if (request != 0L && active.get() == request) handle.get().takeIf { it != 0L }?.let { native.cancel(it, request) }
        }
        try {
            check(!closed.get()) { "모델 실행기가 닫혔습니다" }
            worker.execute {
                if (!continuation.isActive) return@execute
                val request = sequence.incrementAndGet()
                requestId.set(request)
                val result = runCatching {
                    check(!closed.get()) { "모델 실행기가 닫혔습니다" }
                    if (handle.get() == 0L) {
                        onProgress("AI 모델을 메모리에 올리고 있어요")
                        handle.set(native.load(path()))
                        check(handle.get() != 0L) { "모델을 올리지 못했습니다" }
                    }
                    active.set(request)
                    if (!continuation.isActive || prompt == null) ""
                    else {
                        onProgress("AI가 원문에서 여러 일정을 정리하고 있어요")
                        native.generate(handle.get(), request, prompt)
                    }
                }
                active.compareAndSet(request, 0)
                if (continuation.isActive) continuation.resumeWith(result)
            }
        } catch (error: Exception) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(error))
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val request = active.get()
        val model = handle.get()
        if (request != 0L && model != 0L) native.cancel(model, request)
        worker.execute { handle.getAndSet(0).takeIf { it != 0L }?.let(native::release) }
        worker.shutdown()
    }
}
