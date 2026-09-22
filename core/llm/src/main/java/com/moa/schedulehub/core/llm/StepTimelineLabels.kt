package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.abs

/** 날짜와 이름 사이에 STEP 화살표가 끼어 있는 가로 절차표. 세 열 이상 반복된 배치만 잇는다. */
internal object StepTimelineLabels {
    fun annotate(lines:List<TextLine>,today:LocalDate):List<TextLine> {
        val steps=lines.filter { it.text.trim().matches(Regex("STEP\\s*\\d+",RegexOption.IGNORE_CASE)) }
        val mapped=mutableMapOf<TextLine,String>()
        for(step in steps) {
            val row=steps.filter { abs(it.top-step.top)<=maxOf(it.height,step.height) }
            if(row.size<3)continue
            val date=lines.filter { it.top+it.height<=step.top+step.height*.2 &&
                step.top-it.top<=step.height*3 && centered(it,step) &&
                KoreanDateParser.mentionedDates(it.text,today).isNotEmpty() }.maxByOrNull { it.top } ?: continue
            val label=lines.filter { it.top>=step.top+step.height*.7 && it.top-step.top<=step.height*3 &&
                centered(it,step) && KoreanDateParser.mentionedDates(it.text,today).isEmpty() &&
                ScheduleSemantics.heading(it.text) }.minByOrNull { it.top } ?: continue
            mapped[date]=label.text+" "+date.text
        }
        // 일부 우연한 정렬로 표제 하나만 잘못 붙이지 않는다.
        if(mapped.size<3)return lines
        return lines.map { line -> mapped[line]?.let { line.copy(text=it) } ?: line }
    }
    private fun centered(a:TextLine,b:TextLine)=abs(a.left+a.width/2.0-b.left-b.width/2.0)<=maxOf(a.height,b.height)*1.5
}
