package com.moa.schedulehub.core.model

data class RecognizedText(
    val lines: List<TextLine>,
    val sourceTexts: List<String> = emptyList(),
    val tableCells: List<TextCell> = emptyList(),
    val dateRangeLinks: List<DateRangeLink> = emptyList(),

    val scheduleLabelLinks: List<ScheduleLabelLink> = emptyList(),
) {

    val text: String get() = lines.joinToString("\n") { it.text }

    val isEmpty: Boolean get() = lines.isEmpty()

    fun relativeSize(line: TextLine): Float {
        val tallest = lines.maxOfOrNull { it.height } ?: return 0f
        if (tallest <= 0) return 0f
        return line.height.toFloat() / tallest
    }

    companion object {

        fun ofPlainText(text: String): RecognizedText = RecognizedText(
            text.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .map { TextLine(text = it, height = 0, top = 0) }
        )
    }
}

data class DateRangeLink(val startLeft:Int,val startTop:Int,val endLeft:Int,val endTop:Int)

data class ScheduleLabelLink(val dateLeft:Int,val dateTop:Int,val labelLeft:Int,val labelTop:Int)

data class TextCell(val left: Int,val top: Int,val width: Int,val height: Int) {
    fun contains(line: TextLine): Boolean = line.width>0 && line.height>0 &&
        line.left+line.width/2 in left until left+width && line.top+line.height/2 in top until top+height
}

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
