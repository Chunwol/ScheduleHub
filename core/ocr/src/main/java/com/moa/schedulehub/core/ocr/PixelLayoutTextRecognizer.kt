package com.moa.schedulehub.core.ocr

import android.content.Context
import android.net.Uri
import com.moa.schedulehub.core.model.RecognizedText
import com.paddle.ocr.util.OpenCVUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** 두 OCR을 합친 좌표로 구분자를 한 번 더 확인한다. 글자·날짜 값은 바꾸지 않는다. */
class PixelLayoutTextRecognizer(context:Context,private val delegate:TextRecognizer):TextRecognizer {
    private val context=context.applicationContext
    override suspend fun recognize(imageUri:Uri):Result<RecognizedText> {
        val result=delegate.recognize(imageUri)
        val source=result.getOrNull() ?: return result
        return withContext(Dispatchers.IO) {
            try {
                coroutineContext.ensureActive()
                if(!OpenCVUtils.init(context))return@withContext result
                val bitmap=OcrBitmapDecoder.decode(context,imageUri)
                try {
                    val lines=source.lines.map { InlineDateSeparatorDetector.repair(bitmap,it) }
                    val links=DateSeparatorDetector.links(bitmap,lines,source.tableCells)+WrappedDateSeparatorDetector.links(bitmap,lines)
                    Result.success(source.copy(lines=lines,dateRangeLinks=(source.dateRangeLinks+links).distinct()))
                } finally { bitmap.recycle() }
            } catch(cancelled:CancellationException) { throw cancelled }
            catch(error:Exception) { result }
            catch(error:LinkageError) { result }
        }
    }
}
