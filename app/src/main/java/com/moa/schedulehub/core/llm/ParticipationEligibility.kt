package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import java.time.LocalDate

/** '그 기간에 참여 가능한 자'는 지원 자격이다. 옆 열의 심사 일정으로 만들지 않는다. */
internal object ParticipationEligibility {
    private val qualifier=Regex("참여(?:가)?가능한(?:자|분)|참여할수있는(?:자|분)")
    fun isCondition(text:String,source:RecognizedText,today:LocalDate):Boolean {
        if(qualifier.containsMatchIn(text.replace(Regex("\\s+"),"")))return true
        val anchors=source.lines.filter { it.width>0 && it.text.length>8 && text.contains(it.text) &&
            KoreanDateParser.mentionedDates(it.text,today).isNotEmpty() }
        return anchors.any { anchor ->
            source.lines.any { next ->
                next.top>=anchor.top+anchor.height*.7 && next.top-anchor.top<=anchor.height*2.5 &&
                    minOf(next.left+next.width,anchor.left+anchor.width)-maxOf(next.left,anchor.left)>=minOf(next.width,anchor.width)*.5 &&
                    KoreanDateParser.mentionedDates(next.text,today).isEmpty() &&
                    qualifier.containsMatchIn(next.text.replace(Regex("\\s+"),""))
            }
        }
    }
}
