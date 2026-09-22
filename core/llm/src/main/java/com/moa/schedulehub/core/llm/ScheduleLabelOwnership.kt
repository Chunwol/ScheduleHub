package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.abs

/** 같은 행의 가까운 날짜가 이미 있는 표제는 다른 열에서 가져가지 않는다. */
internal object ScheduleLabelOwnership {
    /** 큰 제목을 건너뛰거나 날짜 옆의 다른 항목 이름을 넘어 윗행 표제를 빌리지 않는다. */
    fun blockedAbove(heading:TextLine,date:TextLine,lines:List<TextLine>,today:LocalDate):Boolean {
        if(heading.height<=0 || date.height<=0 || heading.width<=0 || date.width<=0 ||
            heading.top+heading.height/2.0>=date.top)return false
        return lines.any { barrier -> barrier!==heading && barrier!==date && barrier.width>0 && barrier.height>0 &&
            barrier.text.count(Char::isLetter)>=2 && KoreanDateParser.mentionedDates(barrier.text,today).isEmpty() &&
            !ActivityExtractor.hasTime(barrier.text) && (
                // 설명문이나 작은 부제는 큰 제목으로 취급하지 않는다.
                (barrier.height>=date.height*1.5 && barrier.height>=heading.height*.8 &&
                    barrier.top>=heading.top+heading.height*.7 && barrier.top+barrier.height<=date.top+date.height*.3 &&
                    minOf(barrier.left+barrier.width,date.left+date.width)-maxOf(barrier.left,date.left)>=minOf(barrier.width,date.width)*.5) ||
                (barrier.text.filterNot(Char::isWhitespace).matches(Regex("[가-힣]{3,8}")) &&
                    abs(barrier.left-heading.left)<=minOf(barrier.height,heading.height) &&
                    barrier.height>=date.height*.7 &&
                    abs(barrier.top+barrier.height/2.0-date.top-date.height/2.0)<=minOf(barrier.height,date.height)*.6 &&
                    barrier.left+barrier.width<=date.left+date.height*.3 &&
                    date.left-barrier.left-barrier.width<=date.height*2)
            ) }
    }
    /** 같은 열 바로 위의 날짜 표제와, 빈 간격 건너 옆 단락을 구분한다. 가까운 행 표제는 보존한다. */
    fun ownsNearbySection(heading:TextLine,date:TextLine,left:TextLine?,right:TextLine?,lines:List<TextLine>):Boolean {
        if(heading.width<=0 || date.width<=0 || date.height<=0 || heading.height<=0)return false
        if(!Regex("일시|일자|날짜|기간|일정").containsMatchIn(heading.text))return false
        val gap=date.top-heading.top-heading.height
        val overlap=minOf(heading.left+heading.width,date.left+date.width)-maxOf(heading.left,date.left)
        if(gap !in 0..(date.height*1.5).toInt() || abs(heading.left-date.left)>date.height ||
            overlap<minOf(heading.width,date.width)*.65)return false
        if(left!=null && date.left-left.left-left.width<=date.height*2)return false
        if(right!=null && right.left-date.left-date.width<=date.height*2)return false
        return lines.none { line -> line!==heading && line!==date && line.text.isNotBlank() &&
            line.top+line.height/2.0>heading.top+heading.height && line.top+line.height/2.0<date.top &&
            minOf(line.left+line.width,date.left+date.width)-maxOf(line.left,date.left)>0 }
    }
    fun belongsToLeftColumn(label:TextLine,target:TextLine,lines:List<TextLine>,today:LocalDate):Boolean {
        if(label.width<=0 || target.width<=0 || label.height<=0 || target.height<=0)return false
        // 가로 카드의 두 줄 표제는 자기 바로 아래 날짜에 속한다. 옆 카드의 날짜와 높이가 겹쳐도 넘기지 않는다.
        if(lines.any { peer -> peer!==target && peer.width>0 && peer.height>0 &&
                peer.left+peer.width<target.left && peer.top>=label.top+label.height*.7 &&
                peer.top-label.top-label.height<=maxOf(label.height,peer.height)*1.5 &&
                minOf(peer.left+peer.width,label.left+label.width)-maxOf(peer.left,label.left)>=minOf(peer.width,label.width)*.7 &&
                KoreanDateParser.mentionedDates(peer.text,today).isNotEmpty() &&
                peer.text.take(KoreanDateParser.parse(peer.text,today).matchedRanges.firstOrNull()?.first ?: peer.text.length).none(Char::isLetter) &&
                lines.none { between -> between!==label && between!==peer && between.top>=label.top+label.height &&
                    between.top<peer.top && between.text.any(Char::isLetter) &&
                    minOf(between.left+between.width,peer.left+peer.width)>maxOf(between.left,peer.left) }
            })return true
        return lines.any { peer -> peer!==target && peer.width>0 && peer.height>0 &&
            peer.left>=label.left+label.width-minOf(label.height,peer.height)*.25 &&
            peer.left+peer.width<=target.left+target.height*.25 &&
            peer.left-label.left-label.width<=maxOf(label.height,peer.height)*4 &&
            abs(peer.top+peer.height/2.0-label.top-label.height/2.0)<=maxOf(label.height,peer.height)*.8 &&
            KoreanDateParser.mentionedDates(peer.text,today).isNotEmpty() }
    }
}
