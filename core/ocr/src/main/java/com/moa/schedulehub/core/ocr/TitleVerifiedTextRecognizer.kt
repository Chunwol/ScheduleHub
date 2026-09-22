package com.moa.schedulehub.core.ocr

import android.net.Uri
import com.moa.schedulehub.core.model.RecognizedText
import kotlinx.coroutines.CancellationException

/** 초안에서 실제로 쓸 제목만 보충한다. 보충 실패가 첫 인식 결과를 지우지 않는다. */
class TitleVerifiedTextRecognizer(
    private val delegate:TextRecognizer,
    private val korean:PaddleTextRecognizer,
    private val titles:suspend (RecognizedText)->List<String>,
):TextRecognizer {
    override suspend fun recognize(imageUri:Uri):Result<RecognizedText> {
        val initial=delegate.recognize(imageUri)
        val source=initial.getOrNull() ?: return initial
        return try { Result.success(korean.verifyTitles(imageUri,source,titles(source))) }
        catch(cancelled:CancellationException) { throw cancelled }
        catch(error:Exception) { initial }
        catch(error:LinkageError) { initial }
    }
}
