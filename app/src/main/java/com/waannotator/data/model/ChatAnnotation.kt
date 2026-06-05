package com.waannotator.data.model

import android.os.Parcelable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.parcelize.Parcelize

// Pipeline badge groups — mirrors the Chrome extension exactly
enum class QuickBadge(val label: String, val group: String) {
    // Pipeline
    INQUIRY_FOLLOW_UP("Inquiry Follow Up", "Pipeline"),
    HIGH_QUALITY_PROSPECT("High Quality Prospect", "Pipeline"),
    NEED_TO_WORK_ON_QUERY("Need to Work on Query", "Pipeline"),
    // Quotation
    QUOTATION_TO_BE_SENT("Quotation to be Sent", "Quotation"),
    QUOTATION_SENT("Quotation Sent", "Quotation"),
    // Docs / Feasibility
    WAITING_FOR_DOCS("Waiting for Docs", "Docs / Feasibility"),
    FEASIBILITY_CHK_REQUIRED("Feasibility Chk Required", "Docs / Feasibility"),
    DOCUMENTS_RECEIVED("Documents Received", "Docs / Feasibility"),
    // Payment
    PAYMENT_RECEIVED("Payment Received", "Payment"),
    PMT_RECVD("PMT RECVD", "Payment"),
    // Production
    WORK_NOT_STARTED("Work Not Started", "Production"),
    ASSIGNED_AND_IN_PROGRESS("Assigned and In Progress", "Production"),
    WORK_COMPLETED("Work Completed", "Production"),
    DELIVERED("Delivered", "Production"),
    // Lost / Closed
    NO_RESPONSE("No Response", "Lost / Closed"),
    HIGH_CHARGES_LOST("High Charges – Lost", "Lost / Closed"),
    NOT_ABLE_TO_SERVE("Not Able to Serve", "Lost / Closed"),
    LATE_RESPONSE_LOST("Late Response – Lost", "Lost / Closed"),
    SERVICE_NOT_REQUIRED("Service Not Required Any More", "Lost / Closed");

    companion object {
        fun fromLabel(label: String?) = values().firstOrNull { it.label == label }
        fun groups(): Map<String, List<QuickBadge>> =
            values().groupBy { it.group }
    }
}

enum class Status(val label: String) {
    WAITING_FOR_REPLY("Waiting for Reply"),
    REPLIED("Replied"),
    FOLLOW_UP("Follow Up"),
    IN_PROGRESS("In Progress"),
    COMPLETED("Completed"),
    URGENT("Urgent"),
    ON_HOLD("On Hold"),
    ARCHIVED("Archived");

    companion object {
        fun fromLabel(label: String?) = values().firstOrNull { it.label == label }
    }
}

enum class Priority(val label: String) {
    HIGH("High"),
    MEDIUM("Medium"),
    LOW("Low");

    companion object {
        fun fromLabel(label: String?) = values().firstOrNull { it.label == label }
    }
}

@Parcelize
@Entity(tableName = "chat_annotations")
data class ChatAnnotation(
    @PrimaryKey
    @ColumnInfo(name = "chat_id")
    val chatId: String,                         // slug of contact/group display name

    @ColumnInfo(name = "chat_name")
    val chatName: String = "",                  // raw display name as seen in WhatsApp

    @ColumnInfo(name = "title")
    val title: String = "",                     // user-set private label

    @ColumnInfo(name = "status")
    val status: String = "",                    // Status.label

    @ColumnInfo(name = "priority")
    val priority: String = "",                  // Priority.label

    @ColumnInfo(name = "project")
    val project: String = "",

    @ColumnInfo(name = "notes")
    val notes: String = "",

    @ColumnInfo(name = "tags")
    val tags: String = "",                      // comma-separated

    @ColumnInfo(name = "quick_badge")
    val quickBadge: String = "",                // QuickBadge.label

    @ColumnInfo(name = "follow_up_date")
    val followUpDate: String = "",              // ISO date yyyy-MM-dd, empty = none

    @ColumnInfo(name = "last_notified_date")
    val lastNotifiedDate: String = "",          // ISO date, prevents duplicate notifications

    @ColumnInfo(name = "archived")
    val archived: Boolean = false,

    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
) : Parcelable {

    fun tagList(): List<String> =
        tags.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    fun isOverdue(): Boolean {
        if (followUpDate.isEmpty()) return false
        return try {
            val parts = followUpDate.split("-").map { it.toInt() }
            val cal = java.util.Calendar.getInstance()
            cal.set(parts[0], parts[1] - 1, parts[2], 0, 0, 0)
            cal.timeInMillis <= todayMidnight()
        } catch (e: Exception) { false }
    }

    fun hasData(): Boolean =
        title.isNotEmpty() || status.isNotEmpty() || priority.isNotEmpty() ||
        project.isNotEmpty() || notes.isNotEmpty() || quickBadge.isNotEmpty() ||
        followUpDate.isNotEmpty() || tags.isNotEmpty()

    private fun todayMidnight(): Long {
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }
}
