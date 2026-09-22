package com.moa.schedulehub.core.ocr

import android.graphics.Bitmap
import com.moa.schedulehub.core.model.TextCell
import org.opencv.android.Utils
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** 인쇄된 직선으로 닫힌 칸만 읽는다. 선 없는 포스터의 배치를 표로 추측하지 않는다. */
internal object RuledTableDetector {
    fun cells(bitmap: Bitmap): List<TextCell> {
        // 긴 안내문 전체에 int 라벨 맵을 만들지 않도록 표 검사 해상도만 제한한다.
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
