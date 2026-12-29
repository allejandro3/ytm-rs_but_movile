package com.ytmrs.mobile.data

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The local ("guest") way of using the app: no Google account, everything stays on the phone.
 *
 * It exists so choosing to use the app without an account is a decision the user makes once,
 * not a limbo the app keeps nudging them out of. The library was already local; the home feed
 * is now cached on disk too (see [FeedCache]), so a guest keeps the same feed between launches
 * and even without a connection.
 *
 * It is deliberately separate from [SessionStore]: signing out of Google must not delete the
 * guest profile, and a guest profile is not a YouTube session (it has no cookies).
 */
class LocalProfileStore(context: Context) {
    private val sp = context.getSharedPreferences("ytm_local_profile", Context.MODE_PRIVATE)

    private val _active = MutableStateFlow(sp.getBoolean(KEY_GUEST, false))
    val active: StateFlow<Boolean> = _active.asStateFlow()

    /** Name shown in Settings while the app runs as a guest. */
    val displayName: String = str(R.string.guest)

    fun activate() {
        sp.edit().putBoolean(KEY_GUEST, true).apply()
        _active.value = true
    }

    fun clear() {
        sp.edit().remove(KEY_GUEST).apply()
        _active.value = false
    }

    private companion object {
        const val KEY_GUEST = "guest"
    }
}
