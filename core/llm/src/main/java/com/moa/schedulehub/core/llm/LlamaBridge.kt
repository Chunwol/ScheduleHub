package com.moa.schedulehub.core.llm

internal object LlamaBridge {
    init { System.loadLibrary("schedulehub_llama") }
    external fun load(path: String, threads: Int): Long
    external fun generate(handle: Long, request: Long, prompt: ByteArray, grammar: ByteArray, maxTokens: Int, timeoutMs: Int): ByteArray
    external fun cancel(handle: Long, request: Long)
    external fun release(handle: Long)
}
