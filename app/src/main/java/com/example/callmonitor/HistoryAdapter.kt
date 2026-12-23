package com.example.callmonitor

import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.callmonitor.data.CallHistoryEntry
import com.example.callmonitor.data.HistoryStatus
import com.example.callmonitor.databinding.ItemCallHistoryBinding
import java.util.Date

class HistoryAdapter : ListAdapter<CallHistoryEntry, HistoryAdapter.ViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemCallHistoryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class ViewHolder(
        private val binding: ItemCallHistoryBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: CallHistoryEntry) {
            val context = binding.root.context
            binding.tvHistoryName.text = entry.displayName
            binding.tvHistoryNumber.text = entry.phoneNumber
            binding.tvHistoryTime.text = DateFormat.getTimeFormat(context).format(Date(entry.timestampMillis))

            binding.tvHistorySubtitle.text = entry.subtitle
            binding.tvHistorySubtitle.isVisible = !entry.subtitle.isNullOrBlank()

            val (badgeTextRes, textColorRes, bgColorRes) = when (entry.status) {
                HistoryStatus.KNOWN -> Triple(
                    R.string.badge_existing,
                    R.color.status_known,
                    R.color.status_known_bg
                )
                HistoryStatus.NEW -> Triple(
                    R.string.badge_new,
                    R.color.status_new,
                    R.color.status_new_bg
                )
                HistoryStatus.ERROR -> Triple(
                    R.string.badge_error,
                    R.color.status_error,
                    R.color.status_error_bg
                )
            }

            binding.tvHistoryBadge.setText(badgeTextRes)
            binding.tvHistoryBadge.setTextColor(ContextCompat.getColor(context, textColorRes))
            binding.tvHistoryBadge.background?.mutate()?.setTint(ContextCompat.getColor(context, bgColorRes))
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<CallHistoryEntry>() {
            override fun areItemsTheSame(oldItem: CallHistoryEntry, newItem: CallHistoryEntry): Boolean {
                return oldItem.timestampMillis == newItem.timestampMillis &&
                    oldItem.phoneNumber == newItem.phoneNumber
            }

            override fun areContentsTheSame(oldItem: CallHistoryEntry, newItem: CallHistoryEntry): Boolean {
                return oldItem == newItem
            }
        }
    }
}
