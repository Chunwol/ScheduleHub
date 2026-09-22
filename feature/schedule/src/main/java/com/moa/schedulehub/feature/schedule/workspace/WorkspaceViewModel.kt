package com.moa.schedulehub.feature.schedule.workspace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.WorkspaceRepository
import com.moa.schedulehub.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.YearMonth

/** 캘린더/활동 화면은 이 상태를 읽고 아래 이벤트만 호출한다. */
data class WorkspaceState(
    val workspace: Workspace = Workspace(),
    val month: YearMonth = YearMonth.now(),
    val selectedDate: LocalDate = LocalDate.now(),
    val query: String = "",
    val includeArchived: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val lastSavedActivityId: Long? = null,
) {
    val calendarEvents: List<ScheduleEvent> get() = workspace.events.filter { event ->
        (includeArchived || event.isVisible) &&
            (query.isBlank() || listOf(event.title, event.activityTitle, event.place, event.memo, event.sourceText)
                .any { it?.contains(query.trim(), ignoreCase = true) == true })
    }
    val cells get() = MonthGrid.of(month)
    val eventsByDate get() = MonthGrid.groupByDate(calendarEvents)
    val selectedEvents get() = eventsByDate[selectedDate].orEmpty().sortedBy { it.startAt }
    val activities get() = workspace.activities.filter {
        (includeArchived || it.status == ActivityStatus.ACTIVE) &&
            (query.isBlank() || it.title.contains(query.trim(), ignoreCase = true))
    }
}

class WorkspaceViewModel(
    private val repository: WorkspaceRepository,
    private val events: EventRepository,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {
    private val mutable = MutableStateFlow(WorkspaceState(month = YearMonth.from(today()), selectedDate = today()))
    val state: StateFlow<WorkspaceState> = mutable.asStateFlow()
    private val writes = Mutex()

    init {
        viewModelScope.launch {
            repository.observe().catch { error -> mutable.update { it.copy(error = error.message ?: "일정을 읽지 못했어요") } }
                .collect { workspace -> mutable.update { it.copy(workspace = workspace) } }
        }
    }

    fun selectDate(date: LocalDate) = mutable.update { it.copy(selectedDate = date, month = YearMonth.from(date)) }
    fun moveMonth(offset: Long) = mutable.update {
        val month = it.month.plusMonths(offset)
        it.copy(month = month, selectedDate = if (YearMonth.from(today()) == month) today() else month.atDay(1))
    }
    fun goToday() = selectDate(today())
    fun search(query: String) = mutable.update { it.copy(query = query) }
    fun showArchived(show: Boolean) = mutable.update { it.copy(includeArchived = show) }
    fun clearError() = mutable.update { it.copy(error = null) }

    fun saveActivity(activity: ActivityFolder) = write {
        require(activity.title.isNotBlank()) { "활동 이름을 입력해 주세요" }
        val id = repository.saveActivity(activity.copy(title = activity.title.trim()))
        mutable.update { it.copy(lastSavedActivityId = id) }
    }
    fun setActivityStatus(id: Long, status: ActivityStatus) = write {
        require(repository.snapshot().activities.any { it.id == id }) { "활동을 찾을 수 없습니다" }
        repository.setStatus(id, status)
    }
    fun saveEvent(event: ScheduleEvent) = write {
        require(event.title.isNotBlank()) { "일정 이름을 입력해 주세요" }
        val start = event.startAt
        val end = event.endAt
        require(end == null || (start != null && !end.isBefore(start))) { "종료 일시를 확인해 주세요" }
        events.save(event.copy(title = event.title.trim()))
    }
    fun setEventStatus(id: Long, status: EventStatus) = write {
        val event = requireNotNull(events.find(id)) { "일정을 찾을 수 없습니다" }
        events.save(event.copy(status = status))
    }
    fun deleteEvent(id: Long) = write {
        // 연결된 원문/첨부는 남긴다. 고아 파일만 Application에서 정리한다.
        events.delete(id)
    }

    private fun write(action: suspend () -> Unit) = viewModelScope.launch {
        writes.withLock {
            mutable.update { it.copy(saving = true, error = null) }
            try { action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { mutable.update { it.copy(error = error.message ?: "저장하지 못했어요") } }
            finally { mutable.update { it.copy(saving = false) } }
        }
    }
}
