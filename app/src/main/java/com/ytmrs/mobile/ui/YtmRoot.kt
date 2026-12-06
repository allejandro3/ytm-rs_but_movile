package com.ytmrs.mobile.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ytmrs.mobile.YtmApp
import com.ytmrs.mobile.data.Collection
import com.ytmrs.mobile.data.DownloadEntry
import com.ytmrs.mobile.data.Track
import com.ytmrs.mobile.data.localPlaylistIdOf
import com.ytmrs.mobile.playback.DownloadService
import com.ytmrs.mobile.playback.PlayerViewModel
import com.ytmrs.mobile.ui.components.DownloadUi
import com.ytmrs.mobile.ui.components.MiniPlayer
import com.ytmrs.mobile.ui.components.TrackRowActions
import com.ytmrs.mobile.ui.screens.AccountViewModel
import com.ytmrs.mobile.ui.screens.AddToPlaylistDialog
import com.ytmrs.mobile.ui.screens.ArtistScreen
import com.ytmrs.mobile.ui.screens.ArtistViewModel
import com.ytmrs.mobile.ui.screens.CollectionScreen
import com.ytmrs.mobile.ui.screens.CollectionViewModel
import com.ytmrs.mobile.ui.screens.HomeScreen
import com.ytmrs.mobile.ui.screens.HomeViewModel
import com.ytmrs.mobile.ui.screens.LibraryScreen
import com.ytmrs.mobile.ui.screens.LibraryViewModel
import com.ytmrs.mobile.ui.screens.LoginScreen
import com.ytmrs.mobile.ui.screens.PlayerScreen
import com.ytmrs.mobile.ui.screens.PlaylistsViewModel
import com.ytmrs.mobile.ui.screens.QueueSheet
import com.ytmrs.mobile.ui.screens.SearchScreen
import com.ytmrs.mobile.ui.screens.SearchViewModel
import com.ytmrs.mobile.ui.screens.SettingsScreen
import com.ytmrs.mobile.ui.theme.YtmTheme
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

@Composable
fun YtmRoot() {
    val context = LocalContext.current
    val app = context.applicationContext as YtmApp

    val themeMode by app.prefs.themeMode.collectAsStateWithLifecycle()
    val accent by app.prefs.accent.collectAsStateWithLifecycle()
    val account by app.session.account.collectAsStateWithLifecycle()
    val guest by app.localProfile.active.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    YtmTheme(themeMode = themeMode, accentHex = accent) {
        val homeViewModel: HomeViewModel = viewModel()
        val searchViewModel: SearchViewModel = viewModel()
        val libraryViewModel: LibraryViewModel = viewModel()
        val collectionViewModel: CollectionViewModel = viewModel()
        val artistViewModel: ArtistViewModel = viewModel()
        val playerViewModel: PlayerViewModel = viewModel()
        val accountViewModel: AccountViewModel = viewModel()

        val channelsUi by accountViewModel.ui.collectAsStateWithLifecycle()

        // Acting as another channel or Google login changes whose feed this is: drop the
        // cached one and load it again. The first value is the initial state, not a change.
        LaunchedEffect(Unit) {
            accountViewModel.selection.drop(1).collect {
                app.repository.onSessionChanged()
                app.librarySync.onSessionChanged()
                homeViewModel.refresh(force = true)
                libraryViewModel.sync()
            }
        }

        val playerState by playerViewModel.state.collectAsStateWithLifecycle()
        val liked by playerViewModel.liked.collectAsStateWithLifecycle()
        val lyricsState by playerViewModel.lyrics.collectAsStateWithLifecycle()
        val autoplayOn by playerViewModel.autoplay.collectAsStateWithLifecycle()
        val filterExplicit by app.prefs.filterExplicit.collectAsStateWithLifecycle()
        val equalizerEnabled by app.prefs.equalizerEnabled.collectAsStateWithLifecycle()
        val equalizerPreset by app.prefs.equalizerPreset.collectAsStateWithLifecycle()
        val loudnessNormalization by app.prefs.loudnessNormalization.collectAsStateWithLifecycle()
        val equalizerPresets by playerViewModel.equalizerPresets.collectAsStateWithLifecycle()
        val currentTrack = playerState.current

        val downloadedSongs by app.downloads.songs.collectAsStateWithLifecycle()
        val downloadProgress by app.downloads.progress.collectAsStateWithLifecycle()
        val downloads = remember(downloadedSongs, downloadProgress) {
            DownloadUi(
                downloadedIds = downloadedSongs.map { it.id }.toSet(),
                progress = downloadProgress,
            )
        }
        val onDownload: (Track) -> Unit = { DownloadService.start(context, listOf(it)) }
        val onCancelDownload: (Track) -> Unit = { app.downloads.cancelDownload(it.id) }
        val onRemoveDownload: (Track) -> Unit = { libraryViewModel.removeDownload(it.id) }
        val onDownloadAll: (List<Track>) -> Unit = { DownloadService.start(context, it) }
        val onCancelAll: (List<Track>) -> Unit = { app.downloads.cancelAll(it) }
        val onRemoveAll: (List<Track>) -> Unit = { app.downloads.removeAll(it) }

        var tab by rememberSaveable { mutableIntStateOf(0) }
        var collectionUrl by rememberSaveable { mutableStateOf<String?>(null) }
        var artistUrl by rememberSaveable { mutableStateOf<String?>(null) }
        var artistName by rememberSaveable { mutableStateOf<String?>(null) }
        var showSettings by rememberSaveable { mutableStateOf(false) }
        var showLogin by rememberSaveable { mutableStateOf(false) }
        // Set when Google has revoked the session, so the banner offering to sign in again
        // stays until it is dealt with instead of passing by as a snackbar. The flag is kept
        // on disk, because revoking the session also deletes the cookies: a restart right
        // after it would otherwise look like a normal guest profile.
        var sessionExpired by rememberSaveable { mutableStateOf(app.session.revokedPending) }
        var showPlayer by rememberSaveable { mutableStateOf(false) }
        var showQueue by remember { mutableStateOf(false) }
        var showLyrics by remember { mutableStateOf(false) }
        var searchFocusRequest by remember { mutableIntStateOf(0) }

        // Cookies shared into the app open the login screen with the field already filled.
        // Kept out of rememberSaveable on purpose: the pasted session must not be written to
        // the saved instance state on disk.
        val sharedCookieText by app.sharedCookieText.collectAsStateWithLifecycle()
        var loginPrefill by remember { mutableStateOf("") }
        LaunchedEffect(sharedCookieText) {
            val shared = sharedCookieText ?: return@LaunchedEffect
            loginPrefill = shared
            sessionExpired = false
            showSettings = false
            showLogin = true
            app.consumeSharedCookieText()
        }

        val play: (List<Track>, Int) -> Unit = { tracks, index ->
            playerViewModel.playTracks(tracks, index)
            // Pressing a song unfolds it: the player opens full screen with it, as when
            // tapping a recently played card on Inicio.
            showPlayer = true
        }
        val playlistsViewModel: PlaylistsViewModel = viewModel()
        val picker by playlistsViewModel.picker.collectAsStateWithLifecycle()
        // Songs the ⋮ menu is adding to a playlist, taken one at a time.
        var addingTracks by remember { mutableStateOf<List<Track>?>(null) }

        val context = LocalContext.current
        val coroutineScope = rememberCoroutineScope()

        /** The export waiting for the Android 8/9 storage permission, when it is asked. */
        var pendingExport by remember { mutableStateOf<DownloadEntry?>(null) }

        fun exportEntry(entry: DownloadEntry) {
            val result = app.downloads.exportToPublicMusic(context, entry)
            coroutineScope.launch {
                snackbarHostState.showSnackbar(
                    when (result) {
                        com.ytmrs.mobile.data.ExportResult.EXPORTED -> "Exportado a Música/YTM"
                        com.ytmrs.mobile.data.ExportResult.ALREADY_THERE -> "Ya estaba en Música/YTM"
                        com.ytmrs.mobile.data.ExportResult.FAILED -> "No se pudo exportar la canción"
                    },
                )
            }
        }

        // Android 8 and 9 cannot write into shared storage without the permission, and it is
        // asked at the moment of exporting, with the reason in the snackbar. From Android 10
        // on the app asks MediaStore for the file and there is nothing to ask.
        val exportPermission = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            val entry = pendingExport
            pendingExport = null
            if (granted && entry != null) {
                exportEntry(entry)
            } else if (entry != null) {
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(
                        "Sin permiso de almacenamiento no se puede exportar en Android 8 y 9.",
                    )
                }
            }
        }

        val actions = remember(playerViewModel, playlistsViewModel, context, coroutineScope) {
            TrackRowActions(
                onPlayNext = playerViewModel::playNext,
                onEnqueue = playerViewModel::enqueue,
                onStartRadio = playerViewModel::startRadio,
                onAddToPlaylist = { track ->
                    addingTracks = listOf(track)
                    playlistsViewModel.openPicker(listOf(track))
                },
                onExportDownload = { track ->
                    val entry = app.downloads.metadataFor(track.id)
                    if (entry == null) {
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar("Debes descargar la canción antes de exportarla")
                        }
                        return@TrackRowActions
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        exportEntry(entry)
                    } else {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            exportEntry(entry)
                        } else {
                            pendingExport = entry
                            exportPermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        }
                    }
                },
            )
        }

        // A session that Google revokes (forced logout, password change) must not pass
        // unnoticed: keep a banner on screen with the way back in, and fall back to the
        // anonymous feed meanwhile.
        LaunchedEffect(Unit) {
            app.session.revoked.collect {
                sessionExpired = true
                app.repository.onSessionChanged()
                app.librarySync.onSessionChanged()
                homeViewModel.refresh(force = true)
            }
        }

        // One check per app start, so a session Google already ended is reported instead of
        // quietly showing the anonymous feed. A session the network can't confirm is kept.
        LaunchedEffect(Unit) {
            if (!app.session.signedIn) return@LaunchedEffect
            scope.launch {
                if (app.repository.validateSession() == false) {
                    sessionExpired = true
                    app.repository.onSessionChanged()
                    app.librarySync.onSessionChanged()
                    homeViewModel.refresh(force = true)
                }
            }
        }

        // Every change to the queue says so once, and a removal or a clear offers Undo, as
        // the desktop client does. collectLatest keeps a new change from waiting for the
        // previous message to time out.
        LaunchedEffect(Unit) {
            playerViewModel.queueEdit.collectLatest { edit ->
                edit ?: return@collectLatest
                val result = snackbarHostState.showSnackbar(
                    message = edit.message,
                    actionLabel = if (edit.canUndo) "Deshacer" else null,
                )
                if (result == SnackbarResult.ActionPerformed) playerViewModel.undoLastQueueChange()
                playerViewModel.consumeQueueEdit()
            }
        }

        val openCollection: (Collection) -> Unit = { collection ->
            collectionUrl = collection.url
        }

        /** The id of the phone's own playlist that is open, when it is one of them. */
        val collectionLocalId = collectionUrl?.let { localPlaylistIdOf(it) }

        val openArtist: (String, String?) -> Unit = { name, url ->
            artistName = name
            artistUrl = url
        }

        val closeArtist: () -> Unit = {
            artistName = null
            artistUrl = null
            artistViewModel.clear()
        }

        val openSearch: (String?) -> Unit = { query ->
            tab = 1
            // Any open artist or collection page has to go away, otherwise it would keep
            // covering the search tab the user just asked for.
            collectionUrl = null
            collectionViewModel.clear()
            closeArtist()
            if (query != null) searchViewModel.search(query)
            searchFocusRequest++
        }

        LaunchedEffect(collectionUrl) {
            collectionUrl?.let(collectionViewModel::load)
        }

        LaunchedEffect(artistUrl, artistName) {
            artistName?.let { artistViewModel.load(artistUrl, it) }
        }

        BackHandler(enabled = collectionUrl != null || artistName != null) {
            when {
                collectionUrl != null -> {
                    collectionUrl = null
                    collectionViewModel.clear()
                }
                else -> closeArtist()
            }
        }
        BackHandler(enabled = showSettings) { showSettings = false }
        BackHandler(enabled = showLogin) { showLogin = false }
        BackHandler(enabled = showPlayer && currentTrack != null) { showPlayer = false }
        BackHandler(enabled = showLyrics) { showLyrics = false }
        // Closing the player must also take its lyrics with it.
        LaunchedEffect(showPlayer) { if (!showPlayer) showLyrics = false }

        Box(Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (collectionUrl == null && artistName == null && !showSettings && !showLogin) {
                        Column {
                            MiniPlayer(
                                state = playerState,
                                onOpen = { showPlayer = true },
                                onToggle = playerViewModel::togglePlayPause,
                                onNext = playerViewModel::next,
                            )
                            NavigationBar(
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                tonalElevation = 0.dp,
                            ) {
                                NavigationBarItem(
                                    selected = tab == 0,
                                    onClick = { tab = 0 },
                                    icon = { Icon(Icons.Rounded.Home, contentDescription = null) },
                                    label = { Text("Inicio") },
                                )
                                NavigationBarItem(
                                    selected = tab == 1,
                                    onClick = { tab = 1 },
                                    icon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                    label = { Text("Buscar") },
                                )
                                NavigationBarItem(
                                    selected = tab == 2,
                                    onClick = { tab = 2 },
                                    icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = null) },
                                    label = { Text("Biblioteca") },
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = innerPadding.calculateBottomPadding()),
                ) {
                    if (sessionExpired) {
                        SessionExpiredBanner(
                            onLogin = {
                                sessionExpired = false
                                app.session.clearRevokedNotice()
                                showLogin = true
                            },
                            onDismiss = {
                                sessionExpired = false
                                app.session.clearRevokedNotice()
                            },
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    ) {
                        when {
                        collectionUrl != null -> CollectionScreen(
                            viewModel = collectionViewModel,
                            currentTrackId = currentTrack?.id,
                            downloads = downloads,
                            onBack = {
                                collectionUrl = null
                                collectionViewModel.clear()
                            },
                            onPlay = play,
                            onDownload = onDownload,
                            onCancelDownload = onCancelDownload,
                            onRemoveDownload = onRemoveDownload,
                            onDownloadAll = onDownloadAll,
                            onCancelAll = onCancelAll,
                            onRemoveAll = onRemoveAll,
                            actions = actions,
                            onRenameLocal = { name ->
                                collectionLocalId?.let { playlistsViewModel.rename(it, name) }
                            },
                            onDeleteLocal = {
                                // Deleted it is no longer open: the list closes with it.
                                collectionUrl = null
                                collectionViewModel.clear()
                                collectionLocalId?.let { playlistsViewModel.delete(it) }
                            },
                            onRemoveLocalSong = { videoId ->
                                collectionLocalId?.let { playlistsViewModel.removeSong(it, videoId) }
                            },
                        )
                        artistName != null -> ArtistScreen(
                            viewModel = artistViewModel,
                            currentTrackId = currentTrack?.id,
                            onBack = closeArtist,
                            onPlay = play,
                            onOpenCollection = openCollection,
                            downloads = downloads,
                            onDownload = onDownload,
                            onCancelDownload = onCancelDownload,
                            onRemoveDownload = onRemoveDownload,
                            actions = actions,
                        )
                        showLogin -> LoginScreen(
                            onClose = {
                                showLogin = false
                                loginPrefill = ""
                            },
                            initialText = loginPrefill,
                            verifyCookies = { app.repository.verifyCookies(it) },
                            onLoggedIn = { cookies ->
                                app.localProfile.clear()
                                app.session.signIn(cookies)
                                sessionExpired = false
                                loginPrefill = ""
                                app.repository.onSessionChanged()
                                app.librarySync.onSessionChanged()
                                app.onSignedIn()
                                showLogin = false
                                // The Inicio must switch to the account now, without waiting
                                // for the profile request (which can be slow or fail).
                                homeViewModel.refresh(force = true)
                                libraryViewModel.sync()
                                scope.launch { app.repository.fetchAccount() }
                            },
                            onContinueAsGuest = {
                                // Defensive: the guest profile is not a session, so never let
                                // it coexist with leftover Google cookies.
                                if (app.session.signedIn) {
                                    app.session.signOut()
                                    app.repository.onSessionChanged()
                                }
                                app.localProfile.activate()
                                sessionExpired = false
                                app.session.clearRevokedNotice()
                                showLogin = false
                                homeViewModel.refresh(force = true)
                            },
                        )
                        showSettings -> SettingsScreen(
                            account = account,
                            guest = guest,
                            channelsUi = channelsUi,
                            themeMode = themeMode,
                            accent = accent,
                            autoplay = autoplayOn,
                            playbackSpeed = playerState.playbackSpeed,
                            equalizerEnabled = equalizerEnabled,
                            equalizerPreset = equalizerPreset,
                            equalizerPresets = equalizerPresets,
                            loudnessNormalization = loudnessNormalization,
                            filterExplicit = filterExplicit,
                            onThemeMode = app.prefs::setThemeMode,
                            onAccent = app.prefs::setAccent,
                            onAutoplay = playerViewModel::setAutoplay,
                            onPlaybackSpeed = playerViewModel::setPlaybackSpeed,
                            onEqualizerEnabled = playerViewModel::setEqualizerEnabled,
                            onEqualizerPreset = playerViewModel::setEqualizerPreset,
                            onLoudnessNormalization = playerViewModel::setLoudnessNormalization,
                            onFilterExplicit = playerViewModel::setFilterExplicit,
                            onBack = { showSettings = false },
                            onLogin = { showLogin = true },
                            onGuestLogin = {
                                app.localProfile.activate()
                                showSettings = false
                                homeViewModel.refresh(force = true)
                            },
                            onGuestLogout = {
                                app.localProfile.clear()
                                app.repository.onSessionChanged()
                                homeViewModel.refresh(force = true)
                            },
                            onLogout = {
                                app.session.signOut()
                                app.repository.onSessionChanged()
                                homeViewModel.refresh(force = true)
                            },
                            onLoadChannels = accountViewModel::loadChannels,
                            onSelectChannel = accountViewModel::select,
                            onSelectAuthUser = accountViewModel::selectAuthUser,
                            onClearSearches = app.library::clearSearches,
                            onClearAll = app.library::clearAll,
                        )
                        tab == 0 -> HomeScreen(
                            viewModel = homeViewModel,
                            onSearch = openSearch,
                            onOpenCollection = openCollection,
                            onOpenArtist = { openArtist(it, null) },
                            onPlay = play,
                            onOpenSettings = { showSettings = true },
                            onLogin = { showLogin = true },
                        )
                        tab == 1 -> SearchScreen(
                            viewModel = searchViewModel,
                            focusRequest = searchFocusRequest,
                            onPlay = play,
                            onOpenCollection = openCollection,
                            onOpenArtist = { openArtist(it.name, it.url) },
                            downloads = downloads,
                            onDownload = onDownload,
                            onCancelDownload = onCancelDownload,
                            onRemoveDownload = onRemoveDownload,
                            actions = actions,
                        )
                        else -> LibraryScreen(
                            viewModel = libraryViewModel,
                            currentTrackId = currentTrack?.id,
                            downloads = downloads,
                            onPlay = play,
                            onDownload = onDownload,
                            onCancelDownload = onCancelDownload,
                            onRemoveDownload = onRemoveDownload,
                            onOpenCollection = openCollection,
                            onOpenSettings = { showSettings = true },
                            actions = actions,
                        )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showPlayer && currentTrack != null,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it }),
            ) {
                PlayerScreen(
                    state = playerState,
                    isLiked = currentTrack != null && liked.any { it.id == currentTrack.id },
                    onClose = { showPlayer = false },
                    onTogglePlay = playerViewModel::togglePlayPause,
                    onNext = playerViewModel::next,
                    onPrevious = playerViewModel::previous,
                    onSeek = playerViewModel::seekTo,
                    onToggleShuffle = playerViewModel::toggleShuffle,
                    onCycleRepeat = playerViewModel::cycleRepeat,
                    onToggleLike = { currentTrack?.let(playerViewModel::toggleLike) },
                    onOpenQueue = { showQueue = true },
                    onDismissError = playerViewModel::clearError,
                    lyrics = lyricsState,
                    lyricsVisible = showLyrics,
                    onToggleLyrics = { showLyrics = !showLyrics },
                    onRetryLyrics = playerViewModel::retryLyrics,
                    onStartSleepTimer = playerViewModel::startSleepTimer,
                    onSleepTimerEndOfSong = playerViewModel::setSleepTimerEndOfSong,
                    onStopSleepTimer = playerViewModel::stopSleepTimer,
                    onAbRepeatA = playerViewModel::setAbRepeatA,
                    onAbRepeatB = playerViewModel::setAbRepeatB,
                    onAbRepeatClear = playerViewModel::clearAbRepeat,
                    downloads = downloads,
                    onDownload = onDownload,
                    onCancelDownload = onCancelDownload,
                    onRemoveDownload = onRemoveDownload,
                )
            }
        }

        if (showQueue) {
            QueueSheet(
                state = playerState,
                onDismiss = { showQueue = false },
                onSelect = { index ->
                    playerViewModel.playQueueIndex(index)
                    showQueue = false
                    // Choosing a song in the queue also unfolds the player: the song that
                    // was tapped goes on in its full screen.
                    showPlayer = true
                },
                onTogglePlay = playerViewModel::togglePlayPause,
                onPlayNext = { index -> playerState.queue.getOrNull(index)?.let(playerViewModel::playNext) },
                onMove = playerViewModel::moveInQueue,
                onRemove = playerViewModel::removeFromQueue,
                onClear = playerViewModel::clearQueue,
                autoplay = autoplayOn,
                onToggleAutoplay = playerViewModel::setAutoplay,
            )
        }

        addingTracks?.let { tracks ->
            AddToPlaylistDialog(
                tracks = tracks,
                picker = picker,
                onAdd = { id ->
                    playlistsViewModel.addTo(id, tracks) { added ->
                        if (added > 0) {
                            playlistsViewModel.mine.value.firstOrNull { it.id == id }?.let {
                                scope.launch {
                                    snackbarHostState.showSnackbar("Añadida a ${it.name}")
                                }
                            }
                        }
                    }
                },
                onAddRemote = { remoteId ->
                    playlistsViewModel.addToRemote(remoteId, tracks) { added ->
                        if (added > 0) {
                            scope.launch {
                                snackbarHostState.showSnackbar("Añadida a la playlist")
                            }
                        }
                    }
                },
                onCreate = { name ->
                    playlistsViewModel.create(tracks, name) { created ->
                        scope.launch {
                            snackbarHostState.showSnackbar("Playlist \"${created.name}\" creada")
                        }
                    }
                },
                onDismiss = {
                    addingTracks = null
                    playlistsViewModel.dismissPicker()
                },
            )
        }
    }
}

/**
 * The persistent notice that Google ended the session. It stays until the user deals with
 * it (unlike a snackbar) and leads straight to the sign-in screen, which is where the way
 * back into the account lives.
 */
@Composable
private fun SessionExpiredBanner(onLogin: () -> Unit, onDismiss: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.errorContainer) {
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
        ) {
            Text(
                "Tu sesión de YouTube caducó. Vuelve a iniciar sesión para recuperar tu cuenta.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) { Text("Ahora no") }
                TextButton(onClick = onLogin) { Text("Iniciar sesión") }
            }
        }
    }
}
