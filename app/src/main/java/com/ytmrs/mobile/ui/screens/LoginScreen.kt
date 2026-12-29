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
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Volver")
            }
            Column(Modifier.weight(1f)) {
                Text("Iniciar sesión", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Cuenta de Google o modo invitado",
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
                error = "No se pudo comprobar la sesión (¿sin conexión?). " +
                    "Puedes guardarla igualmente."
            },
        )
    }

    LaunchedEffect(captured) {
        captured?.let {
            check(it, "YouTube no reconoció la sesión. Vuelve a iniciarla o pega las cookies.")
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
        "Con tu cuenta de Google",
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        "El Inicio se personaliza según lo que escuchas y se abren las canciones que necesitan " +
            "cuenta. Se abre la página de Google dentro de la app, que solo guarda la sesión " +
            "de YouTube, nunca tu contraseña.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    Button(
        onClick = onSignIn,
        enabled = !checking,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (checking) "Comprobando…" else "Iniciar sesión con Google")
    }
    Spacer(Modifier.height(18.dp))
    Text(
        "¿Google no te deja entrar ahí? Trae la sesión de tu navegador",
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
                if (showDesktop) "Desde un ordenador" else "Desde el móvil",
                style = MaterialTheme.typography.titleSmall,
            )
            if (showDesktop) {
                Step(1, "En el ordenador, abre music.youtube.com e inicia sesión con tu cuenta.")
                Step(
                    2,
                    "Pulsa F12 y ve a la pestaña Red (Network). Recarga la página para que " +
                        "aparezcan las peticiones.",
                )
                Step(
                    3,
                    "Abre una petición a music.youtube.com y copia la cabecera «Cookie» de los " +
                        "encabezados de la solicitud.",
                )
                Step(4, "Pasa ese texto al teléfono con una nota y pégalo aquí abajo.")
            } else {
                Step(
                    1,
                    "Instala Firefox para Android desde Play Store. Chrome para Android no " +
                        "admite extensiones, así que no sirve para este paso.",
                )
                Step(
                    2,
                    "Añade la extensión Cookie-Editor (gratuita y de código abierto) desde " +
                        "addons.mozilla.org. Las cookies de sesión están ocultas al navegador, " +
                        "pero la extensión sí puede leerlas.",
                )
                Step(
                    3,
                    "Abre music.youtube.com en Firefox e inicia sesión con tu cuenta.",
                )
                Step(
                    4,
                    "Con esa página abierta, abre Cookie-Editor y elige Exportar → Header string " +
                        "(también vale JSON).",
                )
                Step(5, "Copia todo el texto y pégalo aquí abajo.")
            }
        }
    }
    TextButton(
        onClick = { showDesktop = !showDesktop },
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        Text(
            if (showDesktop) "Ver los pasos para el móvil"
            else "Prefiero usar un ordenador",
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
        label = { Text("Cookie o exportación de Cookie-Editor") },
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
            Text("Guardar sin comprobar")
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(
        onClick = {
            val clip = clipboard.getText()?.text?.trim().orEmpty()
            if (clip.isBlank()) {
                error = "El portapapeles está vacío: copia primero las cookies."
            } else {
                text = clip
                error = null
                unchecked = null
            }
        },
        enabled = !checking,
    ) {
        Text("Pegar del portapapeles")
    }
    Spacer(Modifier.height(12.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Button(
            onClick = {
                val session = normalizePastedCookies(text)
                when {
                    session == null -> error =
                        "Pega la cabecera Cookie o el JSON exportado por Cookie-Editor."
                    !looksLikeSession(session) -> error =
                        "Esa cabecera no contiene cookies de sesión de YouTube (SID/HSID " +
                            "y SAPISID)."
                    else -> scope.launch {
                        check(
                            session,
                            "YouTube no reconoció estas cookies. Vuelve a exportarlas con " +
                                "music.youtube.com abierto y la sesión iniciada.",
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
                Text("Comprobando…")
            } else {
                Text("Guardar sesión")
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
            Text("Limpiar")
        }
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "Pega las cookies solo en esta pantalla: quien tenga ese texto puede entrar en tu " +
            "cuenta. Si caducan y el Inicio deja de salir personalizado, vuelve a exportarlas.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The no-account door: a local profile whose feed stays on the phone. */
@Composable
private fun GuestSection(onContinueAsGuest: () -> Unit) {
    Text(
        "Sin cuenta de Google",
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        "Entra como invitado y usa la app solo con lo que se guarda en este teléfono: tu " +
            "biblioteca, lo que escuchas y el último Inicio que se cargó.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(12.dp))
    OutlinedButton(
        onClick = onContinueAsGuest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Entrar como invitado")
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "El feed se guarda en el teléfono: al volver a abrir la app, aunque no haya conexión, " +
            "sigue ahí. Puedes iniciar sesión con Google cuando quieras desde Ajustes.",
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
