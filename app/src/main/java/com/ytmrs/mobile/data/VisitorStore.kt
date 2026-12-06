package com.ytmrs.mobile.data

import android.content.Context

/**
 * The anonymous browsing identity YouTube hands out to clients with no account: a
 * `visitorData` token that travels in `context.client.visitorData` and in the
 * `X-Goog-Visitor-Id` header, exactly as YouTube's own web client sends it.
 *
 * It belongs to the device, not to the session, so it survives signing out: it is what makes
 * anonymous answers stable from one request to the next (logged-out continuations come back
 * reliably with it, and repeatedly showing up with no identity at all is what gets a client
 * throttled). Only a server-issued token is stored — echoing `responseContext.visitorData` or
 * minting one on the `visitor_id` endpoint — because a locally generated protobuf may not bind
 * to the attestation tokens YouTube issues for playback.
 */
class VisitorStore(context: Context) {
    private val sp = context.getSharedPreferences("ytm_visitor", Context.MODE_PRIVATE)

    val data: String?
        get() = sp.getString(KEY_DATA, null)?.takeIf { it.isNotBlank() }

    /** Stores the token, ignoring repeats and blanks so a decode failure cannot erase a good one. */
    fun save(value: String?) {
        val clean = value?.trim()
        if (clean.isNullOrBlank() || clean == data) return
        sp.edit().putString(KEY_DATA, clean).apply()
    }

    private companion object {
        const val KEY_DATA = "visitor_data"
    }
}