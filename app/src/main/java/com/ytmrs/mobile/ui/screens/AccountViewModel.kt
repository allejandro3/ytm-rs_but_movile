package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.AccountChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** State of the "which channel do I act as" dialog: what YouTube answered and what is chosen. */
data class ChannelsUi(
    val channels: List<AccountChannel> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val authUser: Int = 0,
    /** True when the calls are sent as a brand channel instead of the account's own one. */
    val actingAsBrand: Boolean = false,
)

/**
 * Lists the channels a signed-in session can act as and applies the chosen one. Acting as a
 * brand channel changes which library the home feed comes from, so caches are dropped on the
 * way and [selection] is bumped so the screens showing that feed load it again.
 */
class AccountViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as YtmApp
    private val repository = app.repository
    private val session = app.session

    private val _ui = MutableStateFlow(
        ChannelsUi(authUser = session.authUser, actingAsBrand = session.pageId != null),
    )
    val ui: StateFlow<ChannelsUi> = _ui.asStateFlow()

    /** Counts identity changes; observers refresh what depends on the signed-in account. */
    private val _selection = MutableStateFlow(0)
    val selection: StateFlow<Int> = _selection.asStateFlow()

    /** Asks YouTube for the channels. Re-runnable, so the dialog can retry. */
    fun loadChannels() {
        if (_ui.value.loading) return
        if (!session.signedIn) {
            _ui.value = ChannelsUi(authUser = session.authUser, error = str(R.string.not_signed_in))
            return
        }
        _ui.update {
            it.copy(
                loading = true,
                error = null,
                // Re-read the stored identity: a sign-out and sign-in in between leaves the
                // previously chosen chips stale.
                authUser = session.authUser,
                actingAsBrand = session.pageId != null,
            )
        }
        viewModelScope.launch {
            val channels = repository.accountChannels()
            _ui.update { current ->
                current.copy(
                    channels = channels,
                    loading = false,
                    error = if (channels.isEmpty()) {
                        str(R.string.google_did_not_return_any_channel_check)
                    } else {
                        null
                    },
                )
            }
        }
    }

    /** Acts as [channel] from the next request on. */
    fun select(channel: AccountChannel) {
        repository.selectChannel(channel)
        _ui.update { it.copy(authUser = session.authUser, actingAsBrand = channel.isBrand) }
        _selection.update { count -> count + 1 }
    }

    /** Acts as the Google login number [index] (0 is the first one signed in). */
    fun selectAuthUser(index: Int) {
        if (index == session.authUser) return
        repository.selectAuthUser(index)
        _ui.update { it.copy(authUser = index) }
        _selection.update { count -> count + 1 }
    }
}