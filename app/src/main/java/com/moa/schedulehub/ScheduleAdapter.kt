package com.moa.schedulehub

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

    private var items: List<ScheduleEvent> = emptyList()
    private var now: LocalDateTime = LocalDateTime.now()

    /** 정렬은 WorkspaceViewModel 이 이미 해 준다 */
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
            textDate.text = item.dateText()
            textTitle.text = item.title
            textCategory.text = item.category.label

            val phase = item.phase(now)
            textStatus.text = when (phase) {
                EventPhase.UPCOMING, EventPhase.URGENT -> "예정"
                EventPhase.ONGOING -> "진행중"
                EventPhase.DONE -> if (item.completedAt != null) "완료" else "종료"
            }
            textStatus.setTextColor(
                root.context.getColor(
                    when (phase) {
                        EventPhase.UPCOMING -> R.color.state_upcoming
                        EventPhase.URGENT -> R.color.state_upcoming
                        EventPhase.ONGOING -> R.color.state_ongoing
                        EventPhase.DONE -> R.color.state_completed
                    }
                )
            )
            imageCategory.setImageResource(
                when (item.category) {
                    Category.CONTEST, Category.COMPETITION -> R.drawable.cat_contest
                    Category.EMPLOYMENT -> R.drawable.cat_job
                    Category.SCHOOL -> R.drawable.cat_school
                    Category.CLUB -> R.drawable.cat_club
                    Category.ETC -> R.drawable.cat_other
                }
            )
            root.setOnClickListener { onItemClick(item) }
        }
    }
}
