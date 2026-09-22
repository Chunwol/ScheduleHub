package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.TextLine
import java.time.LocalDate

/** 서로 다른 인식기의 숫자 일치만 보정 근거로 삼는다. 형식/확신 점수 하나만으로 날짜를 만들지 않는다. */
internal object NumericEvidenceRepair {
    private val parentheses=Regex("\\([^)]*\\)")
    private fun bare(text: String)=text.replace(parentheses,"").trim()
    private fun digits(text: String)=bare(text).filter(Char::isDigit)
    fun repair(line: TextLine,today: LocalDate): TextLine {
        DecorativeDateRepair.repair(line,today)?.let { return it }
        EnglishNumericDateRepair.repair(line,today)?.let { return it }
        val numeric=line.numericReading?.let { value ->
            // 숫자 전용 인식기의 날짜 칸에서 점을 쉼표로 읽은 경우. 본문/가격 전체에는 적용하지 않는다.
            if(bare(value).matches(Regex("[\\d\\s.,~〜–—/\\-]+")))value.replace(',','.')else value
        } ?: return line
        if(line.numericConfidence<.82f || ':' in line.text)return line
        corroboratedDate(line,numeric,today)?.let { return it }
        // 제목·주소·금액·문장에는 적용하지 않는다.
        if(!bare(line.text).matches(Regex("['‘’\\dOIlo\\s.,~〜–—/\\-]+")))return line
        if(!bare(numeric).matches(Regex("['‘’\\d\\s.,~〜–—/\\-]+")))return line
        val dates=KoreanDateParser.mentionedDates(bare(numeric),today)
        if(dates.isEmpty())return line
        val readings=(listOf(line.text)+line.alternatives).distinct()
        val currentDates=KoreanDateParser.mentionedDates(line.text,today)
        if(currentDates.isNotEmpty() && currentDates!=dates) {
            // O/0, I/1을 숫자 모델과 다른 OCR이 함께 뒷받침할 때만 교정한다.
            val confusableSupport=readings.any { reading ->
                val prefix=Regex("^[‘’'\\s]*[0-9OIlo.\\s/~-]+").find(reading)?.value.orEmpty()
                prefix.any { it in "OIlo" } && KoreanDateParser.mentionedDates(prefix
                    .replace('O','0').replace('o','0').replace('I','1').replace('l','1'),today)==dates
            }
            if(confusableSupport)return line.copy(text=bare(numeric).trim()+
                (if(Regex("[~〜–—-]\\s*$").containsMatchIn(line.text))" ~"else ""),requiresReview=false)
            // 숫자 모델 하나가 날짜를 바꾸지 못하게 한다. 이미 다른 OCR과 일치한 값은 유지한다.
            val independentSupport=readings.count { it!=numeric && KoreanDateParser.mentionedDates(it,today)==currentDates }
            return if(independentSupport>=2)line else line.copy(requiresReview=true)
        }
        val support=readings.firstOrNull { KoreanDateParser.mentionedDates(it,today)==dates }
        if(support!=null)return line.copy(text=support,requiresReview=false,alternatives=(readings+numeric).distinct())
        // 점이 빠진 '116'와 숫자 모델의 '11.6'처럼 숫자열이 같은 경우.
        // 원문에 남은 요일까지 맞아야 채택한다.
        val weekday=Regex("\\(([월화수목금토일])\\)").find(line.text)?.groupValues?.get(1)
        if(dates.size==1 && weekday!=null && dates.single().dayOfWeek.value=="월화수목금토일".indexOf(weekday)+1 &&
            readings.any { digits(it)==digits(numeric) }) {
            return line.copy(text=bare(numeric)+"($weekday)",requiresReview=false,alternatives=(readings+numeric).distinct())
        }
        return line
    }

    /** 작은 날짜 셀: 서로 다른 두 인식이 일치하고 원문의 요일도 맞을 때만 숫자를 고친다. */
    private fun corroboratedDate(line:TextLine,numeric:String,today:LocalDate):TextLine? {
        if(line.confidence<=0f || line.confidence>=.9f || line.numericConfidence<.95f)return null
        val date=Regex("^\\s*(?:20\\d{2}[./]\\s*)?\\d{1,2}[.,/]\\s*\\d{1,2}\\.?")
        val original=date.find(line.text) ?: return null
        if(!line.text.substring(original.range.last+1).matches(Regex("\\s*(?:\\([월화수목금토일]\\))?\\s*(?:예정)?\\s*")))return null
        if(!bare(numeric).matches(Regex("[\\d\\s.,/]+")))return null
        val target=KoreanDateParser.mentionedDates(bare(numeric),today).singleOrNull() ?: return null
        val current=KoreanDateParser.mentionedDates(line.text,today).singleOrNull() ?: return null
        if(current==target)return null
        val alternatives=line.alternatives.filter { it!=line.text && it!=numeric }
        val alternativeDates=alternatives.flatMap { reading ->
            // 작은 점을 쉼표로 읽은 날짜 셀만 허용한다. 본문의 쉼표는 바꾸지 않는다.
            val value=if(bare(reading).matches(Regex("[\\d\\s.,/]+")))reading.replace(',','.')else reading
            KoreanDateParser.mentionedDates(value,today)
        }.toSet()
        if(alternativeDates!=setOf(target))return null
        val weekday=Regex("\\(([월화수목금토일])\\)").find(line.text)?.groupValues?.get(1) ?: return null
        if(target.dayOfWeek.value!="월화수목금토일".indexOf(weekday)+1)return null
        val replacement=bare(numeric).trim().trimEnd('.')
        return line.copy(text=line.text.replaceRange(original.range,replacement),
            alternatives=(listOf(line.text)+line.alternatives+numeric).distinct(),requiresReview=false)
    }
}
