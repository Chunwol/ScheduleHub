package com.moa.schedulehub.feature.schedule

import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.ImageStore
import com.moa.schedulehub.core.llm.LlmModelManager

/**
 * 이 모듈이 앱에서 받아 쓰는 것들.
 *
 * [com.moa.schedulehub.feature.capture.CaptureEntryPoint] 와 같은 방식이다.
 * Application 이 구현하고, 화면에서는 `application as ScheduleEntryPoint` 로 꺼낸다.
 */
interface ScheduleEntryPoint {
    val eventRepository: EventRepository
    val imageStore: ImageStore
    val modelManager: LlmModelManager

    /** 사용자가 사진을 고르는 동안 모델을 미리 올려 둔다 */
    fun warmUpModel()
}
