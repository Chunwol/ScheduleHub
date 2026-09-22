package com.moa.schedulehub.core.ocr

import android.graphics.Bitmap
import com.moa.schedulehub.core.model.DateRangeLink
import com.moa.schedulehub.core.model.TextLine
import com.moa.schedulehub.core.model.TextCell
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.abs

/** OCR이 글자가 아니라 선으로 버린 날짜 구분자. 픽셀 근거가 있는 두 날짜만 연결한다. */
internal object DateSeparatorDetector {
    private val date=Regex("^[\\s'‘’]*(?:20\\d{2}[./년]\\s*)?\\d{1,2}[./월]\\s*\\d{1,2}[.()（）월화수목금토일요일\\s]*(?:\\.[A-Za-z])?$")
    fun links(bitmap:Bitmap,lines:List<TextLine>,cells:List<TextCell>):List<DateRangeLink> {
        val dates=lines.filter { it.width>0 && it.height>=12 && date.matches(it.text) }
        val horizontal=dates.mapNotNull { left ->
            val right=dates.filter { it!==left && it.left>left.left+left.width+left.height &&
                abs(it.top+it.height/2-left.top-left.height/2)<maxOf(it.height,left.height)*.6 }
                .minByOrNull { it.left } ?: return@mapNotNull null
            val gap=right.left-left.left-left.width
            val h=minOf(left.height,right.height)
            if(gap<h*2 || gap>bitmap.width*.6)return@mapNotNull null
            val x0=left.left+left.width+gap/10
            val x1=right.left-gap/10
            val step=maxOf(1,(x1-x0)/100)
            val k=maxOf(2,h/8)
            val y0=maxOf(left.top+left.height/2,right.top+right.height/2,k)
            val y1=minOf(left.top+left.height+k,right.top+right.height+k,bitmap.height-k-1)
            if(x0<0 || x1>=bitmap.width || y0>y1)return@mapNotNull null
            // 픽셀마다 JNI를 호출하지 않고 한 행씩 읽는다. 검사 위치와 대비 기준은 같다.
            val width=x1-x0+1
            val abovePixels=IntArray(width);val middlePixels=IntArray(width);val belowPixels=IntArray(width)
            val ruled=(y0..y1).any { y ->
                bitmap.getPixels(abovePixels,0,width,x0,y-k,width,1)
                bitmap.getPixels(middlePixels,0,width,x0,y,width,1)
                bitmap.getPixels(belowPixels,0,width,x0,y+k,width,1)
                var matched=0;var count=0
                for(x in 0 until width step step) {
                    val middle=gray(middlePixels[x]);val above=gray(abovePixels[x]);val below=gray(belowPixels[x])
                    if((middle-above>=50 && middle-below>=50) || (above-middle>=50 && below-middle>=50))matched++
                    count++
                }
                matched>=count*.85
            }
            if(ruled)DateRangeLink(left.left,left.top,right.left,right.top)else null
        }
        val vertical=DateSeparatorGeometry.verticalPairs(dates,lines,cells).mapNotNull { (upper,lower) ->
            val left=maxOf(upper.left,lower.left);val right=minOf(upper.left+upper.width,lower.left+lower.width)
            val top=upper.top+upper.height+2;val bottom=lower.top-2
            if(left<0 || right>bitmap.width || top<0 || bottom>bitmap.height || bottom-top<3)return@mapNotNull null
            if(hasSmallSeparator(bitmap,left,top,right-left,bottom-top,minOf(upper.height,lower.height)))
                DateRangeLink(upper.left,upper.top,lower.left,lower.top)else null
        }
        return horizontal+vertical
    }
    private fun hasSmallSeparator(bitmap:Bitmap,left:Int,top:Int,width:Int,height:Int,textHeight:Int):Boolean {
        val crop=Bitmap.createBitmap(bitmap,left,top,width,height)
        val input=Mat();val gray=Mat();val ink=Mat();val labels=Mat();val stats=Mat();val centers=Mat()
        return try {
            Utils.bitmapToMat(crop,input);Imgproc.cvtColor(input,gray,Imgproc.COLOR_RGBA2GRAY)
            // 밝은 바탕의 검은 구분자와 어두운 바탕의 흰 구분자를 모두 확인한다.
            listOf(Imgproc.THRESH_BINARY_INV,Imgproc.THRESH_BINARY).any { mode ->
                Imgproc.threshold(gray,ink,100.0,255.0,mode)
                val count=Imgproc.connectedComponentsWithStats(ink,labels,stats,centers)
                // '-'나 '~' 한 글자만 있어야 한다. 점/표 경계/다른 글자는 연결 근거가 아니다.
                count==2 && (1 until count).all { i ->
                    val w=stats.get(i,Imgproc.CC_STAT_WIDTH)[0];val h=stats.get(i,Imgproc.CC_STAT_HEIGHT)[0]
                    val x=centers.get(i,0)[0];val y=centers.get(i,1)[0]
                    DateSeparatorGeometry.isSmallMark(w,h,x,y,width,height,textHeight)
                }
            }
        } finally { crop.recycle();listOf(input,gray,ink,labels,stats,centers).forEach(Mat::release) }
    }
    private fun gray(color:Int)=((color shr 16 and 255)*77+(color shr 8 and 255)*150+(color and 255)*29)/256
}
