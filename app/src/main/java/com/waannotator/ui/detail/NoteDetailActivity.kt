package com.waannotator.ui.detail

import android.os.Bundle
import android.view.MenuItem
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.waannotator.data.model.ChatAnnotation
import com.waannotator.data.model.Priority
import com.waannotator.data.model.QuickBadge
import com.waannotator.data.model.Status
import com.waannotator.data.repository.AnnotationRepository
import com.waannotator.databinding.ActivityNoteDetailBinding
import com.waannotator.util.SlugUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NoteDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityNoteDetailBinding
    private lateinit var repo: AnnotationRepository
    private var existing: ChatAnnotation? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNoteDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        repo = AnnotationRepository(this)
        existing = if (Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra("annotation", ChatAnnotation::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra("annotation")
        }

        supportActionBar?.title = existing?.chatName?.ifEmpty { "New note" } ?: "New note"

        setupSpinners()
        populateForm(existing)
        setupSave()
    }

    // TRACE: setupSpinners() → populates Status, Priority, QuickBadge spinners.
    private fun setupSpinners() {
        // Status
        val statusItems = listOf("— None —") + Status.values().map { it.label }
        binding.spinnerStatus.adapter = ArrayAdapter(this,
            android.R.layout.simple_spinner_item, statusItems).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        // Priority
        val priorityItems = listOf("— None —") + Priority.values().map { it.label }
        binding.spinnerPriority.adapter = ArrayAdapter(this,
            android.R.layout.simple_spinner_item, priorityItems).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        // Quick Badge — grouped
        val badgeItems = mutableListOf("— None —")
        QuickBadge.groups().forEach { (group, items) ->
            badgeItems.add("── $group ──")
            items.forEach { badgeItems.add(it.label) }
        }
        binding.spinnerBadge.adapter = ArrayAdapter(this,
            android.R.layout.simple_spinner_item, badgeItems).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
    }

    // TRACE: populateForm() → pre-fills all fields from existing annotation.
    //        If annotation is null (new note) → fields remain empty / default.
    private fun populateForm(ann: ChatAnnotation?) {
        if (ann == null) return
        binding.editTitle.setText(ann.title)
        binding.editProject.setText(ann.project)
        binding.editNotes.setText(ann.notes)
        binding.editDate.setText(ann.followUpDate)
        binding.editTags.setText(ann.tags)

        val statusItems = (binding.spinnerStatus.adapter as ArrayAdapter<String>)
        val sIdx = (0 until statusItems.count).firstOrNull {
            statusItems.getItem(it) == ann.status
        } ?: 0
        binding.spinnerStatus.setSelection(sIdx)

        val priorityItems = (binding.spinnerPriority.adapter as ArrayAdapter<String>)
        val pIdx = (0 until priorityItems.count).firstOrNull {
            priorityItems.getItem(it) == ann.priority
        } ?: 0
        binding.spinnerPriority.setSelection(pIdx)

        val badgeItems = (binding.spinnerBadge.adapter as ArrayAdapter<String>)
        val bIdx = (0 until badgeItems.count).firstOrNull {
            badgeItems.getItem(it) == ann.quickBadge
        } ?: 0
        binding.spinnerBadge.setSelection(bIdx)
    }

    // TRACE: setupSave() → btnSave click → validate title → build ChatAnnotation →
    //        repo.save() → finish() with result OK so dashboard refreshes.
    private fun setupSave() {
        binding.btnSave.setOnClickListener {
            val title = binding.editTitle.text.toString().trim()
            if (title.isEmpty()) {
                binding.editTitle.error = "Please enter a title"
                return@setOnClickListener
            }

            val statusVal = binding.spinnerStatus.selectedItem?.toString()
                ?.let { if (it.startsWith("—")) "" else it } ?: ""
            val priorityVal = binding.spinnerPriority.selectedItem?.toString()
                ?.let { if (it.startsWith("—")) "" else it } ?: ""
            val badgeVal = binding.spinnerBadge.selectedItem?.toString()
                ?.let { if (it.startsWith("—") || it.startsWith("──")) "" else it } ?: ""

            val chatName = existing?.chatName ?: ""
            val chatId   = existing?.chatId ?: SlugUtil.slugify(chatName)

            val ann = ChatAnnotation(
                chatId       = chatId,
                chatName     = chatName,
                title        = title,
                status       = statusVal,
                priority     = priorityVal,
                project      = binding.editProject.text.toString().trim(),
                notes        = binding.editNotes.text.toString().trim(),
                followUpDate = binding.editDate.text.toString().trim(),
                tags         = binding.editTags.text.toString().trim(),
                quickBadge   = badgeVal,
                createdAt    = existing?.createdAt ?: System.currentTimeMillis()
            )

            binding.btnSave.isEnabled = false
            binding.btnSave.text = "Saving…"

            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    repo.save(ann)
                    withContext(Dispatchers.Main) {
                        setResult(RESULT_OK)
                        finish()
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        binding.btnSave.isEnabled = true
                        binding.btnSave.text = "Save"
                        Toast.makeText(this@NoteDetailActivity,
                            "Could not save: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }
}

// Needed for compatibility
private val Build = android.os.Build
