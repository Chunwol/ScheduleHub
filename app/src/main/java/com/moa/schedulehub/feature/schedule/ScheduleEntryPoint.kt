package com.moa.schedulehub.feature.schedule

import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.ImageStore
import com.moa.schedulehub.core.llm.LlmModelManager

interface ScheduleEntryPoint {
    val eventRepository: EventRepository
    val imageStore: ImageStore
    val modelManager: LlmModelManager

    fun warmUpModel()
}
