package com.moa.schedulehub.core.ocr

import android.graphics.Bitmap
import com.moa.schedulehub.core.model.DateRangeLink
import com.moa.schedulehub.core.model.TextCell
import com.moa.schedulehub.core.model.TextLine
import kotlin.math.abs
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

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

            listOf(Imgproc.THRESH_BINARY_INV,Imgproc.THRESH_BINARY).any { mode ->
                Imgproc.threshold(gray,ink,100.0,255.0,mode)
                val count=Imgproc.connectedComponentsWithStats(ink,labels,stats,centers)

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

internal object DateSeparatorGeometry {
    private val periodHeading=Regex("^(?:신청|접수|모집|응모|활동|교육|운영)기간$")

    fun verticalPairs(dates:List<TextLine>,lines:List<TextLine>,cells:List<TextCell>):List<Pair<TextLine,TextLine>> =
        dates.mapNotNull { upper ->
            val lower=dates.filter { it!==upper && it.top>upper.top+upper.height &&
                it.top-upper.top-upper.height<minOf(it.height,upper.height)*2 &&
                overlap(upper,it)>minOf(it.width,upper.width)*.75 }
                .minByOrNull { it.top } ?: return@mapNotNull null
            val inCell=cells.any { it.contains(upper) && it.contains(lower) }
            val headed=lines.any { heading ->
                periodHeading.matches(heading.text.replace(Regex("[\\s:：|·•]"),"")) &&
                    heading.top+heading.height<=upper.top+upper.height*.2 &&
                    upper.top-heading.top-heading.height<=minOf(heading.height,upper.height)*2.5 &&
                    overlap(heading,upper)>minOf(heading.width,upper.width)*.6 }

            val interrupted=lines.any { it!==upper && it!==lower && it.text.any(Char::isLetter) &&
                it.top>=upper.top+upper.height && it.top+it.height<=lower.top &&
                overlap(it,upper)>minOf(it.width,upper.width)*.6 }
            if((inCell || headed) && !interrupted)upper to lower else null
        }

    fun isSmallMark(w:Double,h:Double,x:Double,y:Double,width:Int,height:Int,textHeight:Int):Boolean =
        h>0 && width>0 && height>0 && w/h in 2.0..8.0 && w in width*.08..width*.55 && h<=textHeight*.35 &&
            (abs(x-width/2.0)<=width*.25 || x in width*.08..width*.25) &&
            x-w/2>=2 && x+w/2<=width-2 && abs(y-height/2.0)<=height*.30

    private fun overlap(a:TextLine,b:TextLine)=minOf(a.left+a.width,b.left+b.width)-maxOf(a.left,b.left)
}

internal object InlineDateSeparatorDetector {
    private const val DAY = "(?:20\\d{2}[./]\\s*)?\\d{1,2}[./]\\d{1,2}\\.?\\s*(?:[（(][월화수목금토일]?[）)])?"
    private val pair = Regex("^\\s*($DAY)\\s*($DAY)\\s*$")
    fun repair(bitmap: Bitmap, line: TextLine): TextLine {
        val match = pair.matchEntire(line.text) ?: return line
        if (line.width < line.height * 3 || line.height < 20 || line.left < 0 || line.top < 0 ||
            line.left + line.width > bitmap.width || line.top + line.height > bitmap.height) return line
        val crop = Bitmap.createBitmap(bitmap, line.left, line.top, line.width, line.height)
        val input = Mat(); val gray = Mat(); val ink = Mat(); val labels = Mat(); val stats = Mat(); val centers = Mat()
        val found = try {
            Utils.bitmapToMat(crop, input)
            Imgproc.cvtColor(input, gray, Imgproc.COLOR_RGBA2GRAY)
            listOf(Imgproc.THRESH_BINARY, Imgproc.THRESH_BINARY_INV).any { mode ->
                Imgproc.threshold(gray, ink, 110.0, 255.0, mode)
                val count = Imgproc.connectedComponentsWithStats(ink, labels, stats, centers)
                val marks = (1 until count).count { index ->
                    val w = stats.get(index, Imgproc.CC_STAT_WIDTH)[0]
                    val h = stats.get(index, Imgproc.CC_STAT_HEIGHT)[0]
                    val x = stats.get(index, Imgproc.CC_STAT_LEFT)[0]
                    val y = centers.get(index, 1)[0]
                    w in line.height * .4..line.height * 2.2 && h <= line.height * .15 && w >= h * 5 &&
                        x >= line.width * .3 && x + w <= line.width * .7 && y in line.height * .35..line.height * .95
                }
                marks == 1
            }
        } finally {
            crop.recycle()
            listOf(input, gray, ink, labels, stats, centers).forEach(Mat::release)
        }
        if (!found) return line
        val boundary = match.groups[1]!!.range.last + 1
        return line.copy(text = line.text.substring(0, boundary) + " ~ " + line.text.substring(boundary).trimStart(),
            alternatives = (line.alternatives + line.text).distinct())
    }
}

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
