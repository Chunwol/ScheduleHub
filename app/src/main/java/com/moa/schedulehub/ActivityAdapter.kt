package com.moa.schedulehub

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.moa.schedulehub.core.model.ActivitySummary
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.phase
import com.moa.schedulehub.databinding.ItemActivityBinding
import java.time.format.DateTimeFormatter
import java.util.Locale

class ActivityAdapter(
    private val onClick: (ActivitySummary) -> Unit
) : RecyclerView.Adapter<ActivityAdapter.ViewHolder>() {
    var onLongClick: (ActivitySummary) -> Unit = {}
    private var list = listOf<ActivitySummary>()
    private var events = listOf<ScheduleEvent>()
    private val dateTimeFormat = DateTimeFormatter.ofPattern(
        "M.d(E) HH:mm",
        Locale.KOREAN
    )
    private val dateFormat = DateTimeFormatter.ofPattern(
        "M.d(E)",
        Locale.KOREAN
    )
     // 각 활동 카드의 View를 보관
    inner class ViewHolder(
        val binding: ItemActivityBinding
    ) : RecyclerView.ViewHolder(binding.root)
    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int
    ): ViewHolder {
        val binding = ItemActivityBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }
    // position에 해당하는 활동 데이터를 카드에 출력
    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int
    ) {
        val item = list[position]
        val binding = holder.binding

        binding.textCategory.text = item.activity.category.label
        binding.textTitle.text = item.activity.title
        binding.textInfo.text =
            "일정 ${item.eventCount}개 · 자료 ${item.sourceCount}개"

        //활동 카테고리에 따라 배지 색상을 지정(GradientDrawable로 둥근 배경 생성, Color.parseColor()로 문자열 색상값을 변환)
        val (backgroundColor, textColor) =
            when (item.activity.category.label) {
                "학교생활" -> "#C9D8ED" to "#405D86"
                "공모전" -> "#F8EDB4" to "#8A7828"
                "대회" -> "#FCE1C5" to "#99672F"
                "취업" -> "#CDEEDC" to "#3C8160"
                "동아리" -> "#E7DAFA" to "#805EB0"
                else -> "#E8EAED" to "#666666"
            }

        val density = binding.root.resources.displayMetrics.density

        binding.textCategory.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20 * density
            setColor(Color.parseColor(backgroundColor))
        }

        binding.textCategory.setTextColor(
            Color.parseColor(textColor)
        )
        //현재 활동에 연결된 일정만 가져온다.
         val activityEvents = events.filter {
            it.activityId == item.activity.id &&
                    it.startAt != null
        }
        //minByOrNull(): 아직 끝나지 않은 일정(진행 중·예정) 중 가장 빠른 일정
        //maxByOrNull(): 그런 일정이 없다면 가장 최근 일정
        val upcoming = activityEvents
            .filter { !it.phase().isFinished }
            .minByOrNull { it.startAt!! }
        val nextEvent = upcoming ?: activityEvents.maxByOrNull { it.startAt!! }

        // 대표 일정이 있으면 날짜와 제목을 표시하고, 없으면 숨긴다. 긴 제목이 날짜를 밀어내지 않게 날짜를 앞에 둔다.
        // 시간을 모르는 일정에는 00:00을 붙이지 않고, 이미 끝난 일정은 "지난 일정"으로 구분한다.
        if (nextEvent != null) {
            val start = nextEvent.startAt!!
            val whenText = start.format(if (nextEvent.timeSpecified) dateTimeFormat else dateFormat)
            val prefix = if (upcoming == null) "지난 일정 · " else ""
            binding.textNextSchedule.text = "$prefix$whenText · ${nextEvent.title}"

            binding.textNextSchedule.visibility = View.VISIBLE
        } else {
            binding.textNextSchedule.text = ""
            binding.textNextSchedule.visibility = View.GONE
        }

        // 활동 카드를 클릭하면 선택한 활동 정보 전달
        binding.root.setOnClickListener {
            onClick(item)
        }
        binding.root.setOnLongClickListener { onLongClick(item); true }
    }
    override fun getItemCount(): Int = list.size
    fun update(
        items: List<ActivitySummary>,
        scheduleEvents: List<ScheduleEvent>
    ) {
        list = items
        events = scheduleEvents
        notifyDataSetChanged()
    }
}
