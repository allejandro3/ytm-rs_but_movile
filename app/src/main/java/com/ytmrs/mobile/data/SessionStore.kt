package com.ytmrs.mobile.data

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.content.Context
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** The signed-in YouTube Music account, when there is one. */
data class Account(
    val name: String,
    val avatar: String?,
)

/**
 * Keeps the YouTube Music cookies and the public profile of the account. Cookies never leave
 * the device: they are sent to YouTube, are encrypted with a AndroidKeyStore key before being
 * written to SharedPreferences (see [CryptoBox]) and are erased on sign out.
 *
 * Two things keep the session from going stale:
 * - [mergeServerCookies] folds in the renewed cookies Google sends back in every response
 *   (the same thing the desktop app does with its Set-Cookie handling).
 * - [markRevoked] is called when Google answers 401/403: the session is dropped and
 *   [revoked] tells the UI to say so, instead of silently degrading to the anonymous feed.
 *
 * On top of the cookies, a session carries *which* identity it acts as — the same thing the
 * desktop app asks for in Settings › Account: [authUser] picks between the Google accounts
 * signed in in the browser, and [pageId] acts as one of that account's brand channels
 * (null means the account's own channel).
 */
class SessionStore(
    context: Context,
    /** The AndroidKeyStore only exists on a device: the tests read the cookies as they are. */
    private val decrypt: (String) -> String? = { CryptoBox.decrypt(it) },
) {
    private val sp = context.getSharedPreferences("ytm_session", Context.MODE_PRIVATE)

    private val _account = MutableStateFlow(loadAccount())
    val account: StateFlow<Account?> = _account.asStateFlow()

    private val _revoked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val revoked: SharedFlow<Unit> = _revoked.asSharedFlow()

    /** Raw `Cookie:` header for music.youtube.com, or null when signed out. */
    val cookies: String?
        get() = sp.getString(KEY_COOKIES, null)
            // Older builds stored the header as plain text, so a failed decrypt means "old".
            ?.let { decrypt(it) ?: it }
            ?.takeIf { it.isNotBlank() }

    val signedIn: Boolean
        get() = cookies != null

    /**
     * Called as soon as the pasted header yields a usable YouTube session. The identity starts
     * over: a cookie rotation must not keep a channel chosen for a previous account, and a
     * fresh login starts as its own channel.
     */
    fun signIn(raw: String) {
        saveCookies(raw)
        sp.edit()
            .remove(KEY_AUTH_USER)
            .remove(KEY_PAGE_ID)
            .remove(KEY_REVOKED_PENDING)
            .apply()
    }

    /** Rewrites the stored cookie header. Keeps the chosen identity. */
    fun saveCookies(raw: String) {
        sp.edit().putString(KEY_COOKIES, CryptoBox.encrypt(raw)).apply()
        _account.value = Account(
            name = sp.getString(KEY_NAME, null).orEmpty().ifBlank { str(R.string.google_account) },
            avatar = sp.getString(KEY_AVATAR, null),
        )
    }

    /** Which of the several Google accounts signed in the browser the calls belong to. */
    val authUser: Int
        get() = sp.getInt(KEY_AUTH_USER, 0)

    /** Brand channel being acted as, or null for the account's own channel. */
    val pageId: String?
        get() = sp.getString(KEY_PAGE_ID, null)?.takeIf { it.isNotBlank() }

    /** Chooses the Google login and brand channel every later request is sent as. */
    fun setIdentity(authUser: Int, pageId: String?) {
        if (!signedIn) return
        sp.edit()
            .putInt(KEY_AUTH_USER, authUser.coerceIn(0, 9))
            .putString(KEY_PAGE_ID, pageId?.takeIf { it.isNotBlank() })
            .apply()
    }

    fun updateProfile(name: String?, avatar: String?) {
        if (!signedIn) return
        val storedName = sp.getString(KEY_NAME, null)
        val storedAvatar = sp.getString(KEY_AVATAR, null)
        sp.edit()
            .putString(KEY_NAME, name?.takeIf { it.isNotBlank() } ?: storedName)
            .putString(KEY_AVATAR, avatar ?: storedAvatar)
            .apply()
        _account.value = Account(
            name = name?.takeIf { it.isNotBlank() } ?: storedName.orEmpty()
                .ifBlank { str(R.string.google_account) },
            avatar = avatar ?: storedAvatar,
        )
    }

    /**
     * Folds the `Set-Cookie` values of a response into the stored header: renewed cookies are
     * overwritten and deleted ones (empty value or Max-Age=0) are removed, so a rotated session
     * keeps working without asking the user for it again.
     */
    fun mergeServerCookies(setCookieHeaders: List<String>) {
        if (setCookieHeaders.isEmpty()) return
        val current = cookies ?: return
        val merged = LinkedHashMap<String, String>()
        for (pair in current.split(";")) {
            val trimmed = pair.trim()
            if (trimmed.isEmpty()) continue
            val name = trimmed.substringBefore('=').trim()
            if (name.isNotBlank()) merged[name] = trimmed.substringAfter('=')
        }
        for (header in setCookieHeaders) {
            val first = header.substringBefore(';').trim()
            if (!first.contains('=')) continue
            val name = first.substringBefore('=').trim()
            val value = first.substringAfter('=').trim()
            val attributes = header.substringAfter(';', missingDelimiterValue = "").lowercase()
            val expired = value.isEmpty() || attributes.contains("max-age=0")
            when {
                name.isBlank() -> Unit
                expired -> merged.remove(name)
                else -> merged[name] = value
            }
        }
        if (merged.isEmpty()) return
        val updated = merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val authStillThere = updated.contains("SAPISID=") ||
            updated.contains("__Secure-3PAPISID=")
        val sessionStillThere = updated.contains("SID=") ||
            updated.contains("__Secure-1PSID=") ||
            updated.contains("__Secure-3PSID=")
        if (authStillThere && sessionStillThere) {
            saveCookies(updated)
        }
    }

    /** Google rejected the session (rotation forced logout, password change, revocation). */
    fun markRevoked() {
        // Several in-flight requests can notice the same revocation. Only the first one has a
        // session to drop; the rest must be no-ops, or their signOut() would erase the notice
        // (and its pending flag) the first one just recorded.
        if (!signedIn) return
        signOut()
        // Remembered across restarts: the cookies are gone now, so without this flag the next
        // start would just look like a guest and the user would never learn why.
        sp.edit().putBoolean(KEY_REVOKED_PENDING, true).apply()
        _revoked.tryEmit(Unit)
    }

    /** Whether the last session ended because Google revoked it and it was not dealt with. */
    val revokedPending: Boolean
        get() = sp.getBoolean(KEY_REVOKED_PENDING, false)

    /** The revoked-session notice was seen or the user signed in again. */
    fun clearRevokedNotice() {
        sp.edit().remove(KEY_REVOKED_PENDING).apply()
    }

    fun signOut() {
        sp.edit().clear().apply()
        _account.value = null
    }

    private fun loadAccount(): Account? {
        if (cookies == null) return null
        return Account(
            name = sp.getString(KEY_NAME, null).orEmpty().ifBlank { str(R.string.google_account) },
            avatar = sp.getString(KEY_AVATAR, null),
        )
    }

    private companion object {
        const val KEY_COOKIES = "cookies"
        const val KEY_NAME = "name"
        const val KEY_AVATAR = "avatar"
        const val KEY_AUTH_USER = "auth_user"
        const val KEY_PAGE_ID = "page_id"
        const val KEY_REVOKED_PENDING = "revoked_pending"
    }
}