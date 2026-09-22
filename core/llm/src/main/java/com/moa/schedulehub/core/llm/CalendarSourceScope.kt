package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText

/** 출품작의 제작 자격 기간은 신청/행사 일정과 별개다. 저장 원문은 바꾸지 않는다. */
internal object CalendarSourceScope {
    private val workEligibility=Regex("(?:촬영|제작)\\s*기간\\s*[:：].*(?:기간\\s*중|이후|이전|이내).*(?:사진|작품)")
    fun calendar(source:RecognizedText):RecognizedText = CommemorativeDateScope.apply(source.copy(lines=source.lines.filterNot { line ->
        workEligibility.containsMatchIn(line.text) || line.alternatives.any(workEligibility::containsMatchIn)
    }))
}
