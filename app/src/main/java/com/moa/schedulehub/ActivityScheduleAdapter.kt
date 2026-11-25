package com.moa.schedulehub

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.moa.schedulehub.core.model.EventPhase
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.core.model.dday
import com.moa.schedulehub.core.model.phase
import com.moa.schedulehub.databinding.ActivityScheduleOneBinding


class ActivityScheduleViewHolder(
    private val binding: ActivityScheduleOneBinding,
    private val onItemClick: (ScheduleEvent) -> Unit,
    private val onLongClick: (ScheduleEvent) -> Unit = {}
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(item: ScheduleEvent, position: Int, count: Int) {
        with(binding) {
            ScheduleOneTitle.text = item.title
            ScheduleOneDate.text = item.rangeText()
            ScheduleOneBox.setOnClickListener {
                onItemClick(item)
            }
            ScheduleOneBox.setOnLongClickListener { onLongClick(item); true }

            val days = item.dday()?.days
            if (item.phase().isFinished) {
                ScheduleOneDday.visibility = View.INVISIBLE
                ActivityDetailScheduleBefore.setImageResource(R.drawable.ac_schedule_after)
                // 끝난 일정도 비활성처럼 흐리게 하지 않고, 약간 옅은 글씨와 "종료/완료" 칩으로 구분한다
                ScheduleOneTitle.setTextColor(Color.parseColor("#555555"))
                ScheduleOneDate.setTextColor(Color.parseColor("#777777"))
                ScheduleOneTitle.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
            }
            else {
                ScheduleOneDday.visibility = if (days == null || days < 0) View.INVISIBLE else View.VISIBLE
                ActivityDetailScheduleBefore.setImageResource(R.drawable.ac_schedule_before)
                ScheduleOneTitle.setTextColor(Color.BLACK)
                ScheduleOneDate.setTextColor(Color.BLACK)
                ScheduleOneTitle.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ac_sc_one_arrow, 0)
            }

            ScheduleOneDday.text = when {
                days == 0L -> "D-day"
                days != null && days > 0 -> "D-$days"
                else -> ""
            }
            when {
                days == 0L -> {
                    ScheduleOneDday.setBackgroundResource(R.drawable.ac_bg_status_day)
                    ScheduleOneDday.setTextColor(root.context.getColor(R.color.completed_text))
                }
                days != null && days in 1L..3L -> {
                    ScheduleOneDday.setBackgroundResource(R.drawable.ac_bg_status_soon)
                    ScheduleOneDday.setTextColor(root.context.getColor(R.color.coming_text))
                }
                else -> {
                    ScheduleOneDday.setBackgroundResource(R.drawable.ac_bg_status_long)
                    ScheduleOneDday.setTextColor(root.context.getColor(R.color.activity_day_text))
                }
            }

            if (item.phase().isFinished) {
                // 앱 전체와 같은 상태 칩(종료/완료) 색을 쓴다
                ScheduleOneDday.visibility = View.VISIBLE
                ScheduleOneDday.setBackgroundResource(R.drawable.bg_status_chip)
                ScheduleOneDday.showPhase(item.phase())
            }

            ActivityLine.visibility =
                if (position == 0)
                    View.INVISIBLE
                else
                    View.VISIBLE

            ActivityLineTop.visibility =
                if (position == 0)
                    View.INVISIBLE
                else
                    View.VISIBLE

            ActivityLineBottom.visibility =
                if (position == count - 1)
                    View.INVISIBLE
                else
                    View.VISIBLE
        }
    }
}

class ActivityScheduleAdapter(
    private val onItemClick: (ScheduleEvent) -> Unit
) : RecyclerView.Adapter<ActivityScheduleViewHolder>() {

    var onLongClick: (ScheduleEvent) -> Unit = {}
    private var items: MutableList<ScheduleEvent> = mutableListOf()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ActivityScheduleViewHolder {
        val binding = ActivityScheduleOneBinding.inflate(
            LayoutInflater.from(parent.context), parent, false)
        val viewholder = ActivityScheduleViewHolder(binding, onItemClick) { onLongClick(it) }

        return viewholder
    }

    override fun onBindViewHolder(holder: ActivityScheduleViewHolder, position: Int) {
        holder.bind(items[position], position, items.size)
    }

    override fun getItemCount(): Int = items.size

    fun update(newItems: List<ScheduleEvent>) {
        items = newItems.toMutableList()
        notifyDataSetChanged()
    }
}
