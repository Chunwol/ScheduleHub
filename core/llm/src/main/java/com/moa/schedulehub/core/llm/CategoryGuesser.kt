package com.moa.schedulehub.core.llm

import com.moa.schedulehub.core.model.Category

/**
 * 글에 나온 낱말로 분류를 고른다.
 *
 * 정규식 추출기와 온디바이스 추출기가 같이 쓴다.
 * 모델이 "캡스톤 경진대회" 처럼 목록에 없는 분류를 지어내는 일이 잦은데,
 * 그럴 때 기타로 떨어뜨리는 것보다 낱말로 다시 골라 주는 편이 맞는 경우가 많다.
 */
internal object CategoryGuesser {

    private val CONTEST = Regex("공모\\s*(?:전|자격|주제|분야|대상)|경진대회|콘테스트|해커톤|대회")
    private val LECTURE = Regex("특강|세미나|워크숍|워크샵|강연|설명회|컨퍼런스")
    private val ACADEMIC = Regex("수강신청|등록금|학사|졸업|장학|계절학기|휴학")
    private val CLUB = Regex("동아리|학회|소모임")
    private val EMPLOYMENT = Regex("취업|채용|인턴|직무|현장실습|기업설명회|커리어")
    private val VOLUNTEER = Regex("봉사|서포터즈|자원활동|교육봉사")
    private val CULTURE = Regex("공연|전시|축제|영화|상영|콘서트|체육대회")

    fun guess(text: String): Category = when {
        CONTEST.containsMatchIn(text) || (Regex("챌린지|챌린째|챔린지").containsMatchIn(text) &&
            Regex("상금|시상|최우수상").containsMatchIn(text)) -> Category.CONTEST
        LECTURE.containsMatchIn(text) -> Category.LECTURE
        ACADEMIC.containsMatchIn(text) -> Category.ACADEMIC
        CLUB.containsMatchIn(text) -> Category.CLUB
        EMPLOYMENT.containsMatchIn(text) -> Category.EMPLOYMENT
        VOLUNTEER.containsMatchIn(text) -> Category.VOLUNTEER
        CULTURE.containsMatchIn(text) -> Category.CULTURE
        else -> Category.ETC
    }

    /**
     * 모델이 준 분류를 먼저 믿되, 목록에 없는 값이면 낱말로 고른다.
     *
     * @param label 모델이 답한 분류
     * @param text  분류를 다시 고를 때 볼 원문
     */
    fun resolve(label: String?, text: String): Category {
        val exact = Category.entries.firstOrNull { it.label == label?.trim() }
        return exact ?: guess(if (label.isNullOrBlank()) text else "$label\n$text")
    }
}
