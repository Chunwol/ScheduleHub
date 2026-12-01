package com.moa.schedulehub.core.llm

import com.google.gson.annotations.SerializedName
import retrofit2.Call
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

/** OpenRouter 채팅 API. 수업의 TourApiService처럼 주소와 방식만 적어 둔다. */
interface OpenRouterApi {
    @POST("chat/completions")
    fun chat(
        @Header("Authorization") authorization: String,
        @Body request: ChatRequest,
    ): Call<ChatResponse>
}

/** 요청 본문 */
data class ChatRequest(
    val model: String,
    val temperature: Int,
    val messages: List<ChatMessage>,
)

/** content는 글 한 줄(String) 또는 글+사진 조각 목록(List<ContentPart>) 중 하나다 */
data class ChatMessage(
    val role: String,
    val content: Any,
)

data class ContentPart(
    val type: String,
    val text: String? = null,
    @SerializedName("image_url") val imageUrl: ImageUrl? = null,
)

data class ImageUrl(val url: String)

/** 응답: choices[0].message.content 만 쓴다 */
data class ChatResponse(val choices: List<Choice>?)

data class Choice(val message: ResponseMessage?)

data class ResponseMessage(val content: String?)

/** 오류 응답: {"error":{"message":"..."}} */
data class ErrorResponse(val error: ErrorBody?)

data class ErrorBody(val message: String?)
