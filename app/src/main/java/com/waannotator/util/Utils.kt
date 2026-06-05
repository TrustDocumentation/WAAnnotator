package com.waannotator.util

import android.graphics.Color
import com.waannotator.data.model.QuickBadge
import java.text.SimpleDateFormat
import java.util.*

object SlugUtil {
    // TRACE: slugify() → lowercases, strips non-alphanum except dash/plus,
    //        trims leading/trailing dashes, truncates to 80 chars.
    //        Used as stable chatId from WhatsApp display name.
    //        Mirrors the Chrome extension's makeChatId() exactly.
    fun slugify(name: String): String =
        name.lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), "-")
            .replace(Regex("[^a-z0-9\\-+]"), "")
            .trim('-')
            .take(80)
            .ifEmpty { "unknown" }
}

object DateUtil {
    private val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val displayFmt = SimpleDateFormat("d MMM yyyy", Locale.getDefault())
    private val tsFmt = SimpleDateFormat("d MMM yyyy HH:mm", Locale.getDefault())

    fun todayIso(): String = isoFmt.format(Date())

    fun formatIso(isoDate: String): String = try {
        val d = isoFmt.parse(isoDate) ?: return isoDate
        displayFmt.format(d)
    } catch (e: Exception) { isoDate }

    fun formatTimestamp(millis: Long): String = tsFmt.format(Date(millis))

    fun isOverdue(isoDate: String): Boolean = try {
        val d = isoFmt.parse(isoDate) ?: return false
        val today = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.time
        d <= today
    } catch (e: Exception) { false }
}

object BadgeColorUtil {
    // TRACE: badgeColors() → returns Pair(backgroundColor, textColor) for a QuickBadge or status string.
    //        Colors mirror the Chrome extension's CSS palette exactly.
    data class BadgeColors(val bg: Int, val text: Int)

    fun forQuickBadge(badge: QuickBadge): BadgeColors = when (badge) {
        // Pipeline — blue
        QuickBadge.INQUIRY_FOLLOW_UP      -> BadgeColors(Color.parseColor("#1e40af"), Color.WHITE)
        QuickBadge.HIGH_QUALITY_PROSPECT  -> BadgeColors(Color.parseColor("#0369a1"), Color.WHITE)
        QuickBadge.NEED_TO_WORK_ON_QUERY  -> BadgeColors(Color.parseColor("#7c3aed"), Color.WHITE)
        // Quotation — amber
        QuickBadge.QUOTATION_TO_BE_SENT   -> BadgeColors(Color.parseColor("#d97706"), Color.WHITE)
        QuickBadge.QUOTATION_SENT         -> BadgeColors(Color.parseColor("#b45309"), Color.WHITE)
        // Docs / Feasibility — teal
        QuickBadge.WAITING_FOR_DOCS       -> BadgeColors(Color.parseColor("#0f766e"), Color.WHITE)
        QuickBadge.FEASIBILITY_CHK_REQUIRED -> BadgeColors(Color.parseColor("#0e7490"), Color.WHITE)
        QuickBadge.DOCUMENTS_RECEIVED     -> BadgeColors(Color.parseColor("#047857"), Color.WHITE)
        // Payment — green
        QuickBadge.PAYMENT_RECEIVED       -> BadgeColors(Color.parseColor("#15803d"), Color.WHITE)
        QuickBadge.PMT_RECVD              -> BadgeColors(Color.parseColor("#166534"), Color.WHITE)
        // Production — indigo
        QuickBadge.WORK_NOT_STARTED       -> BadgeColors(Color.parseColor("#374151"), Color.WHITE)
        QuickBadge.ASSIGNED_AND_IN_PROGRESS -> BadgeColors(Color.parseColor("#4338ca"), Color.WHITE)
        QuickBadge.WORK_COMPLETED         -> BadgeColors(Color.parseColor("#1d4ed8"), Color.WHITE)
        QuickBadge.DELIVERED              -> BadgeColors(Color.parseColor("#065f46"), Color.WHITE)
        // Lost / Closed — red / grey
        QuickBadge.NO_RESPONSE            -> BadgeColors(Color.parseColor("#6b7280"), Color.WHITE)
        QuickBadge.HIGH_CHARGES_LOST      -> BadgeColors(Color.parseColor("#b91c1c"), Color.WHITE)
        QuickBadge.NOT_ABLE_TO_SERVE      -> BadgeColors(Color.parseColor("#9f1239"), Color.WHITE)
        QuickBadge.LATE_RESPONSE_LOST     -> BadgeColors(Color.parseColor("#7f1d1d"), Color.WHITE)
        QuickBadge.SERVICE_NOT_REQUIRED   -> BadgeColors(Color.parseColor("#4b5563"), Color.WHITE)
    }

    fun forStatus(status: String): BadgeColors = when (status) {
        "Waiting for Reply" -> BadgeColors(Color.parseColor("#1e40af"), Color.WHITE)
        "Replied"           -> BadgeColors(Color.parseColor("#15803d"), Color.WHITE)
        "Follow Up"         -> BadgeColors(Color.parseColor("#d97706"), Color.WHITE)
        "In Progress"       -> BadgeColors(Color.parseColor("#4338ca"), Color.WHITE)
        "Completed"         -> BadgeColors(Color.parseColor("#065f46"), Color.WHITE)
        "Urgent"            -> BadgeColors(Color.parseColor("#b91c1c"), Color.WHITE)
        "On Hold"           -> BadgeColors(Color.parseColor("#6b7280"), Color.WHITE)
        "Archived"          -> BadgeColors(Color.parseColor("#4b5563"), Color.WHITE)
        else                -> BadgeColors(Color.parseColor("#374151"), Color.WHITE)
    }

    fun forPriority(priority: String): BadgeColors = when (priority) {
        "High"   -> BadgeColors(Color.parseColor("#dc2626"), Color.WHITE)
        "Medium" -> BadgeColors(Color.parseColor("#d97706"), Color.WHITE)
        "Low"    -> BadgeColors(Color.parseColor("#15803d"), Color.WHITE)
        else     -> BadgeColors(Color.parseColor("#6b7280"), Color.WHITE)
    }
}
