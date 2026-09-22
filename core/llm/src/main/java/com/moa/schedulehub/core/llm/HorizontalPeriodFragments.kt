package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.abs

/** '8/12'과 '~9/9'처럼 범위 기호가 오른쪽 박스에 있는 같은 행의 기간을 잇는다. */
internal object HorizontalPeriodFragments {
    fun join(lines:List<TextLine>,today:LocalDate):List<TextLine> {
        val endpoints=lines.filter { it.width>0 && it.height>0 && Regex("^\\s*[~〜～]").containsMatchIn(it.text) &&
            KoreanDateParser.mentionedDates(it.text,today).size==1 }
        val pairs=endpoints.mapNotNull { end ->
            val last=KoreanDateParser.mentionedDates(end.text,today).single()
            // 가로 단계표의 줄바꿈된 기간 끝을 옆 단계의 하루와 합치지 않는다.
            if(lines.any { above -> above!==end && above.width>0 && above.height>0 &&
                above.top<end.top && end.top-above.top<=maxOf(above.height,end.height)*3 &&
                end.top+end.height/2.0-above.top-above.height/2.0>minOf(above.height,end.height)*.5 &&
                minOf(above.left+above.width,end.left+end.width)-maxOf(above.left,end.left)>=minOf(above.width,end.width)*.65 &&
                !Regex("^\\s*[~〜～]").containsMatchIn(above.text) &&
                KoreanDateParser.mentionedDates(above.text,today).singleOrNull()?.let { !last.isBefore(it) }==true })return@mapNotNull null
            val choices=lines.filter { start -> start!==end && start.width>0 && start.height>0 &&
                start.left+start.width<=end.left && end.left-start.left-start.width<=maxOf(start.height,end.height)*3 &&
                abs(start.top+start.height/2.0-end.top-end.height/2.0)<=minOf(start.height,end.height)*.5 &&
                ScheduleSemantics.role(start.text)==com.moa.schedulehub.core.model.ScheduleRole.UNKNOWN &&
                !Regex("[~〜～]").containsMatchIn(start.text) &&
                KoreanDateParser.mentionedDates(start.text,today).singleOrNull()?.let { !last.isBefore(it) }==true &&
                lines.none { middle -> middle!==start && middle!==end && middle.text.isNotBlank() &&
                    middle.left+middle.width/2.0 in (start.left+start.width).toDouble()..end.left.toDouble() &&
                    abs(middle.top+middle.height/2.0-end.top-end.height/2.0)<=maxOf(middle.height,end.height)*.6 }
            }
            choices.singleOrNull()?.let { it to end }
        }.filter { pair -> endpoints.count { end -> end.left>pair.first.left &&
            end.left-pair.first.left-pair.first.width<=maxOf(end.height,pair.first.height)*3 &&
            abs(end.top+end.height/2.0-pair.first.top-pair.first.height/2.0)<=minOf(end.height,pair.first.height)*.5 }==1 }
        val replacements=pairs.toMap()
        val consumed=pairs.map { it.second }.toSet()
        return lines.filterNot { it in consumed }.map { start ->
            val end=replacements[start] ?: return@map start
            val top=minOf(start.top,end.top)
            start.copy(text=start.text+" "+end.text,top=top,height=maxOf(start.top+start.height,end.top+end.height)-top,
                width=end.left+end.width-start.left,confidence=minOf(start.confidence,end.confidence),
                requiresReview=start.requiresReview || end.requiresReview)
        }
    }
}
