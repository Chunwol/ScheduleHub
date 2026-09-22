package com.moa.schedulehub.core.llm

/** 작은 일정표 표제만 다룬다. 행사명·날짜·본문은 이 사전으로 고치지 않는다. */
internal object ScheduleLabelNormalizer {
    private val labels=listOf("접수","신청","모집","참가모집","접수기간","모집기간","예선","본선","결선",
        "팀빌딩","멘토링","오리엔테이션","사전교육","서류심사","예선심사","본선심사","서면평가","발표평가",
        "합격자발표","결과발표","최종결과발표","시상식","온라인투표","온라인전시")
    fun repair(readings:List<String>):String? {
        val words=readings.map { it.replace(Regex("[\\s·•|]"),"") }.distinct()
        if(words.any { it in labels })return words.first { it in labels }
        val candidates=words.mapNotNull { word ->
            if(word.length !in 2..8 || word.any { it !in '가'..'힣' })return@mapNotNull null
            val scored=labels.filter { it.length==word.length }.map { label -> label to differences(word,label) }.sortedBy { it.second }
            val first=scored.firstOrNull() ?: return@mapNotNull null
            // 같은 글자 수, 한두 자모 차이, 차순위와 충분한 간격. 날짜는 전혀 건드리지 않는다.
            first.first.takeIf { first.second<=2 && first.second.toDouble()/(word.length*3)<=.24 &&
                (scored.getOrNull(1)?.second ?: 99)>=first.second+2 }
        }
        return candidates.distinct().singleOrNull()
    }
    /** 옆 날짜행을 넓게 읽은 별도 OCR에도 같은 표제가 있을 때만 한 글자 깨짐을 보완한다. */
    fun corroborated(primary:String, other:String):String? {
        val word=primary.replace(Regex("[\\s·•|:：]"),"")
        if(word in labels || word.length !in 3..8)return null
        val candidate=repair(listOf(other)) ?: return null
        if(candidate.length!=word.length)return null
        val agreement=word.zip(candidate).count { (a,b) -> a==b && a in '가'..'힣' }
        return candidate.takeIf { agreement>=word.length-1 && other.replace(" ","")!=word }
    }
    private fun differences(a:String,b:String):Int = a.zip(b).sumOf { (x,y) ->
        val m=x.code-0xac00;val n=y.code-0xac00
        (if(m/588!=n/588)1 else 0)+(if(m%588/28!=n%588/28)1 else 0)+(if(m%28!=n%28)1 else 0)
    }
}
