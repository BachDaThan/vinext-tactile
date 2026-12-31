package com.vinext.tactile.ui

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.vinext.tactile.R
import com.vinext.tactile.core.InstalledAppCatalog
import com.vinext.tactile.core.InstalledAppItem

/**
 * Material 3 app picker dialog with instant Vietnamese diacritic-insensitive fold() search.
 */
object AppPickerDialog {

    fun show(
        context: Context,
        currentlySelected: Set<String>,
        onSaved: (Set<String>) -> Unit,
    ): androidx.appcompat.app.AlertDialog {
        val allApps = InstalledAppCatalog.loadLaunchableApps(context)
        val workingSelection = currentlySelected.toMutableSet()

        val view = LayoutInflater.from(context).inflate(R.layout.dialog_app_picker, null)
        val etSearch = view.findViewById<TextInputEditText>(R.id.et_search_apps)
        val tvCount = view.findViewById<TextView>(R.id.tv_picker_count)
        val rv = view.findViewById<RecyclerView>(R.id.rv_picker_apps)

        val adapter = PickerAdapter(allApps, workingSelection)
        rv.layoutManager = LinearLayoutManager(context)
        rv.adapter = adapter
        tvCount.text = "Hiển thị ${allApps.size} ứng dụng"

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val filtered = InstalledAppCatalog.filter(allApps, s?.toString().orEmpty())
                adapter.submitList(filtered)
                tvCount.text = "Tìm thấy ${filtered.size}/${allApps.size} ứng dụng"
            }
        })

        return MaterialAlertDialogBuilder(context)
            .setView(view)
            .setPositiveButton("Lưu danh sách") { _, _ ->
                onSaved(workingSelection.toSet())
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private class PickerAdapter(
        private var items: List<InstalledAppItem>,
        private val selected: MutableSet<String>,
    ) : RecyclerView.Adapter<PickerAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val icon: ImageView = v.findViewById(R.id.iv_picker_icon)
            val label: TextView = v.findViewById(R.id.tv_picker_label)
            val pkg: TextView = v.findViewById(R.id.tv_picker_pkg)
            val cb: CheckBox = v.findViewById(R.id.cb_picker_selected)
        }

        fun submitList(newItems: List<InstalledAppItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_picker_app, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.label.text = item.label
            holder.pkg.text = item.packageName
            if (item.icon != null) {
                holder.icon.setImageDrawable(item.icon)
            } else {
                holder.icon.setImageResource(R.drawable.ic_discharge)
            }
            holder.cb.setOnCheckedChangeListener(null)
            holder.cb.isChecked = selected.contains(item.packageName)
            holder.itemView.setOnClickListener {
                holder.cb.isChecked = !holder.cb.isChecked
            }
            holder.cb.setOnCheckedChangeListener { _, checked ->
                if (checked) selected.add(item.packageName) else selected.remove(item.packageName)
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
