package com.moa.schedulehub.feature.capture

import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.ImageStore
import com.moa.schedulehub.core.llm.EventExtractor
import com.moa.schedulehub.core.ocr.LinkFinder
import com.moa.schedulehub.core.ocr.TextRecognizer

/**
 * feature 모듈이 필요한 것들을 앱에서 받아오는 통로.
 *
 * DI 라이브러리 없이 Application 이 이 인터페이스를 구현하고,
 * feature 쪽에서 `applicationContext as CaptureEntryPoint` 로 꺼내 쓴다.
 * 나중에 Hilt 를 넣게 되면 이 파일만 걷어내면 된다.
 */
interface CaptureEntryPoint {
    val eventRepository: EventRepository
    val imageStore: ImageStore
    val textRecognizer: TextRecognizer

    /** 포스터의 QR·주소를 찾아 준다 */
    val linkFinder: LinkFinder

    /** 바로 답하는 쪽. 화면을 먼저 채우는 데 쓴다 */
    val quickExtractor: EventExtractor

    /** 느리지만 잘 뽑는 쪽. 뒤에서 돌려 결과가 오면 덮어 준다 */
    val smartExtractor: EventExtractor
}
