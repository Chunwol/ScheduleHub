package com.moa.schedulehub.core.llm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** 취소된 네이티브 추론이 끝나기 전에 세션을 닫거나 다음 요청에 엔진을 빌려주지 않는다. */
internal object AsyncGeneration {
    suspend fun run(
        timeoutMs:Long,
        drainMs:Long=2_000,
        start:((Result<String>)->Unit)->Unit,
        cancel:()->Unit,
        close:()->Unit,
        quarantine:()->Unit,
    ):String {
        val completed=CompletableDeferred<Result<String>>()
        val closeAfterCallback=AtomicBoolean(false)
        val closed=AtomicBoolean(false)
        fun dispose() { if(closed.compareAndSet(false,true))runCatching(close) }
        try {
            start { result ->
                completed.complete(result)
                if(closeAfterCallback.get())dispose()
            }
        } catch(e:Throwable) { dispose();throw e }
        try {
            return withTimeout(timeoutMs) { completed.await().getOrThrow() }
        } catch(e:CancellationException) {
            runCatching(cancel)
            val drained=withContext(NonCancellable) {
                withTimeoutOrNull(drainMs) { completed.await();true } ?: false
            }
            if(!drained)quarantine()
            throw e
        } finally {
            closeAfterCallback.set(true)
            if(completed.isCompleted)dispose()
        }
    }
}
