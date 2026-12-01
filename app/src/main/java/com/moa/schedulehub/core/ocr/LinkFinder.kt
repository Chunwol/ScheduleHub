package com.moa.schedulehub.core.ocr

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * 포스터에 붙은 신청 링크를 찾는다.
 *
 * 포스터는 대개 QR 로 신청을 받는다. 사람은 찍으면 그만이지만
 * 캘린더에 남는 건 글자뿐이라 나중에 다시 찾기 어렵다.
 * 그래서 QR 을 읽어 두고, 없으면 글자에서 주소를 찾아 같이 저장한다.
 *
 * 화면 로직을 기기 없이 시험할 수 있게 인터페이스로 둔다.
 */
interface LinkFinder {

    /** @return 열 수 있는 주소 하나. 못 찾으면 null */
    suspend fun find(imageUri: Uri, recognizedText: String): String?

    /** 글자만 있는 경우 (텍스트 직접 입력) */
    fun findInText(text: String): String?
}

fun createLinkFinder(context: Context): LinkFinder = MlKitLinkFinder(context.applicationContext)

/**
 * QR 을 먼저 보는 이유는 정확해서다. 글자에서 뽑은 주소는 OCR 이
 * `l` 과 `1` 같은 걸 헷갈리면 안 열리는 주소가 된다.
 */
internal class MlKitLinkFinder(private val context: Context) : LinkFinder {

    private val scanner by lazy { BarcodeScanning.getClient() }

    override suspend fun find(imageUri: Uri, recognizedText: String): String? =
        fromQrCode(imageUri) ?: findInText(recognizedText)

    override fun findInText(text: String): String? = UrlExtractor.best(text)

    private suspend fun fromQrCode(imageUri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val image = InputImage.fromFilePath(context, imageUri)
            val barcodes = suspendCancellableCoroutine { cont ->
                scanner.process(image)
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.cancel(it) }
            }
            barcodes.firstNotNullOfOrNull { code ->
                when (code.valueType) {
                    Barcode.TYPE_URL -> code.url?.url
                    // 형식이 URL 로 안 잡혀도 내용이 주소면 쓴다
                    else -> code.rawValue
                }?.let(UrlExtractor::normalizeQr)
            }
        }.onFailure { Log.w(TAG, "QR 읽기 실패: ${it.message}") }.getOrNull()
    }

    private companion object {
        const val TAG = "LinkFinder"
    }
}
