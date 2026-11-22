package com.moa.schedulehub

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.moa.schedulehub.core.model.ScheduleEvent
import com.moa.schedulehub.databinding.ItemActivityScheduleBinding
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class ActivityScheduleAdapter(
    private val onClick: (ScheduleEvent) -> Unit
) : RecyclerView.Adapter<ActivityScheduleAdapter.ViewHolder>() {
    private var list = listOf<ScheduleEvent>()
    inner class ViewHolder(
        val binding: ItemActivityScheduleBinding
    ) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int
    ): ViewHolder {
        val binding = ItemActivityScheduleBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    // position에 해당하는 일정 데이터를 화면에 출력
    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int
    ) {
        val item = list[position]
        val binding = holder.binding

        binding.textTitle.text = item.title
        binding.textDate.text = item.rangeText()

        val color = Color.parseColor("#78B3DC")

        // 일정 완료 여부에 따라 타임라인 점 채움정도 변경(완료 : 채운 원, 미완료: 빈 원)
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(
                if (item.completedAt != null) color
                else Color.WHITE
            )
            setStroke(2, color)
        }
        binding.viewDot.background = dot
        binding.viewLine.visibility =
            if (position == list.lastIndex) {
                View.INVISIBLE
            } else {
                View.VISIBLE
            }

        // 일정 시작 날짜를 기준으로 D-day 계산
        val start = item.startAt

        if (start != null) {
            val days = ChronoUnit.DAYS.between(
                LocalDate.now(),
                start.toLocalDate()
            )

            val dDay = when {
                days > 0 -> "D-$days"
                days == 0L -> "D-DAY"
                else -> "D+${-days}"
            }

            binding.textDday.text = dDay
            binding.textDday.visibility = View.VISIBLE

            // 남은 날짜에 따라 D-day 배지 색상 변경
            val backgroundColor: String
            val textColor: String

            when {
                days in 0L..5L -> {
                    backgroundColor = "#FCE8E8"
                    textColor = "#D35B5B"
                }
                days > 5 -> {
                    backgroundColor = "#FFF6DB"
                    textColor = "#B59635"
                }
                else -> {
                    backgroundColor = "#EEEEEE"
                    textColor = "#888888"
                }
            }

            binding.textDday.background =
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius =
                        12f * binding.root.resources.displayMetrics.density
                    setColor(Color.parseColor(backgroundColor))
                }

            binding.textDday.setTextColor(
                Color.parseColor(textColor)
            )

        } else {
            // 시작 날짜가 없으면 D-day x
            binding.textDday.text = ""
            binding.textDday.visibility = View.GONE
        }

        // 일정 클릭 시 선택한 일정 정보 전달
        binding.root.setOnClickListener {
            onClick(item)
        }
    }

    override fun getItemCount(): Int = list.size
    fun update(items: List<ScheduleEvent>) {
        list = items
        notifyDataSetChanged()     // 일정 목록 갱신
    }
}
