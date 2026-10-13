package com.moa.schedulehub.feature.schedule.detail

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.ImageStore
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.model.withStatus
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DetailViewModel(
    private val repository: EventRepository,
    private val imageStore: ImageStore,
    private val eventId: Long,
) : ViewModel() {

    sealed interface State {
        data object Loading : State
        data class Loaded(val event: ScheduleEvent) : State

        /** 지워졌거나 없는 일정 (알림을 늦게 눌렀을 때 등) */
        data object Missing : State
    }

    val state: StateFlow<State> = repository.observe(eventId)
        .map { event -> event?.let { State.Loaded(it) } ?: State.Missing }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), State.Loading)

    fun delete() {
        val event = (state.value as? State.Loaded)?.event ?: return
        viewModelScope.launch {
            repository.delete(event.id)
        }
    }

    fun toggleCompleted() {
        val event = (state.value as? State.Loaded)?.event ?: return
        val next = if (event.status == EventStatus.ACTIVE) EventStatus.COMPLETED else EventStatus.ACTIVE
        viewModelScope.launch { repository.save(event.withStatus(next)) }
    }

    class Factory(
        private val repository: EventRepository,
        private val imageStore: ImageStore,
        private val eventId: Long,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            DetailViewModel(repository, imageStore, eventId) as T
    }
}
