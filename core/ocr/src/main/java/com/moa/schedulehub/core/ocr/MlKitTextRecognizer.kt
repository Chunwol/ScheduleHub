package com.moa.schedulehub.core.ocr

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.TextLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.suspendCoroutine

/**
 * ML Kit 한국어 문자 인식. 기기 안에서 돌고 무료, 호출 제한 없음.
 * 통신이 안 되는 곳에서도 글자는 읽힌다.
 *
 * 인식 결과를 그대로 이어붙이지 않고 **블록 → 줄** 순서로 줄바꿈을 살린다.
 * 뒤에서 제목·장소를 줄 단위로 추측하기 때문에 줄 구분이 있어야 한다.
 *
 * 줄마다 **글자 높이와 신뢰도**도 같이 담는다.
 * 포스터는 제목을 크게 쓰므로 글자 크기가 제목을 찾는 단서이고,
 * 신뢰도는 장식 글꼴 때문에 뭉개진 줄을 걸러 내는 데 쓴다.
 */
class MlKitTextRecognizer(private val context: Context, private val enhanced: Boolean = true, private val detailed: Boolean = false) : TextRecognizer {

    private val recognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    override suspend fun recognize(imageUri: Uri): Result<RecognizedText> =
        withContext(Dispatchers.IO) {
            try {
                if (!enhanced) {
                    val image = InputImage.fromFilePath(context, imageUri)
                    return@withContext Result.success(RecognizedText(read(image)))
                }
                val bitmap=OcrBitmapDecoder.decode(context,imageUri)
                try {
                    var lines=read(InputImage.fromBitmap(bitmap,0))
                    val strips=OcrImageRegions.strips(bitmap.width,bitmap.height)
                    val smallRegions=if(detailed)SmallTextRegions.plan(bitmap.width,bitmap.height,lines)else emptyList()
                    if(strips.isNotEmpty() || bitmap.height>=600 || bitmap.width<400 || smallRegions.isNotEmpty()) {
                        // 작은 본문과 장식 제목을 둘로 나누어 다시 읽는다. 동시 비트맵을 제한한다.
                        val regions=if(smallRegions.isNotEmpty())smallRegions.map { OcrImageRegions.Region(it.left,it.top,it.width,it.height) }else if(strips.isNotEmpty())strips else if(bitmap.width<400)
                            listOf(OcrImageRegions.Region(0,0,bitmap.width,bitmap.height)) else
                            listOf(0,(bitmap.height*.4).toInt()).map { OcrImageRegions.Region(0,it,bitmap.width,minOf((bitmap.height*.6).toInt(),bitmap.height-it)) }
                        for(region in regions) {
                            coroutineContext.ensureActive()
                            val start=region.top
                            val h=region.height
                            val crop=Bitmap.createBitmap(bitmap,region.left,start,region.width,h)
                            val scale=if(bitmap.width<400)OcrImageRegions.scale(crop.width,crop.height)else (1600f/crop.width).coerceIn(1f,if(detailed)3f else 2f)
                            val zoom=if(scale>1f)Bitmap.createScaledBitmap(crop,(crop.width*scale).toInt(),(h*scale).toInt(),true)else crop
                            try {
                                val extra=read(InputImage.fromBitmap(zoom,0)).map { it.copy(left=(it.left/scale).toInt()+region.left,top=(it.top/scale).toInt()+start,width=(it.width/scale).toInt(),height=(it.height/scale).toInt()) }
                                lines=OcrLineMerger.merge(lines,extra)
                            } finally { if(zoom!==crop)zoom.recycle();if(crop!==bitmap)crop.recycle() }
                        }
                    }
                    Result.success(RecognizedText(lines))
                } finally { bitmap.recycle() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Result.failure(error) }
        }

    private suspend fun read(image: InputImage): List<TextLine> {
        // ML Kit 작업에는 취소 API가 없다. 완료 전 비트맵을 해제하면 네이티브 인식이
        // 해제된 메모리를 읽을 수 있으므로, 현재 한 장만 마친 뒤 취소를 전달한다.
        val result = withContext(NonCancellable) {
            suspendCoroutine { cont ->
                recognizer.process(image)
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.resumeWithException(it) }
                    .addOnCanceledListener { cont.resumeWithException(CancellationException("문자 인식 취소")) }
            }
        }
        coroutineContext.ensureActive()
        return result.textBlocks.flatMapIndexed { blockId, block ->
                    block.lines.mapNotNull { line ->
                        val text = line.text.trim()
                        if (text.isEmpty()) return@mapNotNull null
                        val box = line.boundingBox
                        TextLine(
                            text = text,
                            height = box?.height() ?: 0,
                            top = box?.top ?: 0,
                            // 장식 글꼴이나 배경색 위의 글자는 확신이 낮게 나온다. 제목을 고를 때 쓴다
                            confidence = line.confidence,
                            left = box?.left ?: 0,
                            width = box?.width() ?: 0,
                            blockId = blockId,
                        )
                    }
        }
    }

}
