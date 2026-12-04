package com.moa.schedulehub

import android.graphics.Color
import android.graphics.Paint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.moa.schedulehub.core.model.Category
import com.moa.schedulehub.core.model.EventPhase
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.phase
import com.moa.schedulehub.databinding.ItemScheduleBinding
import java.time.LocalDateTime

class ScheduleAdapter(
    private val onItemClick: (ScheduleEvent) -> Unit,
) : RecyclerView.Adapter<ScheduleAdapter.ItemViewHolder>() {

    var onItemLongClick: (ScheduleEvent) -> Unit = {}
    var onToggleDone: (ScheduleEvent) -> Unit = {}
    private var items: List<ScheduleEvent> = emptyList()
    private var now: LocalDateTime = LocalDateTime.now()

    fun submitList(newItems: List<ScheduleEvent>, now: LocalDateTime) {
        items = newItems
        this.now = now
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ItemViewHolder(
        ItemScheduleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
    )

    override fun onBindViewHolder(holder: ItemViewHolder, position: Int) {
        val item = items[position]
        val showDate = position == 0 || items[position - 1].dateText() != item.dateText()
        holder.bind(item, showDate)
    }

    override fun getItemCount() = items.size

    inner class ItemViewHolder(private val binding: ItemScheduleBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: ScheduleEvent, showDate: Boolean) = with(binding) {
            textDateHeader.text = item.dateText()
            textDateHeader.visibility = if (showDate) View.VISIBLE else View.GONE
            textDate.text = item.rangeText()
            textTitle.text = item.title
            // 어느 활동의 일정인지 제목 위에 보여 준다. 활동 없는 일정이면 숨긴다
            textActivity.text = "활동 · " + item.activityTitle.orEmpty()
            textActivity.visibility = if (item.activityTitle.isNullOrBlank()) View.GONE else View.VISIBLE
            textPlace.text = item.place.orEmpty()
            textPlace.visibility = if (item.place.isNullOrBlank()) View.GONE else View.VISIBLE
            textCategory.text = item.category.label

            val phase = item.phase(now)
            textStatus.showPhase(phase)
            val done = phase == EventPhase.DONE
            textTitle.paintFlags = if (done) textTitle.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            else textTitle.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            textTitle.setTextColor(if (done) Color.rgb(154, 160, 168) else Color.rgb(34, 34, 34))
            imageCategory.alpha = if (done) 0.45f else 1f
            buttonDone.setImageResource(if (done) R.drawable.check_done else R.drawable.bg_check_empty)
            buttonDone.contentDescription = if (done) "완료 되돌리기" else "완료로 옮기기"
            buttonDone.setOnClickListener { onToggleDone(item) }
            imageCategory.setImageResource(
                when (item.category) {
                    Category.CONTEST -> R.drawable.cat_idea
                    Category.COMPETITION -> R.drawable.cat_contest
                    Category.EMPLOYMENT -> R.drawable.cat_job
                    Category.SCHOOL -> R.drawable.cat_school
                    Category.CLUB -> R.drawable.cat_club
                    Category.ETC -> R.drawable.cat_other
                }
            )
            root.setOnClickListener { onItemClick(item) }
            root.setOnLongClickListener { onItemLongClick(item); true }
        }
    }
}
