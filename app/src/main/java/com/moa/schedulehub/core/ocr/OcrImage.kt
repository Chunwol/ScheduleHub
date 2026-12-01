package com.moa.schedulehub.core.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.moa.schedulehub.core.model.TextCell
import com.moa.schedulehub.core.model.TextLine
import kotlin.math.max
import kotlin.math.min
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

internal object OcrBitmapDecoder {
    fun decode(context: Context, uri: Uri): Bitmap {
        fun open()=context.contentResolver.openInputStream(uri) ?: error("사진을 열지 못했습니다")
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        open().use { BitmapFactory.decodeStream(it,null,bounds) }
        require(bounds.outWidth>0 && bounds.outHeight>0) { "지원하지 않는 사진입니다" }
        var sample=1
        while(bounds.outWidth.toLong()*bounds.outHeight/(sample.toLong()*sample)>8_000_000)sample*=2
        val decoded=open().use { BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize=sample }) } ?: error("사진을 읽지 못했습니다")
        val orientation=runCatching { open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION,1) } }.getOrDefault(1)
        val matrix=Matrix()
        when(orientation) {
            2->matrix.postScale(-1f,1f)
            3->matrix.postRotate(180f)
            4->matrix.postScale(1f,-1f)
            5->{matrix.postRotate(90f);matrix.postScale(-1f,1f)}
            6->matrix.postRotate(90f)
            7->{matrix.postRotate(270f);matrix.postScale(-1f,1f)}
            8->matrix.postRotate(270f)
        }
        if(matrix.isIdentity)return decoded
        return try {
            Bitmap.createBitmap(decoded,0,0,decoded.width,decoded.height,matrix,true).also { if(it!==decoded)decoded.recycle() }
        } catch(error: Throwable) { decoded.recycle(); throw error }
    }
}

internal object OcrImageRegions {
    data class Region(val left: Int,val top: Int,val width: Int,val height: Int)
    fun strips(width: Int,height: Int): List<Region> {
        if(width<=0 || height<=0 || height<=width*3L)return emptyList()
        val span=minOf(height,maxOf(width*2,600))
        val stride=maxOf(1,(span*.85).toInt())
        val result=mutableListOf<Region>()
        var top=0
        while(top<height) {
            result+=Region(0,top,width,minOf(span,height-top))
            if(top+span>=height)break
            top+=stride
        }
        return result
    }
    fun scale(width: Int,height: Int): Float = if(maxOf(width,height)>=600)1f else
        (1000f/maxOf(width,height).coerceAtLeast(1)).coerceIn(1f,4f)
}

internal object OcrLineMerger {
    fun merge(base: List<TextLine>, extra: List<TextLine>): List<TextLine> {
        val result=base.toMutableList()
        extra.forEach { line ->
            val overlaps=result.indices.filter { overlap(result[it],line) >= .55 }
            if(overlaps.isEmpty()) result += line
            else if(overlaps.size==1) {
                val index=overlaps.single()
                if(score(line)>score(result[index])+.035) result[index]=line.copy(blockId=result[index].blockId)
            }
        }
        return result.sortedWith(compareBy<TextLine> { it.top }.thenBy { it.left })
    }
    private fun overlap(a: TextLine,b: TextLine): Double {
        val w=(min(a.left+a.width,b.left+b.width)-max(a.left,b.left)).coerceAtLeast(0)
        val h=(min(a.top+a.height,b.top+b.height)-max(a.top,b.top)).coerceAtLeast(0)
        return w.toDouble()*h/max(1,max(a.width*a.height,b.width*b.height))
    }
    private fun score(line: TextLine): Double {
        val useful=line.text.count { it.isLetterOrDigit() }.toDouble()/line.text.length.coerceAtLeast(1)
        return line.confidence*.8+useful*.2
    }
}

internal object SmallTextRegions {
    data class Region(val left: Int,val top: Int,val width: Int,val height: Int)
    fun plan(width: Int,height: Int,lines: List<TextLine>): List<Region> {
        if(width<300 || height<400)return emptyList()
        val candidates=lines.filter { it.height in 1..18 && it.text.any(Char::isDigit) }
        if(candidates.size<2)return emptyList()
        val w=(width*.58).toInt()
        val h=(height*.40).toInt()
        return listOf(0,height*3/10,height-h).flatMap { top ->
            listOf(0,width-w).map { left -> Region(left,top,w,h) }
        }.map { region ->
            val hits=candidates.count { it.left+it.width/2 in region.left until region.left+w &&
                it.top+it.height/2 in region.top until region.top+h }
            region to hits
        }.filter { it.second>=2 }.sortedByDescending { it.second }.take(3).map { it.first }
    }
}

internal object RuledTableDetector {
    fun cells(bitmap: Bitmap): List<TextCell> {

        val scale=kotlin.math.sqrt(2_000_000.0/(bitmap.width.toDouble()*bitmap.height)).coerceAtMost(1.0)
        if(scale>=1.0)return detect(bitmap)
        val input=Bitmap.createScaledBitmap(bitmap,(bitmap.width*scale).toInt().coerceAtLeast(1),(bitmap.height*scale).toInt().coerceAtLeast(1),true)
        return try { detect(input).map { TextCell((it.left/scale).toInt(),(it.top/scale).toInt(),
            (it.width/scale).toInt(),(it.height/scale).toInt()) } } finally { input.recycle() }
    }
    private fun detect(bitmap:Bitmap):List<TextCell> {
        val image=Mat();val gray=Mat();val ink=Mat();val horizontal=Mat();val vertical=Mat()
        val grid=Mat();val spaces=Mat();val labels=Mat();val stats=Mat();val centers=Mat()
        val hKernel=Imgproc.getStructuringElement(Imgproc.MORPH_RECT,Size(maxOf(35,bitmap.width/25).toDouble(),1.0))
        val vKernel=Imgproc.getStructuringElement(Imgproc.MORPH_RECT,Size(1.0,maxOf(35,bitmap.height/25).toDouble()))
        val joint=Mat.ones(3,3,CvType.CV_8UC1)
        return try {
            Utils.bitmapToMat(bitmap,image)
            Imgproc.cvtColor(image,gray,Imgproc.COLOR_RGBA2GRAY)
            Imgproc.threshold(gray,ink,190.0,255.0,Imgproc.THRESH_BINARY_INV)
            Imgproc.morphologyEx(ink,horizontal,Imgproc.MORPH_OPEN,hKernel)
            Imgproc.morphologyEx(ink,vertical,Imgproc.MORPH_OPEN,vKernel)
            org.opencv.core.Core.bitwise_or(horizontal,vertical,grid)
            Imgproc.dilate(grid,grid,joint)
            org.opencv.core.Core.bitwise_not(grid,spaces)
            val count=Imgproc.connectedComponentsWithStats(spaces,labels,stats,centers)
            (1 until count).mapNotNull { index ->
                val left=stats.get(index,Imgproc.CC_STAT_LEFT)[0].toInt()
                val top=stats.get(index,Imgproc.CC_STAT_TOP)[0].toInt()
                val width=stats.get(index,Imgproc.CC_STAT_WIDTH)[0].toInt()
                val height=stats.get(index,Imgproc.CC_STAT_HEIGHT)[0].toInt()
                val area=stats.get(index,Imgproc.CC_STAT_AREA)[0]
                if(left<=1 || top<=1 || left+width>=bitmap.width-1 || top+height>=bitmap.height-1 ||
                    width<35 || height<25 || area<width.toLong()*height*.8) null
                else TextCell(left,top,width,height)
            }.takeIf { it.size in 6..400 }.orEmpty()
        } finally {
            listOf(image,gray,ink,horizontal,vertical,grid,spaces,labels,stats,centers,hKernel,vKernel,joint).forEach(Mat::release)
        }
    }
}
