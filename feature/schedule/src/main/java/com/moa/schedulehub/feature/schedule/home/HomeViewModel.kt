package com.moa.schedulehub.feature.schedule.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.ImageStore
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventStatus
import com.moa.schedulehub.core.model.EventFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

class HomeViewModel(
    private val repository: EventRepository,
    private val imageStore: ImageStore,
    private val clock: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    private data class Ui(
        val mode: HomeState.Mode,
        val month: YearMonth,
        val selected: LocalDate,
        /** 마지막으로 확인한 오늘. 자정을 넘겼는지 알아보려고 들고 있는다 */
        val today: LocalDate,
        val query: String = "",
        val category: Category? = null,
        val status: EventStatus? = EventStatus.ACTIVE,
        val filter: EventFilter? = null,
        val now: LocalDateTime = today.atTime(LocalTime.now()),
    )

    private val ui = MutableStateFlow(
        clock().let { Ui(HomeState.Mode.CALENDAR, YearMonth.from(it), it, it) }
    )

    val state: StateFlow<HomeState> =
        combine(repository.observeAll(), ui) { events, u ->
            HomeState(
                events = events,
                mode = u.mode,
                month = u.month,
                selected = u.selected,
                today = u.today,
                query = u.query,
                category = u.category,
                status = u.status,
                filter = u.filter,
                now = u.now,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeState())

    fun setMode(mode: HomeState.Mode) = ui.update { it.copy(mode = mode) }

    fun setQuery(query: String) = ui.update { it.copy(query = query) }

    fun setCategory(category: Category?) = ui.update { it.copy(category = category) }

    fun setStatus(status: EventStatus?) = ui.update { it.copy(status = status, filter = null) }
    fun setFilter(filter: EventFilter) = ui.update { it.copy(filter = filter) }

    fun select(date: LocalDate) = ui.update {
        // 앞뒤 달의 흐린 날을 누르면 그 달로 넘어간다
        it.copy(selected = date, month = YearMonth.from(date))
    }

    fun moveMonth(offset: Long) = ui.update {
        val month = it.month.plusMonths(offset)
        // 넘긴 달에 오늘이 있으면 오늘을, 없으면 1일을 고른다
        val today = clock()
        val selected = if (YearMonth.from(today) == month) today else month.atDay(1)
        it.copy(month = month, selected = selected)
    }

    fun goToday() = select(clock())

    /**
     * 화면을 켜 둔 채 자정을 넘긴 경우를 위해 오늘을 다시 읽는다.
     *
     * 상태의 today 는 저장소가 값을 내보낼 때만 갱신된다. 밤새 앱을 열어 두면
     * 어제 날짜에 동그라미가 그려진 채로 남는다. 화면이 다시 보일 때마다 부른다.
     * 사용자가 다른 날을 골라 둔 상태였다면 그 선택은 건드리지 않는다.
     */
    fun refreshToday() = refreshTime()

    fun refreshTime(now: LocalDateTime = clock().atTime(LocalTime.now())) = ui.update {
        val today = now.toLocalDate()

        // 어제의 '오늘' 을 보고 있었다면 새 오늘로 같이 넘어간다.
        // 사용자가 일부러 다른 날을 눌러 둔 상태면 그 선택을 존중한다
        val wasFollowingToday = it.selected == it.today
        it.copy(
            today = today,
            now = now,
            selected = if (wasFollowingToday) today else it.selected,
            month = if (wasFollowingToday) YearMonth.from(today) else it.month,
        )
    }

    /** 원문을 공유하는 다른 일정이 있으므로 파일 정리는 Application의 참조 검사에 맡긴다. */
    fun delete(event: ScheduleEvent) {
        viewModelScope.launch {
            repository.delete(event.id)
        }
    }

    class Factory(
        private val repository: EventRepository,
        private val imageStore: ImageStore,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            HomeViewModel(repository, imageStore) as T
    }
}
