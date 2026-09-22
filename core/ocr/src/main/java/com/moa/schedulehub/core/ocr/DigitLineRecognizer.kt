package com.moa.schedulehub.core.ocr

import android.content.Context
import android.graphics.Bitmap
import com.moa.schedulehub.core.model.TextLine
import com.paddle.ocr.EngineConfig
import com.paddle.ocr.engine.ORTSessionManager
import com.paddle.ocr.engine.RecognitionEngine
import com.paddle.ocr.model.ModelConfig
import com.paddle.ocr.util.BitmapUtils

/** 이미 검출된 숫자 위주 줄만 읽는다. 전체 사진의 한글을 영문 모델로 바꾸지 않는다. */
internal class DigitLineRecognizer(context: Context) {
    private val sessions=ORTSessionManager(context,EngineConfig(numThreads=2))
    private val engine: RecognitionEngine
    init {
        try {
            sessions.loadRecognition("ocr/digits/inference.onnx")
            engine=RecognitionEngine(sessions,ModelConfig.parse(context,"ocr/digits/inference.yml").characterList)
        } catch(error: Throwable) { sessions.release();throw error }
    }
    fun read(bitmap: Bitmap,lines: List<TextLine>, includeSuspectClocks:Boolean=false): List<TextLine> {
        val source=BitmapUtils.bitmapToBGRMat(bitmap)
        return try {
            lines.map { line ->
                val suspectClock=includeSuspectClocks &&
                    Regex("(?<![A-Za-z])(?:[0-2]?[BOIlS]|[BOIlS][0-9]?)[ \\t]*시(?!간)").containsMatchIn(line.text)
                if(line.text.count(Char::isDigit)<2 || (line.text.count { it in '가'..'힣' }>5 && !suspectClock) || line.text.length>80 ||
                    line.width<=0 || line.height<=0)return@map line
                val left=line.left.coerceIn(0,bitmap.width-1)
                val top=line.top.coerceIn(0,bitmap.height-1)
                val right=(line.left+line.width).coerceIn(left+1,bitmap.width)
                val bottom=(line.top+line.height).coerceIn(top+1,bitmap.height)
                val crop=source.submat(top,bottom,left,right)
                try {
                    val result=engine.recognize(listOf(crop))
                    val reading=result.texts.single()
                    line.copy(numericReading=reading.first,numericConfidence=result.numericConfidences.single())
                } finally { crop.release() }
            }
        } finally { source.release() }
    }
    fun close()=sessions.release()
}
