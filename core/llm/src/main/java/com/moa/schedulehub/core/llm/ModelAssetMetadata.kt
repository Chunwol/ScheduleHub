package com.moa.schedulehub.core.llm

import org.json.JSONArray

data class ModelFileMetadata(
    val fileName: String,
    val expectedBytes: Long,
    val sha256: String,
)

fun interface ModelMetadataProvider {
    fun metadata(fileName: String): ModelFileMetadata?
}

class ModelAssetMetadata private constructor(
    private val values: Map<String, ModelFileMetadata>,
) : ModelMetadataProvider {
    override fun metadata(fileName: String): ModelFileMetadata? = values[fileName]

    companion object {
        fun parse(json: String): ModelAssetMetadata {
            try {
                val rows = JSONArray(json)
                val entries = LinkedHashMap<String, ModelFileMetadata>(rows.length())
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONObject(index)
                    val path = row.getString("path").trim()
                    require(path.isNotBlank()) { "모델 경로가 비어 있습니다" }
                    // OCR assets also live in this manifest, but have repeated basenames such as
                    // inference.onnx. The LLM provider is intentionally scoped to bundled models.
                    if (!path.startsWith(BUNDLED_MODEL_PREFIX)) continue
                    val bytes = row.getLong("bytes")
                    val sha256 = row.getString("sha256").trim().lowercase()
                    require(bytes > 0) { "모델 크기는 양수여야 합니다: $path" }
                    require(sha256.matches(SHA256_PATTERN)) { "SHA-256 형식이 올바르지 않습니다: $path" }

                    val fileName = path.substringAfterLast('/').takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("모델 파일 이름이 비어 있습니다: $path")
                    val metadata = ModelFileMetadata(fileName, bytes, sha256)
                    require(entries.putIfAbsent(fileName, metadata) == null) {
                        "중복 모델 파일 이름입니다: $fileName"
                    }
                }
                return ModelAssetMetadata(entries)
            } catch (error: IllegalArgumentException) {
                throw error
            } catch (error: Exception) {
                throw IllegalArgumentException("모델 메타데이터를 읽을 수 없습니다", error)
            }
        }

        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")
        private const val BUNDLED_MODEL_PREFIX = "bundled-model/models/"
    }
}
