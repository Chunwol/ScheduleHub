package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.Category

/**
 * 글에 나온 낱말로 분류를 고른다.
 *
 * 정규식 추출기와 온디바이스 추출기, 그리고 활동 분류를 고르는 화면이 같이 쓴다.
 * 모델이 "캡스톤 경진대회" 처럼 목록에 없는 분류를 지어내는 일이 잦은데,
 * 그럴 때 기타로 떨어뜨리는 것보다 낱말로 다시 골라 주는 편이 맞는 경우가 많다.
 *
 * 결과는 Figma 의 6개 분류다 (공모전·대회·취업·학교생활·동아리·기타).
 * 특강·학사는 학교생활로, 봉사·문화는 기타로 모인다.
 */
object CategoryGuesser {

    /** 공모전과 대회를 가르는 기준은 "공모" 라는 말이 있는지다. 둘 다 있으면 공모전이다 */
    private val CONTEST = Regex("공모\\s*(?:전|자격|주제|분야|대상)|콘테스트")
    private val COMPETITION = Regex("경진대회|해커톤|대회")
    private val SCHOOL = Regex("특강|세미나|워크숍|워크샵|강연|설명회|컨퍼런스|수강신청|등록금|학사|졸업|장학|계절학기|휴학")
    private val CLUB = Regex("동아리|학회|소모임")
    private val EMPLOYMENT = Regex("취업|채용|인턴|직무|현장실습|기업설명회|커리어")

    fun guess(text: String): Category = when {
        CONTEST.containsMatchIn(text) || (Regex("챌린지|챌린째|챔린지").containsMatchIn(text) &&
            Regex("상금|시상|최우수상").containsMatchIn(text)) -> Category.CONTEST
        COMPETITION.containsMatchIn(text) -> Category.COMPETITION
        // 취업 특강, 기업설명회처럼 둘에 다 걸리는 글은 취업이다. 특강이라는 낱말만 보고 학교생활로 보내지 않는다
        EMPLOYMENT.containsMatchIn(text) -> Category.EMPLOYMENT
        SCHOOL.containsMatchIn(text) -> Category.SCHOOL
        CLUB.containsMatchIn(text) -> Category.CLUB
        else -> Category.ETC
    }

    /**
     * 모델이 준 분류를 먼저 믿되, 목록에 없는 값이면 낱말로 고른다.
     * 모델은 프롬프트에 적힌 옛 분류(특강·학사·봉사·문화)로도 답하는데 [Category.parse] 가 새 분류로 옮긴다.
     *
     * @param label 모델이 답한 분류
     * @param text  분류를 다시 고를 때 볼 원문
     */
    fun resolve(label: String?, text: String): Category =
        Category.parse(label) ?: guess(if (label.isNullOrBlank()) text else "$label\n$text")
}
