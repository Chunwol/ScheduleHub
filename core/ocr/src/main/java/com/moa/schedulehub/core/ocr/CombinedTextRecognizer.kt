package com.moa.schedulehub.core.ocr

import android.net.Uri
import com.moa.schedulehub.core.model.RecognizedText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException

/** 두 엔진의 인식과 근거 비교를 분리한다. 어느 한쪽이 실패해도 원문을 잃지 않는다. */
class CombinedTextRecognizer(
    private val primary: TextRecognizer,
    private val korean: TextRecognizer,
    private val merge: (RecognizedText,RecognizedText)->RecognizedText,
) : TextRecognizer {
    override suspend fun recognize(imageUri:Uri):Result<RecognizedText> = combineRecognition(
        { primary.recognize(imageUri) },{ korean.recognize(imageUri) },merge)
}

internal suspend fun combineRecognition(
    primary:suspend ()->Result<RecognizedText>,
    korean:suspend ()->Result<RecognizedText>,
    merge:(RecognizedText,RecognizedText)->RecognizedText,
):Result<RecognizedText> = coroutineScope {
        suspend fun attempt(read:suspend ()->Result<RecognizedText>):Result<RecognizedText> = try { read() }
            catch(e:CancellationException){throw e}
            catch(e:Exception){Result.failure(e)}
            catch(e:LinkageError){Result.failure(IllegalStateException("인식기를 준비하지 못했습니다",e))}
        val first=async { attempt(primary) }
        val second=async { attempt(korean) }
        val a=first.await()
        val b=second.await()
        when {
            a.isSuccess && b.isSuccess -> try { Result.success(merge(a.getOrThrow(),b.getOrThrow())) }
                catch(e:CancellationException){throw e}
                catch(e:Exception){Result.success(a.getOrThrow().copy(sourceTexts=listOf(a.getOrThrow().text,b.getOrThrow().text)))}
            a.isSuccess -> a
            else -> b
        }
}
