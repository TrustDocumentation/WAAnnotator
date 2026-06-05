package com.waannotator.ui.dashboard

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.waannotator.R
import com.waannotator.data.model.ChatAnnotation
import com.waannotator.data.model.QuickBadge
import com.waannotator.util.BadgeColorUtil
import com.waannotator.util.DateUtil

class AnnotationAdapter(
    private val onItemClick: (ChatAnnotation) -> Unit,
    private val onDeleteClick: (ChatAnnotation) -> Unit
) : ListAdapter<ChatAnnotation, AnnotationAdapter.ViewHolder>(DIFF) {

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val chatName: TextView     = itemView.findViewById(R.id.item_chat_name)
        val title: TextView        = itemView.findViewById(R.id.item_title)
        val badgeContainer: ViewGroup = itemView.findViewById(R.id.item_badges)
        val project: TextView      = itemView.findViewById(R.id.item_project)
        val notes: TextView        = itemView.findViewById(R.id.item_notes)
        val followUp: TextView     = itemView.findViewById(R.id.item_followup)
        val deleteBtn: View        = itemView.findViewById(R.id.item_delete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_annotation, parent, false)
        return ViewHolder(view)
    }

    // TRACE: onBindViewHolder() → populates each list row from ChatAnnotation.
    //        Badge pills built programmatically to match Chrome extension colors.
    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val ann = getItem(position)

        holder.chatName.text = "💬 ${ann.chatName}"
        holder.title.text    = ann.title.ifEmpty { "(no title)" }

        // Badges
        holder.badgeContainer.removeAllViews()
        val qb = QuickBadge.fromLabel(ann.quickBadge)
        if (qb != null) {
            val c = BadgeColorUtil.forQuickBadge(qb)
            holder.badgeContainer.addView(makePill(holder.itemView.context, ann.quickBadge, c.bg, c.text))
        } else if (ann.status.isNotEmpty()) {
            val c = BadgeColorUtil.forStatus(ann.status)
            holder.badgeContainer.addView(makePill(holder.itemView.context, ann.status, c.bg, c.text))
        }
        if (ann.priority.isNotEmpty()) {
            val c = BadgeColorUtil.forPriority(ann.priority)
            holder.badgeContainer.addView(makePill(holder.itemView.context, ann.priority, c.bg, c.text))
        }

        holder.project.text       = if (ann.project.isNotEmpty()) "📁 ${ann.project}" else ""
        holder.project.visibility = if (ann.project.isNotEmpty()) View.VISIBLE else View.GONE

        holder.notes.text       = ann.notes
        holder.notes.visibility = if (ann.notes.isNotEmpty()) View.VISIBLE else View.GONE

        if (ann.followUpDate.isNotEmpty()) {
            val overdue = DateUtil.isOverdue(ann.followUpDate)
            holder.followUp.text = "📅 Follow-up: ${DateUtil.formatIso(ann.followUpDate)}${if (overdue) " ⚠ OVERDUE" else ""}"
            holder.followUp.setTextColor(
                if (overdue) Color.parseColor("#dc2626") else Color.parseColor("#856404")
            )
            holder.followUp.visibility = View.VISIBLE
        } else {
            holder.followUp.visibility = View.GONE
        }

        holder.itemView.setOnClickListener { onItemClick(ann) }
        holder.deleteBtn.setOnClickListener { onDeleteClick(ann) }
    }

    private fun makePill(ctx: android.content.Context, text: String, bg: Int, fg: Int): TextView {
        return TextView(ctx).apply {
            this.text = text.uppercase()
            textSize = 9f
            setTextColor(fg)
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = 4f * ctx.resources.displayMetrics.density
            }
            setPadding(14, 5, 14, 5)
            (layoutParams as? ViewGroup.MarginLayoutParams)?.marginEnd = 6
        }.also { it.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).also { lp -> (lp as? ViewGroup.MarginLayoutParams)?.marginEnd = 6 }
        }
    }

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<ChatAnnotation>() {
            override fun areItemsTheSame(a: ChatAnnotation, b: ChatAnnotation) = a.chatId == b.chatId
            override fun areContentsTheSame(a: ChatAnnotation, b: ChatAnnotation) = a == b
        }
    }
}
