package com.waannotator.service

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.waannotator.R
import com.waannotator.WAAApplication
import com.waannotator.WAAApplication.Companion.CHANNEL_SERVICE
import com.waannotator.WAAApplication.Companion.NOTIF_ID_SERVICE
import com.waannotator.data.model.ChatAnnotation
import com.waannotator.data.model.Priority
import com.waannotator.data.model.QuickBadge
import com.waannotator.data.model.Status
import com.waannotator.data.repository.AnnotationRepository
import com.waannotator.ui.dashboard.DashboardActivity
import com.waannotator.util.BadgeColorUtil
import com.waannotator.util.DateUtil
import com.waannotator.util.SlugUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

/**
 * OverlayService
 *
 * TRACE: Foreground service that manages two overlay windows:
 *   1. Floating FAB button (always visible when WhatsApp is open)
 *   2. Note panel (shown when FAB is tapped)
 *
 * Lifecycle:
 *   onStartCommand → start foreground → addOverlayButton()
 *   BroadcastReceiver (ACTION_CHAT_CHANGED) → updateCurrentChat() → update FAB badge
 *   FAB click → showPanel() / hidePanel()
 *   Panel save → repository.save() → hidePanel() → refresh FAB badge
 *   onDestroy → removeAllViews()
 */
class OverlayService : LifecycleService() {

    private val repo by lazy { AnnotationRepository(this) }
    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }

    // Overlay views
    private var fabView: View? = null
    private var panelView: View? = null

    // Current state
    private var currentChatName: String = ""
    private var currentAnnotation: ChatAnnotation? = null
    private var panelVisible = false

    // TRACE: chatChangedReceiver → receives ACTION_CHAT_CHANGED from WAAAccessibilityService
    //        → updates currentChatName → loads annotation for new chat → updates FAB badge.
    private val chatChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val name = intent?.getStringExtra(WAAApplication.EXTRA_CHAT_NAME) ?: ""
            updateCurrentChat(name)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(WAAApplication.ACTION_CHAT_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(chatChangedReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(chatChangedReceiver, filter)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startForeground(NOTIF_ID_SERVICE, buildForegroundNotification())
        addOverlayButton()
        return START_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(chatChangedReceiver)
        removeAllViews()
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    // ── Overlay button ────────────────────────────────────────────────────────

    // TRACE: addOverlayButton() → inflates a small circular FAB via WindowManager.
    //        Params: TYPE_APPLICATION_OVERLAY, WRAP_CONTENT, draggable, not focusable.
    //        The button shows a badge count of overdue follow-ups.
    //        It is draggable so the user can move it to avoid blocking WhatsApp content.
    private fun addOverlayButton() {
        if (fabView != null) return

        val fab = buildFabView()
        fabView = fab

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            x = 16
            y = 0
        }

        wm.addView(fab, params)
        setupFabDrag(fab, params)
        updateFabBadge()

        // Observe overdue count for live badge update
        repo.getOverdueCountLive().observe(this) { count ->
            updateFabBadge(count)
        }
    }

    private fun buildFabView(): View {
        // Build entirely in code — no layout inflation needed for the simple FAB
        val ctx = this
        val size = dp(56)
        val frame = FrameLayout(ctx).apply { layoutParams = ViewGroup.LayoutParams(size, size) }

        // Circular green background
        val circle = View(ctx).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#25D366"))
                // Elevation shadow via outline
            }
            elevation = dp(6).toFloat()
        }
        frame.addView(circle, FrameLayout.LayoutParams(size, size))

        // Emoji icon
        val icon = TextView(ctx).apply {
            text = "📋"
            textSize = 22f
            gravity = Gravity.CENTER
        }
        frame.addView(icon, FrameLayout.LayoutParams(size, size).apply {
            gravity = Gravity.CENTER
        })

        // Badge circle (overdue count)
        val badge = TextView(ctx).apply {
            id = R.id.fab_badge
            textSize = 10f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#dc2626"))
            }
            visibility = View.GONE
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        val badgeSize = dp(18)
        frame.addView(badge, FrameLayout.LayoutParams(badgeSize, badgeSize).apply {
            gravity = Gravity.TOP or Gravity.END
        })

        // Click handler
        frame.setOnClickListener {
            if (panelVisible) hidePanel() else showPanel()
        }

        return frame
    }

    // TRACE: setupFabDrag() → attaches a touch listener that distinguishes tap vs drag.
    //        If total movement > 10dp → treat as drag, update WindowManager params.
    //        If movement <= 10dp → treat as click, toggle panel.
    private fun setupFabDrag(fab: View, params: WindowManager.LayoutParams) {
        var initialX = 0; var initialY = 0
        var touchX = 0f; var touchY = 0f

        fab.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x; initialY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    false // allow click to proceed
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) {
                        params.x = initialX - dx
                        params.y = initialY + dy
                        try { wm.updateViewLayout(fab, params) } catch (_: Exception) {}
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    private fun updateFabBadge(count: Int? = null) {
        val badge = fabView?.findViewById<TextView>(R.id.fab_badge) ?: return
        if (count != null && count > 0) {
            badge.text = if (count > 99) "99+" else count.toString()
            badge.visibility = View.VISIBLE
        } else {
            badge.visibility = View.GONE
        }
    }

    // ── Note panel ────────────────────────────────────────────────────────────

    // TRACE: showPanel() → loads annotation for currentChatName from DB →
    //        builds panel View → adds via WindowManager (focusable, full-width, bottom).
    //        Postcondition: panel is visible, FAB still visible above it.
    private fun showPanel() {
        if (panelVisible) return
        val chatName = currentChatName
        val chatId = SlugUtil.slugify(chatName)

        lifecycleScope.launch(Dispatchers.IO) {
            val annotation = if (chatId.isNotEmpty()) repo.getByChatId(chatId) else null
            currentAnnotation = annotation

            withContext(Dispatchers.Main) {
                val panel = buildPanelView(chatName, annotation)
                panelView = panel

                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    else
                        @Suppress("DEPRECATION")
                        WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.BOTTOM
                    softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                }

                try {
                    wm.addView(panel, params)
                    panelVisible = true
                } catch (e: Exception) {
                    // Window already added or permission revoked
                }
            }
        }
    }

    private fun hidePanel() {
        panelView?.let {
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        panelView = null
        panelVisible = false
        // Dismiss keyboard if open
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.toggleSoftInput(InputMethodManager.HIDE_IMPLICIT_ONLY, 0)
    }

    // TRACE: buildPanelView() → constructs the full note panel programmatically.
    //        Shows: chat name header, view mode (if annotation exists), edit form.
    //        bindPanelHandlers() attached once.
    private fun buildPanelView(chatName: String, annotation: ChatAnnotation?): View {
        val ctx = this
        val hasData = annotation?.hasData() == true

        // Root card
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            elevation = dp(12).toFloat()
            // Green top border
            setPadding(0, dp(3), 0, 0)
        }

        // Top border bar
        val topBar = View(ctx).apply {
            setBackgroundColor(Color.parseColor("#25D366"))
        }
        root.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))

        // Header row
        val header = buildPanelHeader(chatName, annotation)
        root.addView(header)

        // Separator
        root.addView(View(ctx).apply {
            setBackgroundColor(Color.parseColor("#f3f4f6"))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))

        // Scrollable body
        val scroll = ScrollView(ctx).apply {
            id = R.id.panel_scroll
        }
        val body = LinearLayout(ctx).apply {
            id = R.id.panel_body
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(14))
        }
        scroll.addView(body)
        root.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { weight = 1f })

        // Populate body
        if (hasData && annotation != null) {
            body.addView(buildViewMode(annotation))
        }
        body.addView(buildEditForm(annotation, chatName, showOpen = !hasData))

        // Error text
        val errText = TextView(ctx).apply {
            id = R.id.panel_error
            setTextColor(Color.parseColor("#be123c"))
            textSize = 12f
            visibility = View.GONE
            setPadding(0, dp(4), 0, 0)
        }
        body.addView(errText)

        bindPanelHandlers(root, chatName, annotation)
        return root
    }

    private fun buildPanelHeader(chatName: String, annotation: ChatAnnotation?): View {
        val ctx = this
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.parseColor("#f0fdf4"))
        }

        // Icon
        row.addView(TextView(ctx).apply { text = "📋"; textSize = 16f })

        // Label
        row.addView(TextView(ctx).apply {
            text = "Private note"
            textSize = 11f
            setTextColor(Color.parseColor("#374151"))
            setPadding(dp(6), 0, dp(6), 0)
        })

        // Chat name chip
        if (chatName.isNotEmpty()) {
            row.addView(TextView(ctx).apply {
                text = chatName
                textSize = 11f
                setTextColor(Color.parseColor("#111827"))
                setBackgroundColor(Color.parseColor("#dcfce7"))
                setPadding(dp(6), dp(2), dp(6), dp(2))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                // Rounded background via drawable
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#dcfce7"))
                    cornerRadius = dp(4).toFloat()
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            })
        }

        // Badge pills from existing annotation
        val badge = annotation?.quickBadge ?: ""
        if (badge.isNotEmpty()) {
            val qb = QuickBadge.fromLabel(badge)
            if (qb != null) {
                val colors = BadgeColorUtil.forQuickBadge(qb)
                row.addView(buildBadgePill(badge, colors.bg, colors.text))
            }
        }

        // Close button
        row.addView(TextView(ctx).apply {
            id = R.id.panel_close_btn
            text = "✕"
            textSize = 16f
            setTextColor(Color.parseColor("#6b7280"))
            setPadding(dp(8), 0, 0, 0)
        })

        return row
    }

    // TRACE: buildViewMode() → builds read-only view of existing annotation.
    //        Shows: title, quick badge, status, priority, project, notes, follow-up, tags.
    private fun buildViewMode(a: ChatAnnotation): View {
        val ctx = this
        val card = LinearLayout(ctx).apply {
            id = R.id.panel_view_mode
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(10))
        }

        // Title
        if (a.title.isNotEmpty()) card.addView(TextView(ctx).apply {
            text = a.title
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            setPadding(dp(10), dp(4), 0, dp(8))
            background = GradientDrawable().apply {
                // Left border accent
                setColor(Color.TRANSPARENT)
            }
        })

        // Quick badge
        if (a.quickBadge.isNotEmpty()) {
            val qb = QuickBadge.fromLabel(a.quickBadge)
            if (qb != null) {
                val colors = BadgeColorUtil.forQuickBadge(qb)
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(6))
                }
                row.addView(buildBadgePill(a.quickBadge, colors.bg, colors.text))
                card.addView(row)
            }
        }

        // Status + Priority row
        val metaRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(4))
        }
        if (a.status.isNotEmpty()) {
            val c = BadgeColorUtil.forStatus(a.status)
            metaRow.addView(buildBadgePill(a.status, c.bg, c.text))
            metaRow.addView(Space(ctx), LinearLayout.LayoutParams(dp(6), 1))
        }
        if (a.priority.isNotEmpty()) {
            val c = BadgeColorUtil.forPriority(a.priority)
            metaRow.addView(buildBadgePill(a.priority, c.bg, c.text))
        }
        if (a.status.isNotEmpty() || a.priority.isNotEmpty()) card.addView(metaRow)

        // Project
        if (a.project.isNotEmpty()) card.addView(buildFieldRow(ctx, "Project", a.project))

        // Notes
        if (a.notes.isNotEmpty()) card.addView(buildFieldRow(ctx, "Notes", a.notes))

        // Follow-up
        if (a.followUpDate.isNotEmpty()) {
            val overdue = DateUtil.isOverdue(a.followUpDate)
            val label = "📅 ${DateUtil.formatIso(a.followUpDate)}${if (overdue) " ⚠ OVERDUE" else ""}"
            card.addView(TextView(ctx).apply {
                text = label
                textSize = 12f
                setTextColor(if (overdue) Color.parseColor("#dc2626") else Color.parseColor("#78350f"))
                setPadding(0, dp(2), 0, dp(4))
            })
        }

        // Tags
        val tags = a.tagList()
        if (tags.isNotEmpty()) {
            val tagRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(2), 0, dp(4))
            }
            tags.forEach { tag ->
                tagRow.addView(buildTagChip(tag))
                tagRow.addView(Space(ctx), LinearLayout.LayoutParams(dp(4), 1))
            }
            card.addView(tagRow)
        }

        // Last saved
        card.addView(TextView(ctx).apply {
            text = "Last saved: ${DateUtil.formatTimestamp(a.updatedAt)}"
            textSize = 10f
            setTextColor(Color.parseColor("#9ca3af"))
            setPadding(0, dp(2), 0, dp(6))
        })

        // Action buttons row: Edit | Mark Complete | Add Follow-up | Delete
        val actionsRow = LinearLayout(ctx).apply {
            id = R.id.panel_actions_row
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }

        actionsRow.addView(buildButton(ctx, "Edit", "#25D366", "#ffffff").apply {
            id = R.id.panel_edit_btn
        })
        actionsRow.addView(Space(ctx), LinearLayout.LayoutParams(dp(8), 1))

        if (a.status != "Completed") {
            actionsRow.addView(buildButton(ctx, "✓ Complete", "#16a34a", "#ffffff").apply {
                id = R.id.panel_complete_btn
            })
            actionsRow.addView(Space(ctx), LinearLayout.LayoutParams(dp(8), 1))
        }

        if (a.followUpDate.isEmpty()) {
            actionsRow.addView(buildButton(ctx, "📅 Follow-up", "#f3f4f6", "#374151", border = true).apply {
                id = R.id.panel_followup_btn
            })
            actionsRow.addView(Space(ctx), LinearLayout.LayoutParams(dp(8), 1))
        }

        actionsRow.addView(buildButton(ctx, "Delete", "#fff1f2", "#dc2626", border = true).apply {
            id = R.id.panel_delete_btn
        })

        card.addView(actionsRow)
        return card
    }

    // TRACE: buildEditForm() → constructs the full edit form with all fields.
    //        Fields: Title, Status spinner, Priority spinner, Project, Notes, Follow-up date,
    //                Tags, Quick Badge spinner.
    //        showOpen=true → form visible; false → form hidden (GONE), shown on Edit click.
    private fun buildEditForm(a: ChatAnnotation?, chatName: String, showOpen: Boolean): View {
        val ctx = this
        val ann = a ?: ChatAnnotation(chatId = SlugUtil.slugify(chatName), chatName = chatName)

        val form = LinearLayout(ctx).apply {
            id = R.id.panel_edit_form
            orientation = LinearLayout.VERTICAL
            visibility = if (showOpen) View.VISIBLE else View.GONE
        }

        // Title field
        form.addView(buildFormLabel(ctx, "Title / Tag"))
        val titleEdit = EditText(ctx).apply {
            id = R.id.field_title
            hint = "e.g. Client A, Supplier XYZ"
            setText(ann.title.ifEmpty { chatName })
            textSize = 13f
            setTextColor(Color.parseColor("#111827"))
            background = editFieldBackground()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            maxLines = 1
        }
        form.addView(titleEdit, formFieldParams())
        form.addView(buildHint(ctx, "Private — only you see this"))

        // Status + Priority row
        val spRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val statusSpinner = Spinner(ctx).apply {
            id = R.id.field_status
            background = editFieldBackground()
        }
        val statusItems = listOf("— None —") + Status.values().map { it.label }
        statusSpinner.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_item, statusItems)
            .apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val statusIdx = statusItems.indexOf(ann.status).takeIf { it >= 0 } ?: 0
        statusSpinner.setSelection(statusIdx)

        val prioritySpinner = Spinner(ctx).apply {
            id = R.id.field_priority
            background = editFieldBackground()
        }
        val priorityItems = listOf("— None —") + Priority.values().map { it.label }
        prioritySpinner.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_item, priorityItems)
            .apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val priorityIdx = priorityItems.indexOf(ann.priority).takeIf { it >= 0 } ?: 0
        prioritySpinner.setSelection(priorityIdx)

        val statusWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(buildFormLabel(ctx, "Status"))
            addView(statusSpinner, formFieldParams())
        }
        val priorityWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(buildFormLabel(ctx, "Priority"))
            addView(prioritySpinner, formFieldParams())
        }
        spRow.addView(statusWrap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        spRow.addView(Space(ctx), LinearLayout.LayoutParams(dp(8), 1))
        spRow.addView(priorityWrap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        form.addView(spRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        // Project
        form.addView(buildFormLabel(ctx, "Project / Company"), formFieldParams().apply { topMargin = dp(10) })
        val projectEdit = EditText(ctx).apply {
            id = R.id.field_project
            hint = "e.g. NABC Corp, Project Alpha"
            setText(ann.project)
            textSize = 13f
            setTextColor(Color.parseColor("#111827"))
            background = editFieldBackground()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            maxLines = 1
        }
        form.addView(projectEdit, formFieldParams())

        // Notes
        form.addView(buildFormLabel(ctx, "Notes"), formFieldParams().apply { topMargin = dp(10) })
        val notesEdit = EditText(ctx).apply {
            id = R.id.field_notes
            hint = "Internal notes — never visible to contact"
            setText(ann.notes)
            textSize = 13f
            setTextColor(Color.parseColor("#111827"))
            background = editFieldBackground()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP
        }
        form.addView(notesEdit, formFieldParams())

        // Follow-up date + Tags row
        val dtRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

        val dateEdit = EditText(ctx).apply {
            id = R.id.field_date
            hint = "yyyy-MM-dd"
            setText(ann.followUpDate)
            textSize = 13f
            setTextColor(Color.parseColor("#111827"))
            background = editFieldBackground()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_DATETIME or
                    android.text.InputType.TYPE_DATETIME_VARIATION_DATE
        }
        val tagsEdit = EditText(ctx).apply {
            id = R.id.field_tags
            hint = "client, supplier"
            setText(ann.tags)
            textSize = 13f
            setTextColor(Color.parseColor("#111827"))
            background = editFieldBackground()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            maxLines = 1
        }

        val dateWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(buildFormLabel(ctx, "Follow-up date"))
            addView(dateEdit, formFieldParams())
            addView(buildHint(ctx, "Format: 2025-12-31"))
        }
        val tagsWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(buildFormLabel(ctx, "Tags"))
            addView(tagsEdit, formFieldParams())
        }
        dtRow.addView(dateWrap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dtRow.addView(Space(ctx), LinearLayout.LayoutParams(dp(8), 1))
        dtRow.addView(tagsWrap, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        form.addView(dtRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        // Quick Badge spinner
        form.addView(buildFormLabel(ctx, "Status Badge"), formFieldParams().apply { topMargin = dp(10) })
        val badgeSpinner = Spinner(ctx).apply {
            id = R.id.field_badge
            background = editFieldBackground()
        }
        val badgeItems = mutableListOf("— None —")
        QuickBadge.groups().forEach { (group, items) ->
            badgeItems.add("── $group ──")
            items.forEach { badgeItems.add(it.label) }
        }
        badgeSpinner.adapter = ArrayAdapter(ctx, android.R.layout.simple_spinner_item, badgeItems)
            .apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val badgeIdx = badgeItems.indexOf(ann.quickBadge).takeIf { it >= 0 } ?: 0
        badgeSpinner.setSelection(badgeIdx)
        form.addView(badgeSpinner, formFieldParams())

        // Action buttons
        val btnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        btnRow.addView(buildButton(ctx, "Save note", "#25D366", "#ffffff").apply {
            id = R.id.panel_save_btn
        })
        btnRow.addView(Space(ctx), LinearLayout.LayoutParams(dp(8), 1))
        btnRow.addView(buildButton(ctx, "Cancel", "#f3f4f6", "#374151", border = true).apply {
            id = R.id.panel_cancel_btn
        })
        form.addView(btnRow)

        return form
    }

    // TRACE: bindPanelHandlers() → attaches all click/interaction handlers to panel.
    //        Called ONCE per panel instance.
    private fun bindPanelHandlers(panel: View, chatName: String, existingAnnotation: ChatAnnotation?) {
        val chatId = SlugUtil.slugify(chatName)

        // Close
        panel.findViewById<View>(R.id.panel_close_btn)?.setOnClickListener { hidePanel() }

        // Edit button (in view mode) → show form, hide view
        panel.findViewById<View>(R.id.panel_edit_btn)?.setOnClickListener {
            panel.findViewById<View>(R.id.panel_view_mode)?.visibility = View.GONE
            panel.findViewById<View>(R.id.panel_edit_form)?.visibility = View.VISIBLE
        }

        // Mark complete
        panel.findViewById<View>(R.id.panel_complete_btn)?.setOnClickListener { btn ->
            btn.isEnabled = false
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    repo.markComplete(chatId)
                    withContext(Dispatchers.Main) { refreshPanel(chatName) }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) { btn.isEnabled = true }
                }
            }
        }

        // Add follow-up → show form, scroll to date field
        panel.findViewById<View>(R.id.panel_followup_btn)?.setOnClickListener {
            panel.findViewById<View>(R.id.panel_view_mode)?.visibility = View.GONE
            panel.findViewById<View>(R.id.panel_edit_form)?.visibility = View.VISIBLE
            panel.findViewById<EditText>(R.id.field_date)?.requestFocus()
        }

        // Delete
        panel.findViewById<View>(R.id.panel_delete_btn)?.setOnClickListener {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    repo.deleteByChatId(chatId)
                    withContext(Dispatchers.Main) { hidePanel() }
                } catch (e: Exception) { /* log */ }
            }
        }

        // Cancel form
        panel.findViewById<View>(R.id.panel_cancel_btn)?.setOnClickListener {
            if (existingAnnotation?.hasData() == true) {
                panel.findViewById<View>(R.id.panel_edit_form)?.visibility = View.GONE
                panel.findViewById<View>(R.id.panel_view_mode)?.visibility = View.VISIBLE
            } else {
                hidePanel()
            }
        }

        // Save form
        panel.findViewById<View>(R.id.panel_save_btn)?.setOnClickListener { btn ->
            val title = panel.findViewById<EditText>(R.id.field_title)?.text?.toString()?.trim() ?: ""
            if (title.isEmpty()) {
                panel.findViewById<TextView>(R.id.panel_error)?.apply {
                    text = "Please enter a title."
                    visibility = View.VISIBLE
                }
                return@setOnClickListener
            }
            panel.findViewById<TextView>(R.id.panel_error)?.visibility = View.GONE
            btn.isEnabled = false

            val statusSpinner = panel.findViewById<Spinner>(R.id.field_status)
            val prioritySpinner = panel.findViewById<Spinner>(R.id.field_priority)
            val badgeSpinner = panel.findViewById<Spinner>(R.id.field_badge)

            val statusVal = statusSpinner?.selectedItem?.toString()?.let {
                if (it.startsWith("—")) "" else it
            } ?: ""
            val priorityVal = prioritySpinner?.selectedItem?.toString()?.let {
                if (it.startsWith("—")) "" else it
            } ?: ""
            val badgeVal = badgeSpinner?.selectedItem?.toString()?.let {
                if (it.startsWith("—") || it.startsWith("──")) "" else it
            } ?: ""

            val ann = ChatAnnotation(
                chatId      = chatId,
                chatName    = chatName,
                title       = title,
                status      = statusVal,
                priority    = priorityVal,
                project     = panel.findViewById<EditText>(R.id.field_project)?.text?.toString()?.trim() ?: "",
                notes       = panel.findViewById<EditText>(R.id.field_notes)?.text?.toString()?.trim() ?: "",
                followUpDate = panel.findViewById<EditText>(R.id.field_date)?.text?.toString()?.trim() ?: "",
                tags        = panel.findViewById<EditText>(R.id.field_tags)?.text?.toString()?.trim() ?: "",
                quickBadge  = badgeVal,
                createdAt   = existingAnnotation?.createdAt ?: System.currentTimeMillis()
            )

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    repo.save(ann)
                    withContext(Dispatchers.Main) { refreshPanel(chatName) }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        btn.isEnabled = true
                        panel.findViewById<TextView>(R.id.panel_error)?.apply {
                            text = "Could not save: ${e.message}"
                            visibility = View.VISIBLE
                        }
                    }
                }
            }
        }
    }

    // TRACE: refreshPanel() → hides current panel → re-shows with fresh data from DB.
    private fun refreshPanel(chatName: String) {
        hidePanel()
        currentChatName = chatName
        showPanel()
    }

    // TRACE: updateCurrentChat() → called when accessibility service broadcasts a new chat name.
    //        Updates currentChatName, loads annotation to prime the cache.
    private fun updateCurrentChat(name: String) {
        currentChatName = name
        if (panelVisible) refreshPanel(name)
    }

    // ── Helper builders ───────────────────────────────────────────────────────

    private fun buildBadgePill(text: String, bgColor: Int, textColor: Int): TextView {
        return TextView(this).apply {
            this.text = text.uppercase()
            textSize = 10f
            setTextColor(textColor)
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(4).toFloat()
            }
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }
    }

    private fun buildTagChip(tag: String): TextView {
        return TextView(this).apply {
            text = "#$tag"
            textSize = 10f
            setTextColor(Color.parseColor("#c7d2fe"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1e1b4b"))
                cornerRadius = dp(4).toFloat()
            }
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
    }

    private fun buildFieldRow(ctx: Context, label: String, value: String): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp(2), 0, dp(4))
        }
        row.addView(TextView(ctx).apply {
            text = label.uppercase()
            textSize = 10f
            setTextColor(Color.parseColor("#9ca3af"))
            minWidth = dp(68)
            setPadding(0, dp(2), dp(8), 0)
        })
        row.addView(TextView(ctx).apply {
            text = value
            textSize = 13f
            setTextColor(Color.parseColor("#111827"))
        })
        return row
    }

    private fun buildButton(ctx: Context, label: String, bgHex: String, textHex: String, border: Boolean = false) =
        TextView(ctx).apply {
            text = label
            textSize = 12f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(Color.parseColor(textHex))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(7).toFloat()
                if (border) setStroke(dp(1), Color.parseColor("#e5e7eb"))
            }
            setPadding(dp(14), dp(8), dp(14), dp(8))
            gravity = Gravity.CENTER
        }

    private fun buildFormLabel(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text.uppercase()
        textSize = 10f
        setTextColor(Color.parseColor("#6b7280"))
        letterSpacing = 0.06f
        setPadding(0, 0, 0, dp(3))
    }

    private fun buildHint(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text
        textSize = 10f
        setTextColor(Color.parseColor("#9ca3af"))
        setPadding(0, dp(2), 0, 0)
    }

    private fun editFieldBackground() = GradientDrawable().apply {
        setColor(Color.parseColor("#f9fafb"))
        setStroke(dp(1), Color.parseColor("#e5e7eb"))
        cornerRadius = dp(7).toFloat()
    }

    private fun formFieldParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun removeAllViews() {
        fabView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panelView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        fabView = null
        panelView = null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // TRACE: buildForegroundNotification() → creates the persistent notification
    //        required to run the foreground service on Android 8+.
    //        Tapping it opens DashboardActivity.
    private fun buildForegroundNotification(): Notification {
        val intent = Intent(this, DashboardActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setContentTitle("WA Annotator active")
            .setContentText("Tap to open dashboard")
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentIntent(pi)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }
}
