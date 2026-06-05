package com.waannotator.ui.dashboard

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SearchView
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.waannotator.R
import com.waannotator.databinding.ActivityDashboardBinding
import com.waannotator.service.OverlayService
import com.waannotator.ui.detail.NoteDetailActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class DashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDashboardBinding
    private val vm: DashboardViewModel by viewModels { DashboardViewModelFactory(application) }
    private lateinit var adapter: AnnotationAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setSupportActionBar(binding.toolbar)

        setupRecyclerView()
        setupTabs()
        setupSearch()
        setupFilters()
        observeData()
        checkPermissions()
    }

    // TRACE: setupRecyclerView() → creates adapter with click/delete handlers →
    //        attaches to recyclerView with LinearLayoutManager.
    private fun setupRecyclerView() {
        adapter = AnnotationAdapter(
            onItemClick = { ann ->
                startActivity(Intent(this, NoteDetailActivity::class.java).apply {
                    putExtra("annotation", ann)
                })
            },
            onDeleteClick = { ann ->
                AlertDialog.Builder(this)
                    .setTitle("Delete note")
                    .setMessage("Delete note for \"${ann.chatName}\"? This cannot be undone.")
                    .setPositiveButton("Delete") { _, _ ->
                        vm.delete(ann)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        )
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter
    }

    // TRACE: setupTabs() → tab buttons switch the active filter in ViewModel.
    private fun setupTabs() {
        binding.tabAll.setOnClickListener { vm.setTab(DashboardViewModel.Tab.ALL) }
        binding.tabFollowUps.setOnClickListener { vm.setTab(DashboardViewModel.Tab.FOLLOWUPS) }
        binding.tabUrgent.setOnClickListener { vm.setTab(DashboardViewModel.Tab.URGENT) }
    }

    // TRACE: setupSearch() → SearchView query changes → vm.setSearch() → filtered flow re-emits.
    private fun setupSearch() {
        binding.searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?) = false
            override fun onQueryTextChange(newText: String?): Boolean {
                vm.setSearch(newText ?: "")
                return true
            }
        })
    }

    // TRACE: setupFilters() → status and priority spinners feed into vm.setStatusFilter() etc.
    private fun setupFilters() {
        binding.spinnerStatus.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                vm.setStatusFilter(binding.spinnerStatus.selectedItem?.toString() ?: "")
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
        binding.spinnerPriority.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) {
                vm.setPriorityFilter(binding.spinnerPriority.selectedItem?.toString() ?: "")
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
    }

    // TRACE: observeData() → collects filtered flow from ViewModel → submits to adapter.
    //        Also observes total count for toolbar subtitle.
    private fun observeData() {
        lifecycleScope.launch {
            vm.filteredAnnotations.collect { list ->
                adapter.submitList(list)
                binding.emptyState.visibility =
                    if (list.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
                binding.resultCount.text = "${list.size} notes"
            }
        }

        vm.totalCount.observe(this) { count ->
            supportActionBar?.subtitle = "$count total notes"
        }

        vm.activeTab.observe(this) { tab ->
            binding.tabAll.isSelected        = tab == DashboardViewModel.Tab.ALL
            binding.tabFollowUps.isSelected  = tab == DashboardViewModel.Tab.FOLLOWUPS
            binding.tabUrgent.isSelected     = tab == DashboardViewModel.Tab.URGENT
        }
    }

    // TRACE: checkPermissions() → checks overlay permission and accessibility service.
    //        Shows setup card if not granted. Starts OverlayService if both granted.
    private fun checkPermissions() {
        val overlayOk = Settings.canDrawOverlays(this)
        val accessOk  = isAccessibilityServiceEnabled()

        binding.setupCard.visibility =
            if (!overlayOk || !accessOk) android.view.View.VISIBLE else android.view.View.GONE

        binding.btnGrantOverlay.visibility    = if (!overlayOk) android.view.View.VISIBLE else android.view.View.GONE
        binding.btnGrantAccessibility.visibility = if (!accessOk) android.view.View.VISIBLE else android.view.View.GONE

        binding.btnGrantOverlay.setOnClickListener {
            startActivity(Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            ))
        }

        binding.btnGrantAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        if (overlayOk) {
            val si = Intent(this, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(si)
            } else {
                startService(si)
            }
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val service = "$packageName/com.waannotator.service.WAAAccessibilityService"
        return try {
            val enabled = Settings.Secure.getString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: ""
            enabled.split(":").any { it.equals(service, ignoreCase = true) }
        } catch (e: Exception) { false }
    }

    override fun onResume() {
        super.onResume()
        checkPermissions()
    }

    // ── Options menu (Export CSV) ─────────────────────────────────────────────

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.dashboard_menu, menu)
        return true
    }

    // TRACE: onOptionsItemSelected() → export_csv → vm.exportCsv() → write to cache file
    //        → share via FileProvider intent.
    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == R.id.action_export_csv) {
            exportCsv()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    private fun exportCsv() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val csv = vm.exportCsv()
                val ts  = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
                val file = File(cacheDir, "waa_export_$ts.csv")
                file.writeText(csv)
                val uri = FileProvider.getUriForFile(
                    this@DashboardActivity, "$packageName.fileprovider", file
                )
                withContext(Dispatchers.Main) {
                    startActivity(Intent.createChooser(
                        Intent(Intent.ACTION_SEND).apply {
                            type = "text/csv"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }, "Export notes as CSV"
                    ))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@DashboardActivity, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
