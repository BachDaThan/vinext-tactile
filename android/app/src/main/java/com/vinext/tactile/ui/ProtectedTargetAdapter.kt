package com.vinext.tactile.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.vinext.tactile.R
import com.vinext.tactile.gate.ProtectedTarget

class ProtectedTargetAdapter(
    private val open: (ProtectedTarget) -> Unit,
    private val pin: (ProtectedTarget) -> Unit,
    private val remove: (ProtectedTarget) -> Unit,
) : ListAdapter<ProtectedTarget, ProtectedTargetAdapter.Holder>(object : DiffUtil.ItemCallback<ProtectedTarget>() {
    override fun areItemsTheSame(old: ProtectedTarget, new: ProtectedTarget) = old.id == new.id
    override fun areContentsTheSame(old: ProtectedTarget, new: ProtectedTarget) = old == new
}) {
    class Holder(view: View) : RecyclerView.ViewHolder(view)
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.item_protected_target, parent, false))
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        holder.itemView.apply {
            findViewById<TextView>(R.id.target_name).text = item.name
            findViewById<TextView>(R.id.target_detail).text = item.value +
                if (item.type == ProtectedTarget.WEB) "\n${item.browserPackage.ifEmpty { "Trình duyệt mặc định" }}" else ""
            findViewById<View>(R.id.open_target).setOnClickListener { open(item) }
            findViewById<View>(R.id.pin_target).setOnClickListener { pin(item) }
            findViewById<View>(R.id.remove_target).setOnClickListener { remove(item) }
        }
    }
}
