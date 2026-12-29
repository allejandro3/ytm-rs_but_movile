package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.SearchKind
import com.ytmrs.mobile.data.SearchResult
import com.ytmrs.mobile.data.Track
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    val kind: SearchKind = SearchKind.ALL,
    val results: List<SearchResult> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val hasSearched: Boolean = false,
)

class SearchViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as YtmApp).repository
    private val library = (application as YtmApp).library
    private val prefs = (application as YtmApp).prefs

    val searches: StateFlow<List<String>> = library.searches

    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
    private var suggestionJob: Job? = null
    private var requestId = 0

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
        requestSuggestions(query)
    }

    fun search(query: String = _state.value.query) {
        val q = query.trim()
        if (q.isEmpty()) return
        library.addSearch(q)
        suggestionJob?.cancel()
        val id = ++requestId
        _state.update {
            it.copy(
                query = q,
                loading = true,
                error = null,
                hasSearched = true,
                suggestions = emptyList(),
            )
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            runCatching { repository.search(q, _state.value.kind) }
                .onSuccess { results ->
                    if (id == requestId) {
                        // The content filter takes the explicit ones out of the results
                        // themselves: the list never offers them.
                        val shown = if (prefs.filterExplicit.value) {
                            results.filterNot { item ->
                                item is SearchResult.Song && item.track.isExplicit
                            }
                        } else {
                            results
                        }
                        _state.update { it.copy(results = shown, loading = false) }
                    }
                }
                .onFailure { error ->
                    if (id == requestId) {
                        _state.update {
                            it.copy(
                                loading = false,
                                error = error.message ?: str(R.string.search_failed_check_your_connection),
                            )
                        }
                    }
                }
        }
    }

    fun setKind(kind: SearchKind) {
        if (_state.value.kind == kind) return
        _state.update { it.copy(kind = kind) }
        if (_state.value.hasSearched) search(_state.value.query)
    }

    fun clear() {
        searchJob?.cancel()
        suggestionJob?.cancel()
        _state.value = SearchUiState()
    }

    private fun requestSuggestions(query: String) {
        suggestionJob?.cancel()
        if (query.length < 2) {
            _state.update { it.copy(suggestions = emptyList()) }
            return
        }
        suggestionJob = viewModelScope.launch {
            delay(250)
            runCatching { repository.suggestions(query) }
                .onSuccess { list ->
                    if (_state.value.query == query && !_state.value.hasSearched) {
                        _state.update { it.copy(suggestions = list.take(8)) }
                    }
                }
        }
    }
}
