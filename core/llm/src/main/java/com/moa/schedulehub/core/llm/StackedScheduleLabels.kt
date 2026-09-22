package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ScheduleRole
import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.abs

/** 같은 행에 반복된 날짜 카드의 두 줄 표제를 잇는다. 본문 줄까지 계속 이어 붙이지 않는다. */
internal object StackedScheduleLabels {
    fun annotate(lines:List<TextLine>,today:LocalDate):List<TextLine> {
        val dates=lines.filter { it.width>0 && KoreanDateParser.mentionedDates(it.text,today).isNotEmpty() }
        return lines.map { date ->
            if(date !in dates || ScheduleSemantics.role(date.text)!=ScheduleRole.UNKNOWN)return@map date
            if(dates.none { peer -> peer!==date && abs(peer.top-date.top)<=minOf(peer.height,date.height)*.65 &&
                    abs(peer.left+peer.width/2-date.left-date.width/2)>maxOf(peer.width,date.width)*.7 })return@map date
            val below=lines.filter { line ->
                line.top>=date.top+date.height*.7 && line.top-date.top<=date.height*3.2 &&
                    abs(line.left+line.width/2-date.left-date.width/2)<=date.height*.8 &&
                    line.width<=date.width+date.height*2 && line.text.length in 2..35 &&
                    KoreanDateParser.mentionedDates(line.text,today).isEmpty() &&
                    dates.none { next -> next!==date && next.top>line.top &&
                        next.top-line.top<line.top-date.top &&
                        abs(next.left+next.width/2-date.left-date.width/2)<=date.height } &&
                    dates.none { next -> next!==date && next.top>date.top && next.top<line.top &&
                        abs(next.left+next.width/2-date.left-date.width/2)<=date.height }
            }.sortedBy { it.top }.distinctBy { it.text.replace(Regex("\\s+"),"") }.take(3)
            if(below.size!=2 || below[1].top-below[0].top<date.height*.5 ||
                below[1].top-below[0].top>date.height*1.5)return@map date
            val label=below.joinToString(" ") { it.text }
            if(!ScheduleSemantics.heading(label))return@map date
            date.copy(text="$label ${date.text}")
        }
    }
}
