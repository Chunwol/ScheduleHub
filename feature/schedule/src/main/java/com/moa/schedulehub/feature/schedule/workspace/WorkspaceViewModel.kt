package com.moa.schedulehub.feature.schedule.workspace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moa.schedulehub.core.data.EventRepository
import com.moa.schedulehub.core.data.WorkspaceRepository
import com.moa.schedulehub.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

/** 캘린더/활동 화면은 이 상태를 읽고 아래 이벤트만 호출한다. */
data class WorkspaceState(
    val workspace: Workspace = Workspace(),
    /** 저장소를 한 번이라도 읽었는지. 아직 안 읽은 것과 지워져서 없는 것을 구분한다 */
    val loaded: Boolean = false,
    val month: YearMonth = YearMonth.now(),
    val selectedDate: LocalDate = LocalDate.now(),
    val query: String = "",
    val includeArchived: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val lastSavedActivityId: Long? = null,
    val category: Category? = null,
    val eventFilter: EventFilter = EventFilter.OPEN,
    val activityFilter: ActivityStatus? = ActivityStatus.ACTIVE,
    val now: LocalDateTime = LocalDateTime.now(),
) {
    private val matchingEvents: List<ScheduleEvent> get() = workspace.events.filter { event ->
        (category == null || event.category == category) &&
            (query.isBlank() || listOf(event.title, event.activityTitle, event.place, event.memo, event.sourceText)
                .any { it?.contains(query.trim(), ignoreCase = true) == true })
    }
    val calendarEvents get() = matchingEvents.filter { includeArchived || it.isVisible }
    val cells get() = MonthGrid.of(month)
    val eventsByDate get() = MonthGrid.groupByDate(calendarEvents)
    val selectedEvents get() = eventsByDate[selectedDate].orEmpty().sortedBy { it.startAt }
    val listEvents get() = matchingEvents.filter {
        val phase = it.phase(now)
        (it.isVisible || phase.isFinished) && eventFilter.matches(phase)
    }.let { if (eventFilter == EventFilter.DONE) it.sortedByDescending { e -> e.startAt } else it.sortedBy { e -> e.startAt } }
    val dayGroups get() = groupByStartDay(listEvents, newestFirst = eventFilter == EventFilter.DONE)
    val activityCards get() = workspace.activitySummaries(activityFilter, category, query, now)
    val activities get() = activityCards.map { it.activity }
    val stats get() = workspace.monthStats(month, now)

    fun activityDetail(id: Long) = workspace.activityDetail(id)
}

private fun checked(event: ScheduleEvent): ScheduleEvent {
    val validation = EventRules.validate(event)
    if (validation is EventValidation.Invalid) {
        throw IllegalArgumentException(validation.message)
    }
    return event.copy(title = event.title.trim(), reminders = ReminderOptions.normalize(event.reminders))
}

class WorkspaceViewModel(
    private val repository: WorkspaceRepository,
    private val events: EventRepository,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {
    private val mutable = MutableStateFlow(WorkspaceState(month = YearMonth.from(today()), selectedDate = today(), now = currentTime()))
    val state: StateFlow<WorkspaceState> = mutable.asStateFlow()
    private val writes = Mutex()

    init {
        viewModelScope.launch {
            repository.observe().catch { error -> mutable.update { it.copy(error = error.message ?: "일정을 읽지 못했어요") } }
                .collect { workspace -> mutable.update { it.copy(workspace = workspace, loaded = true) } }
        }
    }

    fun selectDate(date: LocalDate) = mutable.update { it.copy(selectedDate = date, month = YearMonth.from(date)) }
    fun moveMonth(offset: Long) = mutable.update {
        val month = it.month.plusMonths(offset)
        it.copy(month = month, selectedDate = if (YearMonth.from(today()) == month) today() else month.atDay(1))
    }
    fun goToday() = selectDate(today())
    fun search(query: String) = mutable.update { it.copy(query = query) }
    fun showArchived(show: Boolean) = mutable.update {
        it.copy(includeArchived = show, activityFilter = if (show) null else ActivityStatus.ACTIVE)
    }
    fun filterCategory(category: Category?) = mutable.update { it.copy(category = category) }
    fun filterEvents(filter: EventFilter) = mutable.update { it.copy(eventFilter = filter) }
    fun filterActivities(status: ActivityStatus?) = mutable.update { it.copy(activityFilter = status) }

    /** 화면을 다시 열거나 시각이 바뀌면 호출한다. 직접 고른 날짜는 유지한다. */
    fun refreshTime(now: LocalDateTime = currentTime()) = mutable.update {
        val followingToday = it.selectedDate == it.now.toLocalDate()
        it.copy(now = now,
            selectedDate = if (followingToday) now.toLocalDate() else it.selectedDate,
            month = if (followingToday) YearMonth.from(now) else it.month)
    }
    private fun currentTime() = today().atTime(LocalTime.now())
    fun clearError() = mutable.update { it.copy(error = null) }

    /** 활동을 저장하고, 함께 고른 자료(사진·파일)를 그 활동에 붙인다 */
    fun saveActivity(activity: ActivityFolder, sources: List<ActivitySource> = emptyList()) = write {
        require(activity.title.isNotBlank()) { "활동 이름을 입력해 주세요" }
        val id = repository.saveActivity(activity.copy(title = activity.title.trim()))
        sources.forEach { repository.saveImport(activity.copy(id = id), it, emptyList()) }
        mutable.update { it.copy(lastSavedActivityId = id) }
    }
    /** 이미 있는 활동에 자료(사진·파일)를 붙인다. 일정은 만들지 않는다 */
    fun addSources(activityId: Long, sources: List<ActivitySource>) = write {
        val folder = requireNotNull(repository.snapshot().activities.firstOrNull { it.id == activityId }) { "활동을 찾을 수 없습니다" }
        sources.forEach { repository.saveImport(folder, it, emptyList()) }
    }
    fun setActivityStatus(id: Long, status: ActivityStatus) = write {
        require(repository.snapshot().activities.any { it.id == id }) { "활동을 찾을 수 없습니다" }
        repository.setStatus(id, status)
    }
    fun saveEvent(event: ScheduleEvent) = write {
        events.save(checked(event))
    }
    fun setEventStatus(id: Long, status: EventStatus) = write {
        val event = requireNotNull(events.find(id)) { "일정을 찾을 수 없습니다" }
        events.save(event.withStatus(status))
    }
    fun deleteEvent(id: Long) = write {
        // 연결된 원문/첨부는 남긴다. 고아 파일만 Application에서 정리한다.
        events.delete(id)
    }
    fun deleteActivity(id: Long) = write { repository.deleteActivity(id) }

    fun setReminders(id: Long, minutesBefore: List<Int>) = write {
        val event = requireNotNull(events.find(id)) { "일정을 찾을 수 없습니다" }
        events.save(event.copy(reminders = ReminderOptions.normalize(minutesBefore)))
    }

    /** 결과는 성공하면 null, 실패하면 오류 문구. 화면이 state.error 를 먼저 지워도 성공으로 오해하지 않게 직접 돌려준다 */
    private fun write(action: suspend () -> Unit): Deferred<String?> = viewModelScope.async {
        writes.withLock {
            mutable.update { it.copy(saving = true, error = null) }
            try { action(); null }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val message = error.message ?: "저장하지 못했어요"
                mutable.update { it.copy(error = message) }
                message
            }
            finally { mutable.update { it.copy(saving = false) } }
        }
    }
}
