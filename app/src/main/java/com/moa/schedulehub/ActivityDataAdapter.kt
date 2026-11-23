package com.moa.schedulehub

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.moa.schedulehub.core.model.ActivitySource
import com.moa.schedulehub.databinding.ActivityDataOneBinding

class ActivityDataViewHolder(
    private val binding: ActivityDataOneBinding,
    private val onItemClick: (ActivitySource) -> Unit
) : RecyclerView.ViewHolder(binding.root) {
    fun bind(item: ActivitySource) {
        with(binding) { ActivityMaterialName.text = item.title
            root.setOnClickListener {
                onItemClick(item)
            }
        }
    }
}

class ActivityDataAdapter(
    private val onItemClick: (ActivitySource) -> Unit
) : RecyclerView.Adapter<ActivityDataViewHolder>() {

    private var items: MutableList<ActivitySource> = mutableListOf()

    override fun onCreateViewHolder(
        parent: ViewGroup, viewType: Int
    ): ActivityDataViewHolder {
        val binding = ActivityDataOneBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ActivityDataViewHolder(binding, onItemClick)
    }

    override fun onBindViewHolder(holder: ActivityDataViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    fun submitList(newItems: List<ActivitySource>) {
        items = newItems.toMutableList()
        notifyDataSetChanged()
    }
}
