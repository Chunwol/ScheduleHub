package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.ExtractedEvent
import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.ScheduleRole

/** 여러 일정이 적힌 포스터의 첫 건물명을 모든 일정에 복사하지 않는다. */
internal object EventPlaceScope {
    private val commonLabel=Regex("^\\s*(?:장소|위치|venue|place)\\s*[:：]?\\s*(.+)$",RegexOption.IGNORE_CASE)
    private val onsite=setOf(ScheduleRole.EVENT,ScheduleRole.EDUCATION,ScheduleRole.INTERVIEW)

    fun apply(source:RecognizedText,events:List<ExtractedEvent>,overallPlace:String?):List<ExtractedEvent> {
        if(overallPlace.isNullOrBlank() || events.count { it.startAt!=null }<2)return events
        val normalize:(String)->String={ it.filterNot(Char::isWhitespace) }
        val shared=source.lines.mapNotNull { line -> commonLabel.matchEntire(line.text)?.groupValues?.get(1)?.trim() }
            .filter { it.isNotBlank() }.map(normalize).distinct().singleOrNull()
        val global=normalize(overallPlace)
        return events.map { event ->
            // 표의 해당 항목에서 따로 읽은 장소는 유지한다. 공통 추측값만 범위를 제한한다.
            if(event.place?.let(normalize)!=global || normalize(event.evidenceText.orEmpty()).contains(global))event
            else if(shared==global && event.role in onsite)event
            else event.copy(place=null)
        }
    }
}
