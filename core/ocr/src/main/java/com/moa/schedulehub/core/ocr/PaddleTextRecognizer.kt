package com.moa.schedulehub.core.ocr

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.TextLine
import com.paddle.ocr.PaddleOCR
import com.paddle.ocr.PaddleOCRConfig
import com.paddle.ocr.EngineConfig
import com.paddle.ocr.util.OpenCVUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.floor

/** 한국어 PP-OCRv5 비교용 경로. 모델·문자 사전은 APK 안에서만 읽는다. */
class PaddleTextRecognizer(context: Context, private val enhanceSmallText: Boolean = false, private val numericCheck: Boolean = false,
    private val readRuledTables: Boolean = false, private val verifyMixedClocks:Boolean=false) : TextRecognizer {
    private val context=context.applicationContext
    private val mutex=Mutex()
    private var engine: PaddleOCR?=null
    private var digits: DigitLineRecognizer?=null

    override suspend fun recognize(imageUri: Uri): Result<RecognizedText> = withContext(Dispatchers.IO) {
        try {
            mutex.withLock {
                coroutineContext.ensureActive()
                val ocr=engine ?: run {
                    check(OpenCVUtils.init(context)) { "한국어 OCR 실행기를 열지 못했습니다" }
                    PaddleOCR.create(context,
                        PaddleOCRConfig(detLimitSideLen=1280,detLimitType="max",recBatchSize=1),
                        EngineConfig(numThreads=4),"ocr/det/inference.onnx","ocr/rec/inference.onnx","ocr/rec/inference.yml")
                        .also { engine=it }
                }
                val bitmap=OcrBitmapDecoder.decode(context,imageUri)
                try {
                    val strips=OcrImageRegions.strips(bitmap.width,bitmap.height)
                    var lines=if(strips.isEmpty())read(ocr,bitmap)else emptyList()
                    for(region in strips) {
                        coroutineContext.ensureActive()
                        val crop=Bitmap.createBitmap(bitmap,region.left,region.top,region.width,region.height)
                        try {
                            lines=OcrLineMerger.merge(lines,read(ocr,crop).map { it.copy(top=it.top+region.top,left=it.left+region.left) })
                        } finally { crop.recycle() }
                    }
                    if(enhanceSmallText) {
                        for(region in SmallTextRegions.plan(bitmap.width,bitmap.height,lines)) {
                            coroutineContext.ensureActive()
                            val crop=Bitmap.createBitmap(bitmap,region.left,region.top,region.width,region.height)
                            val scale=(1200f/maxOf(crop.width,crop.height)).coerceIn(1f,3f)
                            val zoom=if(scale>1f)Bitmap.createScaledBitmap(crop,(crop.width*scale).toInt(),(crop.height*scale).toInt(),true)else crop
                            try {
                                val extra=read(ocr,zoom).map { it.copy(left=(it.left/scale).toInt()+region.left,
                                    top=(it.top/scale).toInt()+region.top,width=(it.width/scale).toInt(),height=(it.height/scale).toInt()) }
                                lines=OcrLineMerger.merge(lines,extra)
                            } finally { if(zoom!==crop)zoom.recycle();crop.recycle() }
                        }
                    }
                    coroutineContext.ensureActive()
                    if(numericCheck) {
                        val reader=digits ?: DigitLineRecognizer(context).also { digits=it }
                        lines=reader.read(bitmap,lines,verifyMixedClocks)
                    }
                    // 표 보조 경로가 실패해도 이미 읽은 원문은 잃지 않는다.
                    val cells=if(readRuledTables)try { RuledTableDetector.cells(bitmap) }
                        catch(error: Exception) { emptyList() } else emptyList()
                    val links=if(readRuledTables)try { DateSeparatorDetector.links(bitmap,lines,cells) }
                        catch(error:Exception) { emptyList() }else emptyList()
                    Result.success(RecognizedText(lines,tableCells=cells,dateRangeLinks=links))
                } finally { bitmap.recycle() }
            }
        } catch(cancelled: CancellationException) { throw cancelled }
        catch(error: Exception) { Result.failure(error) }
        catch(error: LinkageError) { Result.failure(IllegalStateException("한국어 OCR 라이브러리를 열지 못했습니다",error)) }
    }

    private suspend fun read(ocr: PaddleOCR,bitmap: Bitmap): List<TextLine> {
        val scale=OcrImageRegions.scale(bitmap.width,bitmap.height)
        val input=if(scale>1f)Bitmap.createScaledBitmap(bitmap,(bitmap.width*scale).toInt(),(bitmap.height*scale).toInt(),true)else bitmap
        return try { ocr.recognize(input).results.mapNotNull { line ->
                        if(line.text.isBlank())return@mapNotNull null
                        val left=floor(line.box.points.minOf { it.x }/scale).toInt()
                        val top=floor(line.box.points.minOf { it.y }/scale).toInt()
                        val right=ceil(line.box.points.maxOf { it.x }/scale).toInt()
                        val bottom=ceil(line.box.points.maxOf { it.y }/scale).toInt()
                        TextLine(line.text.trim(),bottom-top,top,line.confidence,left,right-left)
        } } finally { if(input!==bitmap)input.recycle() }
    }

    /** 추가 모델을 열지 않고, 두 OCR이 다르게 읽은 제목의 한 줄만 보충한다. */
    suspend fun verifyTitles(imageUri:Uri,source:RecognizedText,titles:List<String>):RecognizedText = withContext(Dispatchers.IO) {
        val targets=TitleCropPolicy.candidates(source.lines,titles)
        if(targets.isEmpty())return@withContext source
        mutex.withLock {
            val ocr=engine ?: return@withLock source
            coroutineContext.ensureActive()
            val bitmap=OcrBitmapDecoder.decode(context,imageUri)
            try {
                val replacements=mutableMapOf<TextLine,String>()
                for(line in targets) {
                    coroutineContext.ensureActive()
                    // 사진 경계에 잘린 줄은 확대를 근거로 복구했다고 판단하지 않는다.
                    if(line.left<0 || line.top<0 || line.left+line.width>bitmap.width || line.top+line.height>bitmap.height)continue
                    val readings=listOf(.08,.16).map { margin ->
                        val pad=ceil(line.height*margin).toInt()
                        val left=(line.left-pad).coerceAtLeast(0)
                        val top=(line.top-pad).coerceAtLeast(0)
                        val right=(line.left+line.width+pad).coerceAtMost(bitmap.width)
                        val bottom=(line.top+line.height+pad).coerceAtMost(bitmap.height)
                        val crop=Bitmap.createBitmap(bitmap,left,top,right-left,bottom-top)
                        try { ocr.recognizeLine(crop) } finally { if(crop!==bitmap)crop.recycle() }
                    }
                    TitleCropPolicy.choose(line,readings)?.let { replacements[line]=it }
                }
                if(replacements.isEmpty())source else source.copy(
                    sourceTexts=source.sourceTexts.ifEmpty { listOf(source.text) },
                    lines=source.lines.map { line -> replacements[line]?.let { text ->
                        line.copy(text=text,alternatives=(listOf(line.text)+line.alternatives).distinct())
                    } ?: line })
            } finally { bitmap.recycle() }
        }
    }

    suspend fun close() = mutex.withLock { engine?.release(); engine=null;digits?.close();digits=null }
}
