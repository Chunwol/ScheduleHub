package com.moa.schedulehub.feature.capture

import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.ImageStore
import com.moa.schedulehub.core.llm.EventExtractor
import com.moa.schedulehub.core.ocr.LinkFinder
import com.moa.schedulehub.core.ocr.TextRecognizer

interface CaptureEntryPoint {
    val eventRepository: EventRepository
    val imageStore: ImageStore
    val textRecognizer: TextRecognizer

    val linkFinder: LinkFinder

    val quickExtractor: EventExtractor

    val smartExtractor: EventExtractor
}
