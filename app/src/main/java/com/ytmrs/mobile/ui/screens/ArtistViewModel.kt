package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.ArtistDetail
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ArtistUiState(
    val loading: Boolean = false,
    val detail: ArtistDetail? = null,
    val error: String? = null,
)

class ArtistViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = (application as YtmApp).repository

    private val _state = MutableStateFlow(ArtistUiState())
    val state: StateFlow<ArtistUiState> = _state.asStateFlow()

    private var currentKey: String? = null
    private var lastUrl: String? = null
    private var lastName: String = ""

    fun load(url: String?, name: String, force: Boolean = false) {
        val key = url ?: name
        if (!force && key == currentKey && _state.value.detail != null) return
        currentKey = key
        lastUrl = url
        lastName = name
        _state.value = ArtistUiState(loading = true)
        viewModelScope.launch {
            runCatching { repository.artist(url, name) }
                .onSuccess { detail ->
                    if (currentKey == key) _state.value = ArtistUiState(detail = detail)
                }
                .onFailure { error ->
                    if (currentKey == key) {
                        _state.value = ArtistUiState(
                            error = error.message ?: str(R.string.could_not_load_the_artist),
                        )
                    }
                }
        }
    }

    fun retry() {
        if (lastName.isNotBlank()) load(lastUrl, lastName, force = true)
    }

    fun clear() {
        currentKey = null
        lastUrl = null
        lastName = ""
        _state.value = ArtistUiState()
    }
}
