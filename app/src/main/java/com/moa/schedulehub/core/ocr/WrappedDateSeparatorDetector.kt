package com.moa.schedulehub.core.ocr

import android.graphics.Bitmap
import com.moa.schedulehub.core.model.DateRangeLink
import com.moa.schedulehub.core.model.TextLine
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.abs

/** '7.27 MON - / 9.30 WED'처럼 줄 끝 구분자를 글자 OCR이 버린 배너. */
internal object WrappedDateSeparatorDetector {
    private val date=Regex("^\\d{1,2}[./]\\d{1,2}\\.?$")
    private val weekday=Regex("^(?:MON|TUE|WED|THU|FRI|SAT|SUN)$",RegexOption.IGNORE_CASE)
    fun links(bitmap:Bitmap,lines:List<TextLine>):List<DateRangeLink> {
        val dates=lines.filter { it.width>0 && it.height>=20 && date.matches(it.text.trim()) }
        fun dayLabel(line:TextLine)=lines.singleOrNull { weekday.matches(it.text.trim()) &&
            it.left>=line.left+line.width*.6 && it.left-line.left-line.width<=line.height &&
            abs(it.top+it.height/2-line.top-line.height/2)<=line.height*.5 }
        return dates.mapNotNull { upper ->
            val lower=dates.singleOrNull { it!==upper && it.top-upper.top in (upper.height*.7).toInt()..(upper.height*2.5).toInt() &&
                abs(it.left-upper.left)<=minOf(it.height,upper.height)*.4 } ?: return@mapNotNull null
            val label=dayLabel(upper) ?: return@mapNotNull null
            if(dayLabel(lower)==null)return@mapNotNull null
            // 다른 항목의 표제나 시각이 사이에 있으면 기간으로 묶지 않는다.
            if(lines.any { it!==upper && it!==lower && it!==label && !weekday.matches(it.text.trim()) &&
                    it.top>upper.top+upper.height*.5 && it.top<lower.top &&
                    it.left<upper.left+upper.width && it.left+it.width>upper.left })return@mapNotNull null
            val left=maxOf(label.left+label.width,upper.left+upper.width)+2
            val top=upper.top
            val width=minOf((upper.height*1.2).toInt(),bitmap.width-left)
            if(left<0 || top<0 || width<8 || top+upper.height>bitmap.height)return@mapNotNull null
            if(hasDash(bitmap,left,top,width,upper.height))
                DateRangeLink(upper.left,upper.top,lower.left,lower.top) else null
        }
    }

    private fun hasDash(bitmap:Bitmap,left:Int,top:Int,width:Int,height:Int):Boolean {
        val crop=Bitmap.createBitmap(bitmap,left,top,width,height)
        val input=Mat();val gray=Mat();val ink=Mat();val labels=Mat();val stats=Mat();val centers=Mat()
        return try {
            Utils.bitmapToMat(crop,input);Imgproc.cvtColor(input,gray,Imgproc.COLOR_RGBA2GRAY)
            listOf(Imgproc.THRESH_BINARY,Imgproc.THRESH_BINARY_INV).any { mode ->
                Imgproc.threshold(gray,ink,110.0,255.0,mode)
                val count=Imgproc.connectedComponentsWithStats(ink,labels,stats,centers)
                // 빈 여백에 온전히 들어간 짧은 가로선 하나. 점·테두리·문자는 제외한다.
                count==2 && (1 until count).all { i ->
                    val w=stats.get(i,Imgproc.CC_STAT_WIDTH)[0];val h=stats.get(i,Imgproc.CC_STAT_HEIGHT)[0]
                    val x=stats.get(i,Imgproc.CC_STAT_LEFT)[0];val y=centers.get(i,1)[0]
                    w in height*.18..height*.8 && h in 1.0..height*.2 && w/h>=2.0 &&
                        x>=1 && x+w<width-1 && y in height*.3..height*.8
                }
            }
        } finally { crop.recycle();listOf(input,gray,ink,labels,stats,centers).forEach(Mat::release) }
    }
}
