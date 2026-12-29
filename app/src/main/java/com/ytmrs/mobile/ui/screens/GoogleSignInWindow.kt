package com.ytmrs.mobile.ui.screens

import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

private const val SIGN_IN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube" +
        "&continue=https%3A%2F%2Fmusic.youtube.com%2F"
private const val HOME_HOST = "music.youtube.com"

/**
 * Google's own sign-in page in the system WebView, as the desktop client does it: it waits
 * until the flow lands on YouTube Music and hands its session cookies over.
 *
 * What is typed goes to Google's page and nowhere else; the app only reads YouTube's cookies
 * once signed in, and the window's own copy of them is erased when it closes. The WebView says
 * what it is: Google may refuse it, and then pasting the session is still there.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleSignInWindow(
    onSession: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var host by remember { mutableStateOf("accounts.google.com") }
    var loading by remember { mutableStateOf(true) }
    var web by remember { mutableStateOf<WebView?>(null) }
    val currentOnSession by rememberUpdatedState(onSession)

    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: onClose() }

    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, contentDescription = str(R.string.close_sign_in))
            }
            Column(Modifier.weight(1f)) {
                Text(str(R.string.sign_in_with_google), style = MaterialTheme.typography.titleMedium)
                // Whose page this is: nobody should type a password without seeing it.
                Text(
                    host,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    webViewClient = object : WebViewClient() {
                        private var handedOver = false

                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest,
                        ): Boolean = request.url.scheme != "https"

                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            loading = true
                            host = Uri.parse(url).host.orEmpty()
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            loading = false
                            if (handedOver || Uri.parse(url).host != HOME_HOST) return
                            // Landing here signed out also ends up in this method: only a
                            // signed-in session has the session cookies.
                            val cookies = CookieManager.getInstance().getCookie("https://$HOME_HOST")
                            if (!looksLikeSession(cookies)) return
                            handedOver = true
                            currentOnSession(cookies)
                        }
                    }
                    web = this
                    CookieManager.getInstance().removeAllCookies { loadUrl(SIGN_IN_URL) }
                }
            },
            onRelease = { view ->
                web = null
                view.stopLoading()
                view.clearCache(true)
                view.destroy()
                CookieManager.getInstance().apply {
                    removeAllCookies(null)
                    flush()
                }
                WebStorage.getInstance().deleteAllData()
            },
        )
    }
}
