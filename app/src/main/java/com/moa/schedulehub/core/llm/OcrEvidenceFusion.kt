package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.RecognizedText
import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

/** 다른 OCR의 확신 점수는 직접 비교하지 않는다. 같은 위치의 날짜와 요일 근거를 비교한다. */
object OcrEvidenceFusion {
    fun combine(primary: RecognizedText, korean: RecognizedText, today: LocalDate=LocalDate.now()): RecognizedText {
        if(primary.isEmpty)return korean.copy(sourceTexts=listOf(primary.text,korean.text))
        if(korean.isEmpty)return primary.copy(sourceTexts=listOf(primary.text,korean.text))
        val used=mutableSetOf<Int>()
        val sideDateConflicts=mutableSetOf<TextLine>()
        val reference=KoreanDateParser.referenceDate(primary.text,today)
        val lines=korean.lines.map { line ->
            val match=primary.lines.withIndex().filter { it.index !in used && comparable(it.value,line) }
                .maxByOrNull { overlap(it.value,line) }
            if(match==null)return@map line
            used+=match.index
            val other=match.value
            val primaryDates=KoreanDateParser.mentionedDates(other.text,reference)
            val koreanDates=KoreanDateParser.mentionedDates(line.text,reference)
            // 한 엔진이 제목+옆 칸 날짜를 한 행으로 읽었으면 제목 좌표에 날짜를 복사하지 않는다.
            // 숫자가 서로 달라도 날짜 셀은 옆 칸이다. 충돌은 그 날짜에 남기고 제목으로 복사하지 않는다.
            val sideDate=if(primaryDates.isNotEmpty() && koreanDates.isEmpty() && other.width>line.width*1.4)
                korean.lines.singleOrNull { peer -> peer!==line && peer.left>=line.left+line.width-line.height*.3 &&
                    overlap(other,peer)>=.55 &&
                    kotlin.math.abs(peer.top+peer.height/2.0-line.top-line.height/2.0)<=maxOf(peer.height,line.height)*.75 &&
                    KoreanDateParser.mentionedDates(peer.text,reference).isNotEmpty() } else null
            if(sideDate!=null) {
                val peerDates=KoreanDateParser.mentionedDates(sideDate.text,reference)
                val peerWeekday=weekdayEvidence(sideDate.text,reference)
                if(peerDates!=primaryDates && !(peerWeekday>0 && peerWeekday>weekdayEvidence(other.text,reference)))
                    sideDateConflicts+=sideDate
                return@map line
            }
            val alternatives=listOf(other.text,line.text).distinct()
            when {
                primaryDates.isNotEmpty() && koreanDates.isEmpty() -> line.copy(text=other.text,alternatives=alternatives)
                primaryDates.isNotEmpty() && koreanDates.isNotEmpty() && primaryDates!=koreanDates -> {
                    val p=weekdayEvidence(other.text,reference)
                    val k=weekdayEvidence(line.text,reference)
                    when {
                        primaryDates.containsAll(koreanDates) &&
                            (other.width>line.width*1.4 || other.height>line.height*1.5) -> line.copy(alternatives=alternatives)
                        // 같은 날짜의 숫자 충돌이 아니라, 한쪽에서 월/날짜가 통째로 빠진 기간.
                        // 실제 읽은 두 끝 날짜가 있고 다른 쪽은 그 부분집합일 때만 완전한 쪽을 남긴다.
                        primaryDates.size==2 && koreanDates.size==1 && primaryDates.containsAll(koreanDates) &&
                            Regex("[~〜–—-]").containsMatchIn(other.text) && KoreanDateParser.parse(other.text,reference).end!=null ->
                            line.copy(text=other.text,alternatives=alternatives)
                        koreanDates.size==2 && primaryDates.size==1 && koreanDates.containsAll(primaryDates) &&
                            Regex("[~〜–—-]").containsMatchIn(line.text) && KoreanDateParser.parse(line.text,reference).end!=null ->
                            line.copy(alternatives=alternatives)
                        p>k && p>0 -> line.copy(text=other.text,alternatives=alternatives)
                        k>p && k>0 -> line.copy(alternatives=alternatives)
                        else -> line.copy(alternatives=alternatives,requiresReview=true)
                    }
                }
                else -> line.copy(alternatives=alternatives)
            }
        }.toMutableList()
        primary.lines.forEachIndexed { i,line ->
            if(i !in used && line.confidence>=.8f && KoreanDateParser.mentionedDates(line.text,reference).isNotEmpty() &&
                korean.lines.none { overlap(it,line)>.3 })lines+=line
        }
        return RecognizedText(lines.map { line -> reconcileLine(line,reference).let { result ->
            if(sideDateConflicts.any { it.left==line.left && it.top==line.top })result.copy(requiresReview=true)else result
        } }.sortedWith(compareBy<TextLine> { it.top }.thenBy { it.left }),
            listOf(primary.text,korean.text),korean.tableCells,korean.dateRangeLinks)
    }

    internal fun reconcileLine(line: TextLine,today: LocalDate): TextLine {
        val readings=(listOf(line.text)+line.alternatives).distinct()
        val dates=KoreanDateParser.mentionedDates(line.text,today)
        val agreeing=readings.count { KoreanDateParser.mentionedDates(it,today)==dates }
        val explicitRange=readings.firstOrNull { it!=line.text && dates.size==2 &&
            KoreanDateParser.mentionedDates(it,today)==dates && KoreanDateParser.parse(it,today).end!=null &&
            KoreanDateParser.parse(line.text,today).end==null }
        val resolved=when {
            // 양 끝 숫자는 두 OCR이 동의하고 한쪽만 '~'를 읽은 경우. 새 날짜를 보충하지 않는다.
            explicitRange!=null -> line.copy(text=explicitRange)
            dates.isEmpty() -> {
                val valid=readings.filter { KoreanDateParser.mentionedDates(it,today).isNotEmpty() }
                val groups=valid.groupBy { KoreanDateParser.mentionedDates(it,today) }
                if(groups.size==1)line.copy(text=valid.first(),requiresReview=false) else line
            }
            dates.isNotEmpty() && agreeing>=2 -> line.copy(requiresReview=false)
            dates.size==1 -> {
                val complete=readings.filter { text ->
                    val candidate=KoreanDateParser.mentionedDates(text,today)
                    candidate.size==2 && candidate.containsAll(dates) &&
                        Regex("[~〜–—-]").containsMatchIn(text) && KoreanDateParser.parse(text,today).end!=null }
                // 두 개 이상의 서로 다른 끝 날짜 후보가 있으면 선택하지 않는다.
                if(complete.isNotEmpty() && complete.map { KoreanDateParser.mentionedDates(it,today) }.distinct().size==1)
                    line.copy(text=complete.first(),requiresReview=false) else line
            }
            else -> line
        }
        return ClockEvidenceRepair.repair(NumericEvidenceRepair.repair(resolved,today),today)
    }

    private fun comparable(a:TextLine,b:TextLine):Boolean = a.width>0 && b.width>0 &&
        a.width.toDouble()/b.width in .45..2.2 && overlap(a,b)>=.55

    private fun overlap(a:TextLine,b:TextLine):Double {
        val w=(min(a.left+a.width,b.left+b.width)-max(a.left,b.left)).coerceAtLeast(0)
        val h=(min(a.top+a.height,b.top+b.height)-max(a.top,b.top)).coerceAtLeast(0)
        return w.toDouble()*h/min((a.width.toLong()*a.height).coerceAtLeast(1),(b.width.toLong()*b.height).coerceAtLeast(1))
    }

    private fun weekdayEvidence(text:String,today:LocalDate):Int {
        val weekday=Regex("[.(（\\[\\s]([월화수목금토일])(?:요일)?[)）.\\]\\s]")
        var result=0
        weekday.findAll(text).forEach { match ->
            val dates=KoreanDateParser.parseAll(text.substring(0,match.range.first),today)
            val date=dates.lastOrNull()?.let { it.end ?: it.start }?.toLocalDate() ?: return@forEach
            val expected="월화수목금토일".indexOf(match.groupValues[1])+1
            result+=if(date.dayOfWeek.value==expected)1 else -1
        }
        return result
    }
}
