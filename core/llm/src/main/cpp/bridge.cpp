#include <jni.h>
#include <android/log.h>
#include <llama.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

namespace {
using Clock = std::chrono::steady_clock;
long long elapsed(Clock::time_point start) {
    return std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - start).count();
}
struct Engine {
    llama_model * model = nullptr;
    llama_context * context = nullptr;
    std::mutex operation;
    std::atomic<int64_t> cancelledThrough{0};
    int64_t request = 0;
    std::chrono::steady_clock::time_point deadline;
    ~Engine() { if (context) llama_free(context); if (model) llama_model_free(model); }
    bool aborted() const {
        return cancelledThrough.load() >= request || std::chrono::steady_clock::now() >= deadline;
    }
};
std::mutex registryLock;
std::unordered_map<int64_t, std::shared_ptr<Engine>> registry;
std::atomic<int64_t> nextHandle{1};
std::once_flag initialized;
std::shared_ptr<Engine> get(int64_t handle) {
    std::lock_guard<std::mutex> lock(registryLock);
    auto it = registry.find(handle);
    if (it == registry.end()) throw std::runtime_error("Model handle is closed");
    return it->second;
}
void fail(JNIEnv * env, const char * message) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), message);
}
bool abortCallback(void * data) { return static_cast<Engine *>(data)->aborted(); }
std::string bytes(JNIEnv * env, jbyteArray value) {
    auto length = env->GetArrayLength(value);
    std::string out(length, '\0');
    env->GetByteArrayRegion(value, 0, length, reinterpret_cast<jbyte *>(out.data()));
    return out;
}
bool completeObject(const std::string & text) {
    int depth = 0; bool inString = false, escaped = false, started = false;
    for (char ch : text) {
        if (escaped) { escaped = false; continue; }
        if (inString && ch == '\\') { escaped = true; continue; }
        if (ch == '"') { inString = !inString; continue; }
        if (!inString) {
            if (ch == '{') { ++depth; started = true; }
            if (ch == '}' && --depth == 0 && started) return true;
        }
    }
    return false;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_moa_schedulehub_core_llm_LlamaBridge_load(JNIEnv * env, jobject, jstring path, jint threads) {
    const char * nativePath = env->GetStringUTFChars(path, nullptr);
    std::string modelPath(nativePath);
    env->ReleaseStringUTFChars(path, nativePath);
    try {
        const auto start = Clock::now();
        std::call_once(initialized, [] { llama_backend_init(); });
        auto engine = std::make_shared<Engine>();
        auto modelParams = llama_model_default_params();
        modelParams.n_gpu_layers = 0;
        modelParams.use_mmap = true;
        engine->model = llama_model_load_from_file(modelPath.c_str(), modelParams);
        if (!engine->model) throw std::runtime_error("Could not load GGUF model");
        auto params = llama_context_default_params();
        params.n_ctx = 2048; params.n_batch = 256; params.n_ubatch = 64;
        params.n_threads = std::clamp(static_cast<int>(threads), 1, 4);
        params.n_threads_batch = params.n_threads;
        params.offload_kqv = false;
        params.no_perf = true;
        engine->context = llama_init_from_model(engine->model, params);
        if (!engine->context) throw std::runtime_error("Could not allocate model context");
        llama_set_abort_callback(engine->context, abortCallback, engine.get());
        __android_log_print(ANDROID_LOG_INFO, "ScheduleHubLlama", "model_load_ms=%lld", elapsed(start));
        auto handle = nextHandle.fetch_add(1);
        std::lock_guard<std::mutex> lock(registryLock);
        registry.emplace(handle, engine);
        return handle;
    } catch (const std::exception & error) { fail(env, error.what()); return 0; }
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_moa_schedulehub_core_llm_LlamaBridge_generate(JNIEnv * env, jobject, jlong handle,
    jlong request, jbyteArray promptBytes, jbyteArray grammarBytes, jint maxTokens, jint timeoutMs) {
    try {
        const auto start = Clock::now();
        auto engine = get(handle);
        std::lock_guard<std::mutex> lock(engine->operation);
        engine->request = request;
        engine->deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeoutMs);
        if (engine->aborted()) throw std::runtime_error("Inference cancelled");
        const auto * vocab = llama_model_get_vocab(engine->model);
        auto prompt = bytes(env, promptBytes);
        auto grammar = bytes(env, grammarBytes);
        int count = -llama_tokenize(vocab, prompt.data(), prompt.size(), nullptr, 0, true, true);
        if (count <= 0 || count + maxTokens > static_cast<int>(llama_n_ctx(engine->context)))
            throw std::runtime_error("Input exceeds model context; keep the draft or split the document");
        std::vector<llama_token> tokens(count);
        count = llama_tokenize(vocab, prompt.data(), prompt.size(), tokens.data(), count, true, true);
        if (count <= 0) throw std::runtime_error("Tokenization failed");
        __android_log_print(ANDROID_LOG_INFO, "ScheduleHubLlama", "input_tokens=%d", count);
        llama_memory_clear(llama_get_memory(engine->context), true);
        for (int offset = 0; offset < count; offset += 256) {
            if (engine->aborted()) throw std::runtime_error("Inference cancelled or timed out");
            auto batch = llama_batch_get_one(tokens.data() + offset, std::min(256, count - offset));
            if (llama_decode(engine->context, batch) != 0) throw std::runtime_error("Prompt decode failed or cancelled");
        }
        __android_log_print(ANDROID_LOG_INFO, "ScheduleHubLlama", "prefill_ms=%lld", elapsed(start));
        using Sampler = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
        Sampler sampler(llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
        auto * constraint = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
        if (!constraint) throw std::runtime_error("Invalid output grammar");
        llama_sampler_chain_add(sampler.get(), constraint);
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
        std::string output;
        for (int index = 0; index < maxTokens; ++index) {
            if (engine->aborted()) throw std::runtime_error("Inference cancelled or timed out");
            auto token = llama_sampler_sample(sampler.get(), engine->context, -1);
            if (llama_vocab_is_eog(vocab, token)) break;
            std::vector<char> piece(256);
            int n = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
            if (n < 0) { piece.resize(-n); n = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false); }
            if (n < 0) throw std::runtime_error("Invalid token bytes");
            output.append(piece.data(), n);
            if ((index + 1) % 16 == 0)
                __android_log_print(ANDROID_LOG_INFO, "ScheduleHubLlama", "generated_tokens=%d elapsed_ms=%lld", index + 1, elapsed(start));
            if (completeObject(output)) break;
            if (llama_decode(engine->context, llama_batch_get_one(&token, 1)) != 0)
                throw std::runtime_error("Generation failed or cancelled");
        }
        if (!completeObject(output)) throw std::runtime_error("Incomplete AI response; keeping the draft");
        __android_log_print(ANDROID_LOG_INFO, "ScheduleHubLlama", "completed_ms=%lld output_bytes=%zu", elapsed(start), output.size());
        auto result = env->NewByteArray(output.size());
        env->SetByteArrayRegion(result, 0, output.size(), reinterpret_cast<const jbyte *>(output.data()));
        return result;
    } catch (const std::exception & error) { fail(env, error.what()); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_moa_schedulehub_core_llm_LlamaBridge_cancel(JNIEnv *, jobject, jlong handle, jlong request) {
    try {
        auto engine = get(handle);
        auto previous = engine->cancelledThrough.load();
        while (previous < request && !engine->cancelledThrough.compare_exchange_weak(previous, request)) {}
    } catch (...) { /* Closing an already released handle is harmless. */ }
}

extern "C" JNIEXPORT void JNICALL
Java_com_moa_schedulehub_core_llm_LlamaBridge_release(JNIEnv *, jobject, jlong handle) {
    std::lock_guard<std::mutex> lock(registryLock);
    registry.erase(handle); // Active generation retains its shared pointer until it has stopped.
}
