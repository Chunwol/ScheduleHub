package com.moa.schedulehub.core.ocr

import com.moa.schedulehub.core.model.TextCell
import com.moa.schedulehub.core.model.TextLine
import kotlin.math.abs

/** 구분자 픽셀을 검사할 위치만 고른다. 이 배치만으로 두 날짜를 연결하지는 않는다. */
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
            // '심사', '발표' 등 새 항목이 사이에 있으면 작은 선이 있어도 한 기간이 아니다.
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
