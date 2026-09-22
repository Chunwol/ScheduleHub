package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.*
import java.time.LocalDate
import kotlin.math.abs

/** 한 접수 표제 아래 반복되는 '부문 이름 / 기간'을 각각 보존한다. */
internal object ApplicationTrackExtractor {
    private val header=Regex("^(?:신청|접수|모집|응모)기간$")
    private data class Track(val name:TextLine,val date:TextLine,val period:KoreanDateParser.Found)

    fun apply(source:RecognizedText,events:List<ExtractedEvent>,today:LocalDate):List<ExtractedEvent> {
        val tracks=(source.lines.filter { it.width>0 && header.matches(it.text.replace(" ","")) }.flatMap { heading ->
            val boundary=source.lines.filter { it.top>heading.top+heading.height &&
                abs(it.left-heading.left)<=heading.height && it.height>=heading.height*.95 &&
                it.text.any { c -> c in '가'..'힣' } && KoreanDateParser.mentionedDates(it.text,today).isEmpty() }
                .minOfOrNull { it.top } ?: heading.top+heading.height*14
            val candidates=source.lines.filter { it.top>heading.top+heading.height && it.top<boundary &&
                abs(it.left-heading.left)<=heading.height*2 && KoreanDateParser.parse(it.text,today).end!=null }
                .mapNotNull { date ->
                    val name=source.lines.filter { it.top>heading.top+heading.height && it.top+it.height<=date.top &&
                        date.top-it.top-it.height<=date.height*1.4 && it.height<=heading.height*.9 &&
                        it.left>=date.left-date.height && it.left+it.width<=date.left+date.width+date.height &&
                        it.text.length in 2..32 && it.text.any(Char::isLetter) &&
                        KoreanDateParser.mentionedDates(it.text,today).isEmpty() &&
                        ScheduleSemantics.role(it.text)==ScheduleRole.UNKNOWN &&
                        !Regex("주제|대상|방법|자격|문의|제출|가능|까지|선착순").containsMatchIn(it.text) }
                        .maxByOrNull { it.top } ?: return@mapNotNull null
                    Track(name,date,KoreanDateParser.parse(date.text,today))
                }
            candidates.takeIf { it.size>=2 && it.map { row -> row.name.text }.distinct().size==it.size }.orEmpty()
        }+inlineTracks(source,today)).distinctBy { it.date.left to it.date.top }
        if(tracks.isEmpty())return events
        return events.map { event ->
            val track=tracks.singleOrNull { event.evidenceText.orEmpty().contains(it.date.text) &&
                event.startAt==it.period.start && event.endAt==it.period.end } ?: return@map event
            event.copy(title=track.name.text,role=ScheduleRole.APPLICATION,
                evidenceText=track.name.text+"\n"+track.date.text,
                needsReview=event.needsReview || track.name.requiresReview || track.date.requiresReview)
        }
    }

    /** 주제어 목록과 '기간 + 주제어'가 함께 있는 접수 표. 읽힌 이름만 연결한다. */
    private fun inlineTracks(source:RecognizedText,today:LocalDate):List<Track> {
        val headings=source.lines.filter { it.width>0 && it.text.replace(" ","").contains("접수일정") }
        if(headings.isEmpty())return emptyList()
        val names=source.lines.filter { it.width>0 && Regex("^[①-⑳©ⓒ]").containsMatchIn(it.text.trim()) }
        fun key(text:String)=text.replace(Regex("[\\s①-⑳©ⓒ]"),"")
        val tracks=source.lines.mapNotNull { row ->
            val period=KoreanDateParser.parse(row.text,today)
            if(period.start==null || period.end==null || period.matchedRanges.size!=2)return@mapNotNull null
            val suffix=row.text.substring(period.matchedRanges.last().last+1)
                .replace(Regex("^[.\\s]*(?:\\([월화수목금토일](?:요일)?\\))?[.\\s]*"),"").trim()
            if(suffix.length !in 3..32 || !suffix.any { it in '가'..'힣' } || ScheduleSemantics.role(suffix)!=ScheduleRole.UNKNOWN)return@mapNotNull null
            if(headings.none { it.top<row.top && row.top-it.top<maxOf(it.height,row.height)*25 &&
                    it.left>=row.left-row.height && it.left<row.left+row.width+row.height*6 })return@mapNotNull null
            val normalized=key(suffix)
            val printed=names.filter { it.left+it.width<row.left && abs(it.top-row.top)<row.height*6 &&
                key(it.text).let { name -> name.length==normalized.length && name.zip(normalized).count { (a,b)->a!=b }<=1 } }
                .singleOrNull() ?: return@mapNotNull null
            // 완전히 다른 단어를 유사도만으로 고르지 않는다. 한 글자 차이는 양쪽 문구의 대부분이 일치할 때만.
            if(key(printed.text)!=normalized && normalized.length<6)return@mapNotNull null
            Track(printed.copy(text=printed.text.replace(Regex("^[①-⑳©ⓒ]\\s*"),"")),row,period)
        }
        return tracks.filter { row -> tracks.count { abs(it.date.left-row.date.left)<=maxOf(it.date.height,row.date.height)*2 }>=2 }
    }
}
