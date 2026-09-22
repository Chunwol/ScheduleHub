package com.moa.schedulehub.core.document

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Xml
import com.moa.schedulehub.core.model.RecognizedText
import kotlinx.coroutines.*
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID
import java.util.zip.ZipFile

data class ImportedDocument(val uri:String,val name:String,val mime:String)
data class DocumentText(val text:String,val notice:String)

/** 원본은 앱 내부에 복사하고, 해석하는 부분만 형식별로 분리한다. 서버로 전송하지 않는다. */
class DocumentImporter(private val context:Context) {
    suspend fun copy(uri:Uri):ImportedDocument=withContext(Dispatchers.IO) {
        val name=context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
            if(it.moveToFirst()) it.getString(0) else null
        } ?: "첨부 파일"
        val supplied=context.contentResolver.getType(uri)
        val ext=name.substringAfterLast('.',"").lowercase()
        val type=when {
            ext in TYPES -> ext
            supplied=="application/pdf" -> "pdf"
            supplied=="application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
            supplied=="application/hwp+zip" -> "hwpx"
            supplied=="text/plain" -> "txt"
            else -> error("PDF, DOCX, HWPX, TXT 파일을 선택해 주세요. HWP·DOC는 PDF로 변환해 주세요.")
        }
        val dir=File(context.filesDir,"documents").apply{check(mkdirs() || isDirectory)}
        val file=File(dir,"${UUID.randomUUID()}.$type")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use{out ->
                    val buffer=ByteArray(32768);var total=0L
                    while(true) {
                        currentCoroutineContext().ensureActive()
                        val n=input.read(buffer);if(n<0)break
                        total+=n;require(total<=MAX_FILE){"첨부 파일은 25MB까지 지원해요."}
                        out.write(buffer,0,n)
                    }
                    require(total>0){"빈 파일은 읽을 수 없어요."}
                }
            } ?: error("파일을 열 수 없어요.")
            ImportedDocument(Uri.fromFile(file).toString(),name,TYPES.getValue(type))
        } catch(e:Exception){file.delete();throw e}
    }

    suspend fun read(document:ImportedDocument,ocr:suspend(Uri)->Result<RecognizedText>,progress:(String)->Unit):DocumentText =
        withContext(Dispatchers.IO) {
            val file=ownedFile(document.uri)
            when(file.extension) {
                "pdf" -> pdf(file,ocr,progress)
                "docx","hwpx" -> xmlDocument(file)
                else -> {
                    require(file.length()<=MAX_TEXT_BYTES){"텍스트 파일은 2MB까지 읽을 수 있어요. 원본은 보관할 수 있어요."}
                    val bytes=file.readBytes()
                    val text=decode(bytes).removePrefix("\uFEFF")
                    require(text.length<=MAX_CHARS){"본문이 너무 길어요. 10만 자 이하로 나눠 주세요."}
                    DocumentText(text,"텍스트 원문을 읽었어요.")
                }
            }
        }

    private suspend fun pdf(file:File,ocr:suspend(Uri)->Result<RecognizedText>,progress:(String)->Unit):DocumentText {
        val text=StringBuilder();val failed=mutableListOf<Int>();var pages=0
        ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                pages=renderer.pageCount
                require(pages<=MAX_PAGES){"PDF는 20쪽까지 인식해요. 파일을 나누거나 원본만 보관해 주세요."}
                for(index in 0 until pages) {
                    currentCoroutineContext().ensureActive()
                    progress("PDF ${index+1}/${pages}쪽 읽는 중…")
                    val image=File.createTempFile("document-page-",".png",context.cacheDir)
                    try {
                        renderer.openPage(index).use { page ->
                            require(page.width>0 && page.height>0){"PDF 페이지 크기를 읽지 못했어요."}
                            val scale=2000f/maxOf(page.width,page.height)
                            val bitmap=Bitmap.createBitmap(maxOf(1,(page.width*scale).toInt()),maxOf(1,(page.height*scale).toInt()),Bitmap.Config.ARGB_8888)
                            try {
                                bitmap.eraseColor(Color.WHITE)
                                page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                image.outputStream().use{bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
                            } finally {bitmap.recycle()}
                        }
                        val result=ocr(Uri.fromFile(image))
                        currentCoroutineContext().ensureActive()
                        val value=result.getOrNull()?.text.orEmpty()
                        if(value.isBlank())failed+=index+1
                        text.append("[${index+1}쪽]\n").append(value).append("\n\n")
                        require(text.length<=MAX_CHARS){"인식한 본문이 10만 자를 넘어요. 파일을 나눠 주세요."}
                    } finally {image.delete()}
                }
            }
        }
        return DocumentText(text.toString(),if(failed.isEmpty())"PDF ${pages}쪽을 읽었어요. 원문과 날짜를 확인해 주세요." else "읽지 못한 페이지: ${failed.joinToString()}쪽. 원본을 확인하거나 일정을 직접 추가해 주세요.")
    }

    private suspend fun xmlDocument(file:File):DocumentText {
        val text=StringBuilder();var bytes=0L
        ZipFile(file).use { zip ->
            val entries=zip.entries().asSequence().toList()
            require(entries.size<=3000){"문서 내부 파일이 너무 많아요. PDF로 변환해 주세요."}
            val selected=entries.filter {
                if(file.extension=="docx")it.name=="word/document.xml"
                else Regex("Contents/section[0-9]+\\.xml").matches(it.name)
            }.sortedBy{Regex("[0-9]+").find(it.name)?.value?.toIntOrNull() ?: 0}
            require(selected.isNotEmpty()){"문서 본문을 찾지 못했어요. PDF로 변환해 주세요."}
            selected.forEach { entry ->
                currentCoroutineContext().ensureActive()
                val data=zip.getInputStream(entry).use { input ->
                    val out=java.io.ByteArrayOutputStream();val buffer=ByteArray(8192)
                    while(true) {
                        currentCoroutineContext().ensureActive()
                        val n=input.read(buffer);if(n<0)break
                        bytes+=n;require(bytes<=8L*1024*1024){"압축된 본문이 너무 커요. PDF로 변환해 주세요."}
                        out.write(buffer,0,n)
                    };out.toByteArray()
                }
                val parser=Xml.newPullParser()
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true)
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
                parser.setInput(data.inputStream(),null)
                var inText=false
                while(parser.eventType!=XmlPullParser.END_DOCUMENT) {
                    currentCoroutineContext().ensureActive()
                    when(parser.eventType) {
                        XmlPullParser.DOCDECL -> error("외부 선언이 포함된 문서는 지원하지 않아요.")
                        XmlPullParser.START_TAG -> when(parser.name) {
                            "t" -> inText=true
                            "tab" -> text.append('\t')
                            "br","lineBreak" -> text.append('\n')
                        }
                        XmlPullParser.TEXT,XmlPullParser.CDSECT,XmlPullParser.ENTITY_REF -> if(inText)parser.text?.let{text.append(it)}
                        XmlPullParser.END_TAG -> when(parser.name) {
                            "t" -> inText=false
                            "p","tr" -> text.append('\n')
                            "tc" -> text.append('\t')
                        }
                    }
                    require(text.length<=MAX_CHARS){"본문은 10만 자까지 읽을 수 있어요."}
                    parser.nextToken()
                }
                text.append('\n')
            }
        }
        return DocumentText(text.toString(),"문서 본문·표의 글자를 읽었어요. 삽입된 사진 속 글자와 도형은 PDF로 변환하면 인식할 수 있어요.")
    }
    private fun ownedFile(uri:String):File {
        val file=File(requireNotNull(Uri.parse(uri).path)).canonicalFile
        require(file.parentFile==File(context.filesDir,"documents").canonicalFile && file.isFile){"원본 파일을 찾을 수 없어요."}
        return file
    }
    private fun decode(bytes:ByteArray):String {
        if(bytes.size>=2 && ((bytes[0]==0xFF.toByte()&&bytes[1]==0xFE.toByte())||(bytes[0]==0xFE.toByte()&&bytes[1]==0xFF.toByte())))return String(bytes,Charsets.UTF_16)
        return runCatching{Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()}
            .getOrElse{String(bytes,charset("MS949"))}
    }
    companion object {
        const val MAX_PAGES=20
        const val MAX_CHARS=100_000
        const val MAX_FILE=25L*1024*1024
        const val MAX_TEXT_BYTES=2L*1024*1024
        val TYPES=mapOf("pdf" to "application/pdf","docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "hwpx" to "application/hwp+zip","txt" to "text/plain","md" to "text/plain")
    }
}
