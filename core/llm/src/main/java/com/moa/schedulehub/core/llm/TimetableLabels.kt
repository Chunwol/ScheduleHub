package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.TextLine
import kotlin.math.abs

/** 시간표의 내용 열과 발표자/소속 열을 구별한다. 문장을 새로 쓰지 않고 원문 조각만 고른다. */
internal object TimetableLabels {
    private val affiliation=Regex("병원|대학교|대학원|(?:의학|공학|이비인후|외|피부|영상의학)과|교실|주임교수")
    private val shortName=Regex("[가-힣]{2,5}|[A-Z]+(?:[ -][A-Z]+){1,4}")
    private val badge=Regex("Global|Keynote|Special|[가-힣\\s]*(?:전문\\s*)?강연\\s*\\d+",RegexOption.IGNORE_CASE)
    private val section=Regex("Session\\s*[IVXl1-9]+",RegexOption.IGNORE_CASE)
    private val speaker=Regex("(?:대표(?:회장)?|본부장|책임|교수|실장|센터장|위원|부의장|CEO)$|\\s[|I]\\s.*(?:President|Professor|Director|Officer|Head|Founder)",RegexOption.IGNORE_CASE)
    fun excluded(text:String)=section.matches(text.trim()) || text.trim().uppercase(java.util.Locale.ROOT) in setOf("TIME","TABLE","TIMETABLE")

    /** 가로 카드 세 개 이상에서 반복되는 '제목-시각' 배치. 옆 카드와 시각 아래 연사는 섞지 않는다. */
    fun horizontalCards(clocks:List<TextLine>,lines:List<TextLine>):Map<TextLine,String> {
        val result=linkedMapOf<TextLine,String>()
        for(clock in clocks) {
            val peers=clocks.filter { abs(center(it)-center(clock))<=maxOf(it.height,clock.height)*.8 }.sortedBy { it.left }
            if(peers.size<3 || peers.zipWithNext().any { (a,b)->a.left+a.width>=b.left })continue
            val stride=peers.zipWithNext().map { (a,b)->b.left-a.left }.sorted().let { it[it.size/2] }
            val right=peers.firstOrNull { it.left>clock.left }?.left ?: (clock.left+stride)
            val choices=lines.filter { line -> line!==clock && line.top+line.height<=clock.top &&
                clock.top-line.top<=clock.height*5 && abs(line.left-clock.left)<=clock.height &&
                line.left+line.width<right-clock.height*.5 && line.height>=clock.height*.95 &&
                line.text.length in 3..80 && line.text.any(Char::isLetter) && !isSpeaker(line.text) &&
                !excluded(line.text) && !ActivityExtractor.hasTime(line.text) &&
                !Regex("\\d+[./월]|20\\d{2}|PROGRAM|시간|내용",RegexOption.IGNORE_CASE).containsMatchIn(line.text)
            }.sortedByDescending { it.top }
            val seed=choices.firstOrNull()?.takeIf { clock.top-it.top-it.height<=clock.height*1.5 } ?: continue
            val group=mutableListOf(seed)
            for(line in choices.drop(1)) {
                if(group.size>=3 || group.last().top-line.top-line.height>maxOf(group.last().height,line.height)*.6)break
                group+=line
            }
            result[clock]=group.asReversed().joinToString(" ") { it.text }
        }
        return result.takeIf { it.size>=3 } ?: emptyMap()
    }

    fun aboveClock(clock:TextLine,clocks:List<TextLine>,lines:List<TextLine>):String? {
        // 병합 시간 셀의 맨 위에 개회/발제/토론 구분이 놓인 표. 가운데 발표자 이름보다 표제를 쓴다.
        val groupNames=lines.filter { Regex("^(?:개회|발제|토론|종합토론|폐회)$").matches(it.text.trim()) &&
            clocks.any { row -> it.top<row.top && row.top-it.top<=row.height*8 &&
                abs(it.left-row.left)<=row.height &&
                clocks.none { previous -> previous!==row && previous.top>it.top && previous.top<row.top &&
                    abs(previous.left-row.left)<=row.height } } }
        if(groupNames.size>=2)groupNames.filter { it.top<clock.top && clock.top-it.top<=clock.height*8 &&
            abs(it.left-clock.left)<=clock.height &&
            clocks.none { previous -> previous!==clock && previous.top>it.top && previous.top<clock.top &&
                abs(previous.left-clock.left)<=clock.height } }.maxByOrNull { it.top }?.let { return it.text.trim() }
        val previous=clocks.filter { it.top<clock.top && abs(it.left-clock.left)<clock.height*2 }.maxOfOrNull { it.top+it.height } ?: 0
        val choices=lines.filter { it.top+it.height<=clock.top+clock.height*.2 && it.top>previous &&
            clock.top-it.top<=clock.height*3.5 && abs(it.left-clock.left)<=clock.height*.75 &&
            it.left+it.width<=clock.left+clock.width+clock.height && it.text.length in 3..32 &&
            it.text.any(Char::isLetter) && !ActivityExtractor.hasTime(it.text) &&
            !Regex("\\d+[./월]|20\\d{2}|PROGRAM|시간|내용",RegexOption.IGNORE_CASE).containsMatchIn(it.text) }
            .sortedByDescending { it.top }
        val seed=choices.firstOrNull()?.takeIf { clock.top-it.top-it.height<=clock.height } ?: return null
        // 제목이 시각 위에 놓인 배치가 여러 행에 반복되어야 한다.
        if(clocks.count { other -> lines.any { line -> line.top+line.height<=other.top+other.height*.2 &&
            other.top-line.top-line.height in 0..other.height && abs(line.left-other.left)<other.height*.75 &&
            line.text.any(Char::isLetter) && !ActivityExtractor.hasTime(line.text) && line.text.length in 3..32 } }<2)return null
        val group=mutableListOf(seed)
        for(line in choices.drop(1)) {
            val last=group.last()
            if(last.top-line.top-line.height>maxOf(last.height,line.height)*.4)break
            group+=line
        }
        return group.asReversed().joinToString(" ") { it.text }
    }

    fun rightSeed(clock:TextLine,clocks:List<TextLine>,lines:List<TextLine>,valid:(String)->Boolean):TextLine? {
        val row=lines.filter { it!==clock && it.left>=clock.left+clock.width-clock.height*.75 &&
            abs(center(it)-center(clock))<maxOf(it.height,clock.height)*.75 && valid(it.text) && !excluded(it.text) }
            .sortedBy { it.left }
        val first=row.firstOrNull() ?: return null
        // 이름-소속-발제문 열이 세 행 이상 반복되는 표에서만 이름 열을 건너뛴다.
        val nameColumn=shortName.matches(first.text.trim()) && row.drop(1).any { affiliation.containsMatchIn(it.text) } &&
            clocks.count { other -> lines.any { name -> abs(center(name)-center(other))<maxOf(name.height,other.height)*.75 &&
                abs(name.left+name.width/2.0-first.left-first.width/2.0)<maxOf(name.height,first.height)*2 && shortName.matches(name.text.trim()) } }>=3
        if(nameColumn) {
            val department=row.drop(1).first { affiliation.containsMatchIn(it.text) }
            return row.firstOrNull { it.left>=department.left+department.width-clock.height*.5 && !affiliation.containsMatchIn(it.text) }
                ?: lines.filter { it.left>=department.left+department.width-clock.height*.5 &&
                    abs(center(it)-center(clock))<=clock.height*1.4 && valid(it.text) && !excluded(it.text) }
                    .minByOrNull { abs(center(it)-center(clock)) }
                ?: first
        }
        if(badge.matches(first.text.trim())) {
            val next=row.drop(1).firstOrNull() ?: return first
            // 다음 칸이 발제문이 아니라 이름·소속이면 강연 이름을 유지한다.
            if(isSpeaker(next.text) || Regex("(?i),\\s*(?:University|Institute|College)\\b").containsMatchIn(next.text))return first
            return next
        }
        return first
    }

    fun clean(text:String):String {
        val value=text.trim(' ','|','·',':','•').trimEnd(' ','(','（')
            .replace(Regex("^PART\\s*[IilVvXx0-9]+\\s*[:：]\\s*(?=\\S)",RegexOption.IGNORE_CASE),"")
        // 같은 시간 셀에 함께 적힌 식순은 발표자 이름처럼 버리지 않는다.
        if(value.replace(" ","").matches(Regex("개회사(?:및|[·/])?축사")))return "개회사 축사"
        return Regex("^(개회사|폐회사)(?:\\s|$)").find(value)?.groupValues?.get(1) ?: value
    }
    fun isSpeaker(text:String)=speaker.containsMatchIn(text.trim())
    private fun center(line:TextLine)=line.top+line.height/2.0
}
