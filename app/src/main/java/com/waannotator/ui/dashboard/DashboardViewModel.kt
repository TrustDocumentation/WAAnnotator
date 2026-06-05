package com.waannotator.ui.dashboard

import android.app.Application
import androidx.lifecycle.*
import com.waannotator.data.model.ChatAnnotation
import com.waannotator.data.repository.AnnotationRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class DashboardViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = AnnotationRepository(app)

    enum class Tab { ALL, FOLLOWUPS, URGENT }

    private val _activeTab    = MutableLiveData(Tab.ALL)
    private val _search       = MutableStateFlow("")
    private val _statusFilter = MutableStateFlow("")
    private val _priorityFilter = MutableStateFlow("")

    val activeTab: LiveData<Tab> = _activeTab
    val totalCount: LiveData<Int> = repo.getCountLive()

    // TRACE: filteredAnnotations → combines tab, search, status, priority filters.
    //        flatMapLatest on tab → picks the correct base flow.
    //        combine with search/status/priority → applies in-memory filters.
    //        Postcondition: emits filtered + sorted list on every param change.
    @OptIn(ExperimentalCoroutinesApi::class)
    val filteredAnnotations: StateFlow<List<ChatAnnotation>> =
        _activeTab.asFlow()
            .flatMapLatest { tab ->
                when (tab) {
                    Tab.ALL       -> repo.getAllFlow()
                    Tab.FOLLOWUPS -> repo.getFollowUpsFlow()
                    Tab.URGENT    -> repo.getUrgentFlow()
                }
            }
            .combine(_search) { list, query ->
                if (query.isBlank()) list
                else list.filter { ann ->
                    val haystack = listOf(
                        ann.title, ann.notes, ann.chatName, ann.project,
                        ann.quickBadge, ann.status, ann.tags
                    ).joinToString(" ").lowercase()
                    haystack.contains(query.lowercase())
                }
            }
            .combine(_statusFilter) { list, status ->
                if (status.isBlank() || status == "All") list
                else list.filter { it.status == status }
            }
            .combine(_priorityFilter) { list, priority ->
                if (priority.isBlank() || priority == "All") list
                else list.filter { it.priority == priority }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setTab(tab: Tab)               { _activeTab.value = tab }
    fun setSearch(query: String)       { _search.value = query }
    fun setStatusFilter(s: String)     { _statusFilter.value = s }
    fun setPriorityFilter(p: String)   { _priorityFilter.value = p }

    fun delete(ann: ChatAnnotation) = viewModelScope.launch { repo.delete(ann) }

    suspend fun exportCsv(): String = repo.exportCsv()
}

class DashboardViewModelFactory(private val app: Application) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        @Suppress("UNCHECKED_CAST")
        return DashboardViewModel(app) as T
    }
}
