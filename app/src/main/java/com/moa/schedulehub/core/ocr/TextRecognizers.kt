package com.moa.schedulehub.core.ocr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.TextLine
import com.paddle.ocr.EngineConfig
import com.paddle.ocr.PaddleOCR
import com.paddle.ocr.PaddleOCRConfig
import com.paddle.ocr.engine.ORTSessionManager
import com.paddle.ocr.engine.RecognitionEngine
import com.paddle.ocr.model.ModelConfig
import com.paddle.ocr.util.BitmapUtils
import com.paddle.ocr.util.OpenCVUtils
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface TextRecognizer {

    suspend fun recognize(imageUri: Uri): Result<RecognizedText>
}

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

                            confidence = line.confidence,
                            left = box?.left ?: 0,
                            width = box?.width() ?: 0,
                            blockId = blockId,
                        )
                    }
        }
    }

}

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

internal object TitleCropPolicy {
    fun key(text:String)=text.filter { it in '가'..'힣' || it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
        .lowercase(java.util.Locale.ROOT)

    private fun oneChange(first:String,second:String)=first.length==second.length &&
        first.zip(second).count { (a,b)->a!=b }==1

    fun candidates(lines:List<TextLine>,titles:List<String>):List<TextLine> {
        val names=titles.map(::key)
        return lines.filter { line ->
            val value=key(line.text)
            line.confidence>0f && line.confidence<.95f && value.length in 3..80 &&
                line.width>0 && line.height>0 && line.text.none(Char::isDigit) &&
                names.any { value in it } && line.alternatives.any { other ->
                    other.none(Char::isDigit) && oneChange(value,key(other)) }
        }.sortedBy { it.confidence }.take(8)
    }

    fun choose(line:TextLine,readings:List<Pair<String,Float>>):String? {
        if(readings.size!=2 || readings.any { it.first.any(Char::isDigit) || !it.second.isFinite() || it.second<.85f })return null
        val value=key(readings[0].first)
        if(value!=key(readings[1].first) || !oneChange(key(line.text),value) ||
            readings.map { it.second }.average()<=line.confidence+.01)return null

        return line.alternatives.firstOrNull { it.none(Char::isDigit) && key(it)==value }
    }
}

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
