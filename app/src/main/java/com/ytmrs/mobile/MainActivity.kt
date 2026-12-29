package com.ytmrs.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import com.ytmrs.mobile.data.parseMusicLink
import com.ytmrs.mobile.ui.YtmRoot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { YtmRoot() }
        // Recreated (a rotation, a theme change) it still holds the intent already dealt with.
        if (savedInstanceState == null) handleSharedIntent(intent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            lifecycleScope.launch {
                delay(1_200)
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedIntent(intent)
    }

    /**
     * What reaches the app from others: a YouTube Music link opened or shared, which opens
     * its song or page, or the text of "Compartir con…" from a browser (Cookie-Editor's share
     * action, a note app), which goes to the login screen to fill the field and check the
     * cookies. Only text is accepted; the app asks nobody for access to the share itself.
     */
    private fun handleSharedIntent(intent: Intent?) {
        val app = application as YtmApp
        when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString?.let(::parseMusicLink)?.let(app::offerLink)
            Intent.ACTION_SEND -> {
                if (intent.type?.startsWith("text/") != true) return
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
                if (text.isEmpty()) return
                val link = parseMusicLink(text)
                if (link != null) app.offerLink(link) else app.offerSharedCookieText(text)
            }
        }
    }
}
