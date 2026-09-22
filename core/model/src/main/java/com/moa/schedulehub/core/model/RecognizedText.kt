package com.moa.schedulehub.core.model

/**
 * 사진에서 읽어낸 글자와 그 생김새.
 *
 * 글자만 넘기면 어느 줄이 제목인지 알 방법이 없다. 포스터는 제목을 크게 쓰므로
 * **글자 높이**가 제목을 찾는 가장 좋은 단서다. 그래서 줄마다 높이를 같이 들고 다닌다.
 *
 * 사용자가 직접 붙여 넣은 텍스트에는 이런 정보가 없어서 [ofPlainText] 로 만든다.
 */
data class RecognizedText(
    val lines: List<TextLine>,
    val sourceTexts: List<String> = emptyList(),
    val tableCells: List<TextCell> = emptyList(),
    val dateRangeLinks: List<DateRangeLink> = emptyList(),
    /** 분석 단계의 관계 제안. OCR 문자열/줄 순서와 기간 끝점을 바꾸지 않는다. */
    val scheduleLabelLinks: List<ScheduleLabelLink> = emptyList(),
) {

    /** 모델에 넘기거나 화면에 보여 줄 원문 */
    val text: String get() = lines.joinToString("\n") { it.text }

    val isEmpty: Boolean get() = lines.isEmpty()

    /**
     * 가장 큰 글자 높이 대비 얼마나 큰지로 각 줄에 점수를 매긴다. 0.0 ~ 1.0.
     * 사진 크기나 해상도가 달라도 비교할 수 있게 상대값으로 둔다.
     */
    fun relativeSize(line: TextLine): Float {
        val tallest = lines.maxOfOrNull { it.height } ?: return 0f
        if (tallest <= 0) return 0f
        return line.height.toFloat() / tallest
    }

    companion object {
        /** 글자 크기를 모르는 경우 (텍스트 직접 입력) */
        fun ofPlainText(text: String): RecognizedText = RecognizedText(
            text.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .map { TextLine(text = it, height = 0, top = 0) }
        )
    }
}

/** 두 날짜 사이 픽셀에서 확인한 연결선. 문자열의 가까운 배치만으로 기간을 추정하지 않는다. */
data class DateRangeLink(val startLeft:Int,val startTop:Int,val endLeft:Int,val endTop:Int)

/** 원문에 실제 존재하는 날짜 줄과 표제 줄의 위치. 분석 시 유일하게 식별될 때만 사용한다. */
data class ScheduleLabelLink(val dateLeft:Int,val dateTop:Int,val labelLeft:Int,val labelTop:Int)

/** 픽셀에서 확인한 닫힌 표 셀. 인식된 문자열/날짜를 새로 만들어 넣지 않는다. */
data class TextCell(val left: Int,val top: Int,val width: Int,val height: Int) {
    fun contains(line: TextLine): Boolean = line.width>0 && line.height>0 &&
        line.left+line.width/2 in left until left+width && line.top+line.height/2 in top until top+height
}

/**
 * @param height     글자 높이(픽셀). 클수록 포스터에서 크게 쓰인 글자다. 0 이면 모름
 * @param top        위에서부터의 위치(픽셀). 같은 크기면 위에 있는 쪽이 제목일 가능성이 높다
 * @param confidence 0.0 ~ 1.0. ML Kit 이 이 줄을 얼마나 확신하는지. 모르면 0
 */
data class TextLine(
    val text: String,
    val height: Int,
    val top: Int,
    val confidence: Float = 0f,
    val left: Int = 0,
    val width: Int = 0,
    val blockId: Int = -1,
    val alternatives: List<String> = emptyList(),
    val requiresReview: Boolean = false,
    val numericReading: String? = null,
    val numericConfidence: Float = 0f,
)
