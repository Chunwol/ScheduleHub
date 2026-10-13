package com.moa.schedulehub.core.model

import java.time.LocalDateTime

/**
 * 저장하기 전 검사 결과.
 *
 * 문구를 여기 같이 두는 이유: 확인 화면 말고 다른 곳(상세 화면 편집 등)에서 저장하더라도
 * 같은 이유는 같은 말로 알려 줘야 사용자가 헷갈리지 않는다.
 */
sealed interface EventValidation {

    data object Valid : EventValidation

    sealed class Invalid(val message: String) : EventValidation {
        data object BlankTitle : Invalid("제목을 입력하세요.")
        data object MissingStart : Invalid("시작일을 입력하세요.")
        data object EndNotAfterStart : Invalid("종료 일시는 시작 일시보다 늦어야 합니다.")
    }
}

/**
 * 일정을 저장할 때 따지는 규칙.
 *
 * 안드로이드와 무관한 순수 함수로 모아 두어 기기 없이 전부 시험한다.
 * 화면은 여기서 답을 받아 보여 주기만 한다.
 */
object EventRules {

    /**
     * 제목 바이그램 유사도(Dice 계수)가 이 값 이상이면 같은 행사로 본다.
     *
     * 0.7 로 정한 근거는 실제로 헷갈리는 두 경우 사이에 선을 긋기 위해서다.
     * - OCR 이 한 글자를 틀린 경우: "교내 앱 개발 경진대회" 와 "교내 앱 개발 경진대희" 는 0.88
     * - 같은 날 이름만 비슷한 다른 행사: "캡스톤 디자인 발표회" 와 "캡스톤 디자인 설명회" 는 0.63
     * 앞쪽은 묻고 뒤쪽은 그냥 저장하게 하려면 그 사이 값이어야 한다.
     */
    const val TITLE_SIMILARITY_THRESHOLD = 0.7

    /**
     * 한쪽 제목이 다른 쪽에 통째로 들어 있으면 같은 행사로 보는데, 너무 짧으면 우연히 겹친다.
     * "특강" 같은 두 글자는 "AI 특강", "취업 특강" 어디에나 들어가서 세 글자부터만 인정한다.
     */
    const val MIN_CONTAINED_LENGTH = 3

    /**
     * 제목과 시작일은 꼭 있어야 하고, 종료는 시작보다 늦어야 한다.
     *
     * 시작일이 없는 일정은 DB 에도 들어가지 않는다. 포스터에서 날짜를 못 읽은 초안은
     * 사용자가 날짜를 채워야 저장된다.
     * 제목을 먼저 따지는 건, 여러 개가 틀렸을 때 더 기본적인 것부터 고치게 하려는 것이다.
     */
    fun validate(title: String, startAt: LocalDateTime?, endAt: LocalDateTime?): EventValidation =
        when {
            title.isBlank() -> EventValidation.Invalid.BlankTitle
            startAt == null -> EventValidation.Invalid.MissingStart
            endAt != null && !endAt.isAfter(startAt) -> EventValidation.Invalid.EndNotAfterStart
            else -> EventValidation.Valid
        }

    fun validate(event: ScheduleEvent): EventValidation {
        val start = event.startAt?.let { if (event.timeSpecified) it else it.toLocalDate().atStartOfDay() }
        val end = event.endAt?.let {
            // 시간 선택을 비워 둔 종료일은 그날 끝까지다.
            if (event.endTimeSpecified) it else it.toLocalDate().atTime(java.time.LocalTime.MAX)
        }
        return validate(event.title, start, end)
    }

    /**
     * 같은 포스터를 두 번 찍어 저장했을 법한지.
     *
     * 시작 **날짜**가 같고 제목이 비슷하면 그렇다고 본다. 시각은 보지 않는다.
     * 정규식과 모델이 시각을 다르게 읽는 일이 잦아서, 시각까지 맞추면 중복을 놓친다.
     * 둘 다 날짜가 없으면 같은 날로 친다 (날짜를 못 읽은 포스터를 두 번 저장한 경우).
     *
     * 막는 게 아니라 한 번 묻는 용도라서, 조금 넉넉하게 잡아도 괜찮다.
     */
    fun isLikelyDuplicate(a: ScheduleEvent, b: ScheduleEvent): Boolean {
        if (a.startAt?.toLocalDate() != b.startAt?.toLocalDate()) return false
        return isSimilarTitle(a.title, b.title)
    }

    /**
     * [existing] 에서 [candidate] 와 겹쳐 보이는 첫 일정.
     * 이미 저장된 일정을 고치는 중이면(id 가 0 이 아니면) 자기 자신은 뺀다.
     */
    fun findDuplicate(candidate: ScheduleEvent, existing: Iterable<ScheduleEvent>): ScheduleEvent? =
        existing.firstOrNull { other ->
            val isSelf = candidate.id != 0L && other.id == candidate.id
            !isSelf && isLikelyDuplicate(candidate, other)
        }

    /**
     * 띄어쓰기·문장부호·괄호를 무시하고 비교한다.
     * OCR 이 "교내 앱" 을 "교내앱" 으로 붙이거나 "[공모전]" 같은 머리말이 붙는 일이 흔해서다.
     */
    fun isSimilarTitle(a: String, b: String): Boolean {
        val x = normalizeTitle(a)
        val y = normalizeTitle(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true

        val (shorter, longer) = if (x.length <= y.length) x to y else y to x
        if (shorter.length >= MIN_CONTAINED_LENGTH && shorter in longer) return true

        return dice(x, y) >= TITLE_SIMILARITY_THRESHOLD
    }

    /** 글자와 숫자만 남기고 소문자로 맞춘다. 한글 음절은 글자로 취급되므로 그대로 남는다 */
    fun normalizeTitle(title: String): String = buildString {
        title.lowercase().forEach { if (it.isLetterOrDigit()) append(it) }
    }

    /** 정규화한 두 제목의 바이그램 유사도. 0.0 ~ 1.0 */
    fun titleSimilarity(a: String, b: String): Double = dice(normalizeTitle(a), normalizeTitle(b))

    /**
     * 연속한 두 글자 묶음이 얼마나 겹치는지. 같은 묶음이 여러 번 나오면 그 횟수만큼만 인정한다.
     * 한 글자 차이가 묶음 두 개만 깨뜨려서, 긴 제목일수록 오타에 너그럽다.
     */
    private fun dice(x: String, y: String): Double {
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x == y) return 1.0
        if (x.length < 2 || y.length < 2) return 0.0

        val remaining = HashMap<String, Int>()
        x.windowed(2).forEach { remaining[it] = (remaining[it] ?: 0) + 1 }
        var shared = 0
        y.windowed(2).forEach { gram ->
            val left = remaining[gram] ?: 0
            if (left > 0) {
                shared++
                remaining[gram] = left - 1
            }
        }
        return 2.0 * shared / ((x.length - 1) + (y.length - 1))
    }
}
