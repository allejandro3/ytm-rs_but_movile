package com.ytmrs.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ytmrs.mobile.data.Account
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Two ways in, both of which actually leave a usable state behind:
 *
 * 1. A Google account: pasting the `Cookie:` header of a session started in a real browser.
 *    There is no one-tap Google button because Google does not accept third-party credentials
 *    (OAuth tokens are for the app's own backend, not for InnerTube, which wants browser cookies
 *    signed with SAPISIDHASH). The embedded WebView used to be offered; it only worked when
 *    Google allowed it and is gone now.
 * 2. A local guest profile: no account, no cookies, everything — library and the last home
 *    feed — kept on the phone.
 */
@Composable
fun LoginScreen(
    onClose: () -> Unit,
    onLoggedIn: (String) -> Unit,
    onContinueAsGuest: () -> Unit,
    // Cookies shared into the app (ACTION_SEND) or detected on the clipboard land here.
    initialText: String = "",
    // Asks YouTube whether the pasted cookies work. A failed Result means it could not be
    // asked, not that the cookies are wrong.
    verifyCookies: suspend (String) -> Result<Account?> = { Result.success(null) },
) {
    var signingIn by remember { mutableStateOf(false) }
    // The session Google's window ended in, on its way to being checked like a pasted one.
    var captured by remember { mutableStateOf<String?>(null) }
    if (signingIn) {
        GoogleSignInWindow(
            onSession = {
                captured = it
                signingIn = false
            },
            onClose = { signingIn = false },
        )
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            Column(Modifier.weight(1f)) {
                Text("Sign in", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Google account or guest mode",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            GoogleAccountSection(
                initialText = initialText,
                verifyCookies = verifyCookies,
                onLoggedIn = onLoggedIn,
                captured = captured,
                onSignIn = {
                    captured = null
                    signingIn = true
                },
            )
            Spacer(Modifier.height(24.dp))
            HorizontalDivider()
            Spacer(Modifier.height(24.dp))
            GuestSection(onContinueAsGuest = onContinueAsGuest)
            Spacer(Modifier.height(20.dp))
        }
    }
}

/** The account doors: Google's own sign-in window, or a browser session pasted into the app. */
@Composable
private fun GoogleAccountSection(
    initialText: String,
    verifyCookies: suspend (String) -> Result<Account?>,
    onLoggedIn: (String) -> Unit,
    captured: String?,
    onSignIn: () -> Unit,
) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    var error by remember { mutableStateOf<String?>(null) }
    // The tutorial opens on the phone steps, because that is where the app runs; the desktop
    // route stays one tap away for people who find it easier with a keyboard.
    var showDesktop by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    // A session YouTube could not be asked about (offline) but the user may still save.
    var unchecked by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    // Ask YouTube before storing anything: a session that does not work must be told apart
    // from a working one, and from one that could not be checked, without waiting for the
    // first request to fail.
    suspend fun check(session: String, refused: String) {
        error = null
        unchecked = null
        checking = true
        val result = verifyCookies(session)
        checking = false
        result.fold(
            onSuccess = { account ->
                if (account != null) {
                    onLoggedIn(session)
                } else {
                    unchecked = session
                    error = refused
                }
            },
            onFailure = {
                unchecked = session
                error = "Could not verify the session (offline?). " +
                    "You can save it anyway."
            },
        )
    }

    LaunchedEffect(captured) {
        captured?.let {
            check(it, "YouTube did not recognize the session. Sign in again or paste the cookies.")
        }
    }

    // The usual path now is copying the cookies and opening this screen: when the clipboard
    // already holds a session, it is filled in instead of asking for a long-press paste.
    LaunchedEffect(Unit) {
        if (text.isNotBlank()) return@LaunchedEffect
        val clip = clipboard.getText()?.text?.trim().orEmpty()
        if (clip.isNotBlank() && looksLikeSession(normalizePastedCookies(clip))) {
            text = clip
        }
    }

    Text(
        "With your Google account",
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        "Home is personalized based on what you listen to, and songs that require " +
            "an account become playable. Google's page opens inside the app, which only stores the " +
            "YouTube session, never your password.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    Button(
        onClick = onSignIn,
        enabled = !checking,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (checking) "Checking…" else "Sign in with Google")
    }
    Spacer(Modifier.height(18.dp))
    Text(
        "Google won't let you sign in there? Bring your browser session",
        style = MaterialTheme.typography.titleSmall,
    )
    Spacer(Modifier.height(14.dp))

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                if (showDesktop) "From a computer" else "From your phone",
                style = MaterialTheme.typography.titleSmall,
            )
            if (showDesktop) {
                Step(1, "On your computer, open music.youtube.com and sign in to your account.")
                Step(
                    2,
                    "Press F12 and go to the Network tab. Reload the page so the " +
                        "requests show up.",
                )
                Step(
                    3,
                    "Open a request to music.youtube.com and copy the “Cookie” header from the " +
                        "request headers.",
                )
                Step(4, "Send that text to your phone with a note and paste it below.")
            } else {
                Step(
                    1,
                    "Install Firefox for Android from the Play Store. Chrome for Android does not " +
                        "support extensions, so it won't work for this step.",
                )
                Step(
                    2,
                    "Add the Cookie-Editor extension (free and open source) from " +
                        "addons.mozilla.org. Session cookies are hidden from the browser, " +
                        "but the extension can read them.",
                )
                Step(
                    3,
                    "Open music.youtube.com in Firefox and sign in to your account.",
                )
                Step(
                    4,
                    "With that page open, open Cookie-Editor and choose Export → Header string " +
                        "(JSON works too).",
                )
                Step(5, "Copy all the text and paste it below.")
            }
        }
    }
    TextButton(
        onClick = { showDesktop = !showDesktop },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        Text(
            if (showDesktop) "Show the steps for the phone"
            else "I'd rather use a computer",
        )
    }
    Spacer(Modifier.height(6.dp))

    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            error = null
            unchecked = null
        },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp),
        label = { Text("Cookie or Cookie-Editor export") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        isError = error != null,
        minLines = 4,
        enabled = !checking,
    )
    if (error != null) {
        Spacer(Modifier.height(6.dp))
        Text(
            error.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (unchecked != null) {
        // The check failed for a reason other than "these cookies are wrong" (or YouTube
        // itself did not recognise them): let the user keep the session anyway.
        TextButton(onClick = { unchecked?.let(onLoggedIn) }) {
            Text("Save without checking")
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(
        onClick = {
            val clip = clipboard.getText()?.text?.trim().orEmpty()
            if (clip.isBlank()) {
                error = "The clipboard is empty: copy the cookies first."
            } else {
                text = clip
                error = null
                unchecked = null
            }
        },
        enabled = !checking,
    ) {
        Text("Paste from clipboard")
    }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = {
                val session = normalizePastedCookies(text)
                when {
                    session == null -> error =
                        "Paste the Cookie header or the JSON exported by Cookie-Editor."
                    !looksLikeSession(session) -> error =
                        "That header does not contain YouTube session cookies (SID/HSID " +
                            "and SAPISID)."
                    else -> scope.launch {
                        check(
                            session,
                            "YouTube did not recognize these cookies. Export them again with " +
                                "music.youtube.com open and signed in.",
                        )
                    }
                }
            },
            enabled = !checking,
        ) {
            if (checking) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .height(18.dp)
                        .width(18.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text("Checking…")
            } else {
                Text("Save session")
            }
        }
        Spacer(Modifier.width(8.dp))
        TextButton(
            onClick = {
                text = ""
                error = null
                unchecked = null
            },
            enabled = !checking,
        ) {
            Text("Clear")
        }
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "Paste the cookies only on this screen: anyone with that text can get into your " +
            "account. If they expire and Home stops being personalized, export them again.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The no-account door: a local profile whose feed stays on the phone. */
@Composable
private fun GuestSection(onContinueAsGuest: () -> Unit) {
    Text(
        "Without a Google account",
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        "Enter as a guest and use the app with only what is stored on this phone: your " +
            "library, what you listen to and the last Home that loaded.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    OutlinedButton(
        onClick = onContinueAsGuest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Continue as guest")
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "The feed is saved on the phone: when you reopen the app, even without a connection, " +
            "it is still there. You can sign in with Google whenever you want from Settings.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** One numbered instruction of the cookie walkthrough. */
@Composable
private fun Step(number: Int, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Surface(
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shape = RoundedCornerShape(50),
            modifier = Modifier.width(24.dp),
        ) {
            Text(
                number.toString(),
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Turns whatever the user pasted into a plain `Cookie:` header. It accepts the three shapes
 * people actually get on a phone or a computer:
 *
 * - the `Cookie:` header itself (`name=value; name2=value2`),
 * - the JSON export of Cookie-Editor (`[{"name": ..., "value": ...}, ...]`),
 * - the same JSON wrapped in an object, for exports that put the list under `cookies`.
 */
private fun normalizePastedCookies(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    parseCookieJson(text)?.let { return it }
    // A header copied from DevTools can arrive with the "Cookie:" name on its own line.
    var header = text.lineSequence()
        .firstOrNull { it.trim().startsWith("Cookie:", ignoreCase = true) }
        ?: text
    header = header.trim()
    if (header.startsWith("Cookie:", ignoreCase = true)) {
        header = header.removePrefix("Cookie:").removePrefix(":").trim()
    }
    val pairs = header.split(";", "\n")
        .map { it.trim() }
        .filter { it.contains('=') && !it.startsWith("#") }
    return pairs
        .filter { pair ->
            // Only cookie pairs belong here; pasted JSON or headers would break the request.
            val name = pair.substringBefore('=')
            name.isNotBlank() && !name.contains(' ') && !name.contains('{') &&
                !pair.contains('\t') && pair.substringAfter('=').isNotBlank()
        }
        .distinctBy { it.substringBefore('=') }
        .joinToString("; ")
        .takeIf { it.isNotBlank() }
}

/** Reads Cookie-Editor's JSON export, or null when [raw] is not JSON. */
private fun parseCookieJson(raw: String): String? {
    if (!raw.startsWith("[") && !raw.startsWith("{")) return null
    val array = runCatching {
        if (raw.startsWith("[")) {
            JSONArray(raw)
        } else {
            JSONObject(raw).optJSONArray("cookies")
        }
    }.getOrNull() ?: return null
    val pairs = (0 until array.length()).mapNotNull { index ->
        val cookie = array.optJSONObject(index) ?: return@mapNotNull null
        val name = cookie.optString("name").trim()
        val value = cookie.optString("value")
        // An export may mix in cookies of other sites; only Google's identify a session.
        if (name.isBlank() || value.isBlank()) return@mapNotNull null
        if (!isGoogleCookieDomain(cookie.optString("domain"))) return@mapNotNull null
        "$name=$value"
    }
    return pairs
        .distinctBy { it.substringBefore('=') }
        .joinToString("; ")
        .takeIf { it.isNotBlank() }
}

/** Whether a cookie's `domain` belongs to Google or YouTube (empty means unknown). */
private fun isGoogleCookieDomain(domain: String): Boolean {
    val host = domain.trim().removePrefix(".").lowercase()
    if (host.isEmpty()) return true
    return host == "google.com" || host.endsWith(".google.com") ||
        host == "youtube.com" || host.endsWith(".youtube.com") ||
        host == "googleusercontent.com" || host.endsWith(".googleusercontent.com")
}

/** A YouTube session needs the signing cookie and the SID pair the browser keeps. */
internal fun looksLikeSession(header: String?): Boolean {
    if (header.isNullOrBlank()) return false
    val names = header.split(";").map { it.trim().substringBefore('=') }
    return names.any { it == "SAPISID" || it == "__Secure-3PAPISID" } &&
        names.any { it == "SID" || it == "__Secure-1PSID" || it == "__Secure-3PSID" }
}
