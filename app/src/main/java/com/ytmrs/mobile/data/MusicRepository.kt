package com.ytmrs.mobile.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image as NpImage
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * All YouTube Music access goes through NewPipeExtractor, the same engine NewPipe uses.
 * Searches use music.youtube.com's own WEB_REMIX results, while playback resolves a fresh
 * audio URL for every song when ExoPlayer opens it.
 */
class MusicRepository(
    private val downloader: NewPipeDownloader,
    private val session: SessionStore,
    private val visitor: VisitorStore,
    private val feedCache: FeedCache,
) {
    private val service = ServiceList.YouTube
    private val innerTube = InnerTube(session, visitor)

    private data class CachedUrl(val url: String, val at: Long)
    private val urlCache = ConcurrentHashMap<String, CachedUrl>()

    @Volatile
    private var homeCache: Pair<Long, List<FeedSection>>? = null

    /**
     * Identifies the latest feed request. A request that started before a login (or before
     * another refresh) must not write its answer to the caches when it finishes late, or the
     * anonymous feed would replace the account's one for the next five minutes.
     */
    @Volatile
    private var feedRequestId = 0

    init {
        NewPipe.init(downloader, Localization.fromLocale(Locale.getDefault()))
    }

    /**
     * Real YouTube Music home feed; personalized when the user is signed in.
     *
     * Every successful load is also written to [FeedCache], so the same Inicio is still there
     * after a restart and without a connection. When YouTube cannot be reached the stored feed
     * is returned instead of dropping the user into the generic fallback searches.
     *
     * [force] skips the short in-memory cache. The UI passes it when the identity changed
     * (login, sign-out, channel switch) and when the user taps Actualizar: those moments must
     * really ask YouTube, not replay a feed that belongs to a moment before.
     */
    suspend fun homeFeed(force: Boolean = false): List<FeedSection> = withContext(Dispatchers.IO) {
        if (!force) {
            homeCache?.takeIf { System.currentTimeMillis() - it.first < HOME_CACHE_MS }
                ?.second
                ?.takeIf { it.isNotEmpty() }
                ?.let { return@withContext it }
        }
        val requestId = ++feedRequestId
        // Mint the anonymous browsing identity before the first call, so even a signed-out
        // feed request carries one from the start instead of the second one. It swallows its
        // own failures: the echo inside InnerTube covers them.
        innerTube.ensureVisitorData()
        val identity = if (session.signedIn) "cuenta" else "anónimo"
        val feed = runCatching { innerTube.homeFeed() }
            .onFailure { Log.d(TAG, "Inicio ($identity) falló: ${it.message}") }
            .getOrDefault(emptyList())
        if (feed.isNotEmpty()) {
            // A newer request (another login or refresh) owns the caches now.
            if (requestId == feedRequestId) {
                homeCache = System.currentTimeMillis() to feed
                feedCache.save(feed)
            }
            Log.d(TAG, "Inicio ($identity) desde la red: ${feed.size} filas ${feed.map { it.title }}")
            return@withContext feed
        }
        val stored = feedCache.load()?.takeIf { it.isNotEmpty() }
        if (stored != null) {
            // Served from disk: keep it in memory for the rest of this session too.
            if (requestId == feedRequestId) {
                homeCache = System.currentTimeMillis() to stored
            }
            Log.d(TAG, "Inicio desde el disco: ${stored.size} filas")
            return@withContext stored
        }
        Log.d(TAG, "Inicio vacío ($identity): sin red y sin copia guardada")
        emptyList()
    }

    /**
     * The account's "Me gusta" list, each song with the entry id YouTube gave it in that list.
     * Empty when signed out or when YouTube does not answer.
     */
    suspend fun librarySongs(pages: Int = 2): List<Pair<Track, String>> =
        withContext(Dispatchers.IO) {
            if (!session.signedIn) return@withContext emptySet<Pair<Track, String>>().toList()
            val songs = runCatching { innerTube.likedVideos(pages) }
                .onFailure { Log.d(LIBRARY_TAG, "Me gusta falló: ${it.message}") }
                .getOrNull().orEmpty()
            Log.d(LIBRARY_TAG, "Me gusta de la cuenta: ${songs.size} canciones")
            songs
        }

    /**
     * Reads playback history from the account (`FEmusic_history`).
     */
    suspend fun accountHistory(pages: Int = 2): List<Track> =
        withContext(Dispatchers.IO) {
            if (!session.signedIn) return@withContext emptyList()
            val songs = runCatching { innerTube.accountHistory(pages) }
                .onFailure { Log.d(LIBRARY_TAG, "Historial de la cuenta falló: ${it.message}") }
                .getOrNull().orEmpty()
            Log.d(LIBRARY_TAG, "Historial de la cuenta: ${songs.size} canciones")
            songs
        }

    /** The playlists saved in the account. Albums are not playlists and are left out. */
    suspend fun accountPlaylists(pages: Int = 2): List<Collection> =
        withContext(Dispatchers.IO) {
            if (!session.signedIn) return@withContext emptyList()
            val lists = runCatching { innerTube.savedPlaylists(pages) }
                .onFailure { Log.d(LIBRARY_TAG, "Playlists de la cuenta fallaron: ${it.message}") }
                .getOrNull().orEmpty()
            Log.d(LIBRARY_TAG, "Playlists de la cuenta: ${lists.size}")
            lists
        }

    /** Me gusta (o «ya no») on the account. True when YouTube confirmed the change. */
    suspend fun setTrackLiked(videoId: String, liked: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { innerTube.setTrackLiked(videoId, liked) }.getOrDefault(false)
        }

    /** Saves (or un-saves) a playlist on the account. True when YouTube confirmed it. */
    suspend fun setPlaylistSaved(playlistId: String, saved: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { innerTube.setPlaylistSaved(playlistId, saved) }.getOrDefault(false)
        }

    /**
     * The songs YouTube Music's radio for [track] plays after it: what autoplay tops a queue
     * up with, and what "Empezar radio" fills one with. It needs no account, and a radio that
     * cannot be read (no connection, YouTube silent) is simply empty.
     */
    /**
     * Creates a private playlist on the account and returns its id, or null when there is no
     * session (the playlist is still made on the phone: [createLocalPlaylist]).
     */
    suspend fun createRemotePlaylist(title: String, videoIds: List<String> = emptyList()): String? =
        withContext(Dispatchers.IO) {
            if (!session.signedIn) return@withContext null
            val id = runCatching { innerTube.createPlaylist(title, videoIds) }.getOrNull()
            Log.d(LIBRARY_TAG, "Playlist creada en la cuenta: ${id ?: "ninguna"}")
            id
        }

    /** Adds [videoIds] to one of the account's playlists. True when YouTube confirmed it. */
    suspend fun addToRemotePlaylist(playlistId: String, videoIds: List<String>): Boolean =
        withContext(Dispatchers.IO) {
            val ok = runCatching { innerTube.addToPlaylist(playlistId, videoIds) }.getOrDefault(false)
            Log.d(LIBRARY_TAG, "Añadir a la playlist $playlistId: ${videoIds.size} canciones -> $ok")
            ok
        }

    /**
     * Takes entries out of one of the account's playlists. Each entry is the song and its
     * `setVideoId`, which is what a playlist read from the account carries.
     */
    suspend fun removeFromRemotePlaylist(playlistId: String, items: List<Pair<String, String>>): Boolean =
        withContext(Dispatchers.IO) {
            val ok = runCatching { innerTube.removeFromPlaylist(playlistId, items) }.getOrDefault(false)
            Log.d(LIBRARY_TAG, "Quitar de la playlist $playlistId: ${items.size} canciones -> $ok")
            ok
        }

    suspend fun renameRemotePlaylist(playlistId: String, title: String): Boolean =
        withContext(Dispatchers.IO) {
            val ok = runCatching { innerTube.renamePlaylist(playlistId, title) }.getOrDefault(false)
            Log.d(LIBRARY_TAG, "Renombrar la playlist $playlistId -> $ok")
            ok
        }

    suspend fun reorderRemotePlaylist(playlistId: String, setVideoId: String, successorSetVideoId: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            val ok = runCatching { innerTube.reorderPlaylistItem(playlistId, setVideoId, successorSetVideoId) }.getOrDefault(false)
            Log.d(LIBRARY_TAG, "Reordenar en la playlist $playlistId ($setVideoId) -> $ok")
            ok
        }

    suspend fun deleteRemotePlaylist(playlistId: String): Boolean =
        withContext(Dispatchers.IO) {
            val ok = runCatching { innerTube.deletePlaylist(playlistId) }.getOrDefault(false)
            Log.d(LIBRARY_TAG, "Borrar la playlist $playlistId -> $ok")
            ok
        }

    /**
     * The account's playlists that already hold [videoId], by id: what ticks the songs in
     * the "add to playlist" picker. Empty when there is no session or when YouTube is quiet.
     */
    suspend fun remotePlaylistsHolding(videoId: String): Set<String> =
        withContext(Dispatchers.IO) {
            if (!session.signedIn) return@withContext emptySet()
            runCatching { innerTube.playlistsHolding(videoId) }.getOrDefault(emptySet())
        }

    suspend fun radioOf(track: Track): List<Track> =
        withContext(Dispatchers.IO) {
            val songs = runCatching { innerTube.radio(track.id) }
                .onFailure { Log.d(LIBRARY_TAG, "Radio de ${track.title} falló: ${it.message}") }
                .getOrNull().orEmpty()
            Log.d(LIBRARY_TAG, "Radio de ${track.title}: ${songs.size} canciones")
            songs
        }

    /** The playlist id of a collection URL ("…/playlist?list=<id>"). */
    fun playlistIdOf(collection: Collection): String? =
        Regex("[?&]list=([^&]+)").find(collection.url)?.groupValues?.get(1)

    /** Reads the account profile after login and stores it for the settings screen. */
    suspend fun fetchAccount(): Account? = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        runCatching { innerTube.account() }.getOrNull()?.also { account ->
            session.updateProfile(account.name, account.avatar)
        }.also {
            Log.d(TAG, "Perfil de la cuenta en ${System.currentTimeMillis() - started} ms")
        }
    }

    /**
     * Renews the stored session cookies so they do not go stale. Safe to call at any time;
     * true when there is nothing left to do (signed out, renewed, or YouTube had nothing to
     * rotate), false when the rotation failed and is worth retrying soon.
     */
    suspend fun keepSessionAlive(): Boolean {
        if (!session.signedIn) return true
        return withContext(Dispatchers.IO) {
            runCatching { innerTube.rotateCookies() }.getOrDefault(false)
        }
    }

    /**
     * Checks a stored session on app start, so one Google already revoked is reported as
     * such instead of silently degrading to the anonymous feed. Null when there is nothing
     * to check or the network can't tell.
     */
    suspend fun validateSession(): Boolean? = withContext(Dispatchers.IO) {
        if (!session.signedIn) return@withContext null
        when (innerTube.confirmSignedIn()) {
            false -> {
                session.markRevoked()
                false
            }
            else -> true
        }
    }

    /**
     * Checks a cookie header before it is saved, so a paste that Google no longer accepts or
     * that came out incomplete is refused on the spot instead of after the first request.
     * A [Result] failure means the check could not be made (offline, YouTube down), which is
     * not the same as the cookies being wrong.
     */
    suspend fun verifyCookies(raw: String): Result<Account?> = withContext(Dispatchers.IO) {
        runCatching { innerTube.verifyCookies(raw) }
    }

    /** The channels a signed-in session can act as: its own one plus its brand accounts. */
    suspend fun accountChannels(): List<AccountChannel> = withContext(Dispatchers.IO) {
        runCatching { innerTube.accountsList() }.getOrDefault(emptyList())
    }

    /**
     * Makes every later request act as [channel] — a brand channel, or the account's own one
     * when its pageId is null — and drops the cached feed, which belongs to the other channel.
     */
    fun selectChannel(channel: AccountChannel) {
        if (!session.signedIn) return
        session.setIdentity(session.authUser, channel.pageId)
        session.updateProfile(channel.name, channel.avatar)
        onSessionChanged()
    }

    /** Picks which of the Google accounts signed in in the browser the calls belong to. */
    fun selectAuthUser(index: Int) {
        if (!session.signedIn || index == session.authUser) return
        session.setIdentity(index, session.pageId)
        onSessionChanged()
    }

    /**
     * Drops URL and feed caches after signing in, signing out or switching channel. The feed
     * on disk belongs to the identity that loaded it, so it is not shown to another one, and
     * any request still in flight loses the right to write its answer.
     */
    fun onSessionChanged() {
        urlCache.clear()
        homeCache = null
        feedRequestId++
        feedCache.clear()
    }

    suspend fun search(query: String, kind: SearchKind = SearchKind.ALL): List<SearchResult> =
        withContext(Dispatchers.IO) {
            when (kind) {
                // "Todo" combines artists, songs and albums/playlists. The unfiltered YTM
                // search also returns regular YouTube news and interviews, which feel out of
                // place in a music app, so it is not used here.
                SearchKind.ALL -> coroutineScope {
                    val artists = async { searchArtists(query, limit = 3) }
                    val songs = async { searchSongs(query) }
                    val collections = async { searchCollections(query) }
                    artists.await() + songs.await() + collections.await()
                }
                SearchKind.SONGS -> searchSongs(query)
                SearchKind.COLLECTIONS -> searchCollections(query)
                SearchKind.ARTISTS -> searchArtists(query, limit = 20)
            }
        }

    private fun searchCollections(query: String): List<SearchResult.CollectionItem> =
        searchByFilter(query, "playlists").filterIsInstance<SearchResult.CollectionItem>()

    private fun searchArtists(query: String, limit: Int): List<SearchResult.Artist> {
        val ranked = searchByFilter(query, "channels")
            .filterIsInstance<SearchResult.Artist>()
            .sortedByDescending { artistRank(it.name, query) }
        // Loose "contains" matches only pad the list when the exact channels are missing,
        // otherwise unrelated fan channels would crowd out the real artist.
        val strong = ranked.filter { artistRank(it.name, query) >= 2 }
        return (if (strong.size >= 2) strong else ranked).take(limit)
    }

    private fun searchSongs(query: String): List<SearchResult.Song> =
        searchByFilter(query, "videos")
            .filterIsInstance<SearchResult.Song>()
            .filter { isLikelyMusic(it.track) }
            .sortedByDescending { songScore(it.track) }

    /** Exact artist names beat partial matches; tributes and fan channels stay below. */
    private fun artistRank(name: String, query: String): Int {
        val normalized = normalizeArtist(name)
        val target = query.trim()
        return when {
            normalized.equals(target, ignoreCase = true) -> 3
            normalized.startsWith(target, ignoreCase = true) -> 2
            normalized.contains(target, ignoreCase = true) -> 1
            else -> 0
        }
    }

    private fun searchByFilter(query: String, filter: String): List<SearchResult> {
        val handler = SearchQueryHandler(
            "https://music.youtube.com/search?q=${URLEncoder.encode(query, "UTF-8")}",
            "",
            query,
            listOf(filter),
            "",
        )
        return SearchInfo.getInfo(service, handler).relatedItems.mapNotNull { mapItem(it) }
    }

    /** Drops obvious non-music uploads (news, interviews, long videos) from search results. */
    private fun isLikelyMusic(track: Track): Boolean {
        if (track.durationSeconds > 30 * 60) return false
        val haystack = "${track.title} ${track.artist}".lowercase(Locale.ROOT)
        return NON_MUSIC_WORDS.none { haystack.contains(it) }
    }

    /** Keeps normal-length songs on top and pushes mixes, live sets and short clips down. */
    private fun songScore(track: Track): Int {
        var score = 0
        when (track.durationSeconds) {
            in 60..600 -> score += 3
            in 601..900 -> score += 1
            in 1..59 -> score -= 2
        }
        if (track.artist.contains(" - Topic", ignoreCase = true)) score += 1
        return score
    }

    suspend fun playlist(url: String): PlaylistDetail = withContext(Dispatchers.IO) {
        val info = runCatching { PlaylistInfo.getInfo(service, url) }.getOrElse { throwable ->
            val msg = throwable.message?.lowercase().orEmpty()
            if (msg.contains("not exist") || msg.contains("404") || msg.contains("unavailable") || msg.contains("not found") || msg.contains("could not get playlist")) {
                throw IllegalStateException("Esta playlist ya no existe.")
            }
            throw throwable
        }
        val tracks = info.relatedItems.mapNotNull { streamToTrack(it) }
        val type = if (info.playlistType == PlaylistInfo.PlaylistType.NORMAL && url.contains("OLAK5uy_")) {
            CollectionType.ALBUM
        } else {
            CollectionType.PLAYLIST
        }
        PlaylistDetail(
            url = url,
            title = info.name.orEmpty().ifBlank { "Playlist" },
            subtitle = info.uploaderName.orEmpty().ifBlank { "YouTube Music" },
            thumbnail = bestThumbnail(info.thumbnails),
            type = type,
            tracks = tracks,
        )
    }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        runCatching { service.suggestionExtractor.suggestionList(query) }.getOrDefault(emptyList())
    }

    /**
     * Loads a real artist page: channel header, popular songs, albums and playlists.
     * [url] may be null when only the artist name is known; a channel search resolves it.
     */
    suspend fun artist(url: String?, name: String): ArtistDetail = withContext(Dispatchers.IO) {
        val channelUrl = url ?: findChannelUrl(name)
        val info = channelUrl?.let { runCatching { ChannelInfo.getInfo(service, it) }.getOrNull() }
        val resolvedName = info?.name?.takeIf { it.isNotBlank() } ?: normalizeArtist(name)
        coroutineScope {
            val tracks = async { artistTracks(resolvedName, info) }
            val albums = async {
                info?.let { tabCollections(it, ChannelTabs.ALBUMS, CollectionType.ALBUM) }.orEmpty()
            }
            val playlists = async {
                info?.let { tabCollections(it, ChannelTabs.PLAYLISTS, CollectionType.PLAYLIST) }.orEmpty()
            }
            ArtistDetail(
                name = resolvedName,
                url = channelUrl.orEmpty(),
                avatar = bestAvatar(info?.avatars)
                    ?: if (info == null) findArtistThumbnail(name) else null,
                banner = bestThumbnail(info?.banners),
                description = info?.description.orEmpty().replace(Regex("\\s+"), " ").trim(),
                subscriberCount = info?.subscriberCount ?: -1,
                verified = info?.isVerified == true,
                tracks = tracks.await(),
                albums = albums.await(),
                playlists = playlists.await(),
            )
        }
    }

    /** Resolves the official channel for a name, keeping tributes and fan channels below. */
    private fun findChannelUrl(name: String): String? {
        val target = normalizeArtist(name)
        val candidates = searchByFilter(target, "channels").filterIsInstance<SearchResult.Artist>()
        if (candidates.isEmpty()) return null
        return candidates
            .sortedByDescending { artistRank(it.name, target) }
            .firstOrNull { !it.name.contains("tribute", ignoreCase = true) }
            ?.url
            ?: candidates.first().url
    }

    private fun findArtistThumbnail(name: String): String? =
        searchByFilter(name, "channels")
            .filterIsInstance<SearchResult.Artist>()
            .sortedByDescending { artistRank(it.name, name) }
            .firstOrNull()
            ?.thumbnail

    /**
     * Uses the channel's own "tracks" tab when available (topic channels) and otherwise
     * searches YouTube Music for songs whose uploader is the artist.
     */
    private fun artistTracks(name: String, info: ChannelInfo?): List<Track> {
        val target = normalizeArtist(name)
        val tracksTab = info?.tabs?.firstOrNull { tab ->
            tab.contentFilters?.contains(ChannelTabs.TRACKS) == true
        }
        if (tracksTab != null) {
            val tabTracks = runCatching {
                ChannelTabInfo.getInfo(service, tracksTab).relatedItems
            }.getOrNull().orEmpty()
                .filterIsInstance<StreamInfoItem>()
                .mapNotNull { streamToTrack(it) }
                .distinctBy { it.id }
                .take(20)
            if (tabTracks.isNotEmpty()) return tabTracks
        }
        return searchSongs(target)
            .map { it.track }
            .filter { normalizeArtist(it.artist).equals(target, ignoreCase = true) }
            .distinctBy { it.id }
            .take(20)
    }

    private fun tabCollections(
        info: ChannelInfo,
        tabFilter: String,
        type: CollectionType,
    ): List<Collection> {
        val tab = info.tabs.firstOrNull { it.contentFilters?.contains(tabFilter) == true }
            ?: return emptyList()
        val items = runCatching {
            ChannelTabInfo.getInfo(service, tab).relatedItems
        }.getOrNull().orEmpty()
        return items.filterIsInstance<PlaylistInfoItem>().map { item ->
            Collection(
                url = item.url,
                title = item.name.orEmpty().ifBlank { "Playlist" },
                subtitle = info.name.orEmpty().ifBlank { "YouTube Music" },
                thumbnail = bestThumbnail(item.thumbnails),
                type = type,
                count = item.streamCount.takeIf { it > 0 },
            )
        }
    }

    private fun normalizeArtist(value: String): String =
        value.replace(Regex("\\s*-\\s*Topic\\s*$", RegexOption.IGNORE_CASE), "").trim()

    private fun bestAvatar(images: List<NpImage>?): String? =
        getHighResThumbnailUrl(bestThumbnail(images), 800)

    /**
     * Called by ExoPlayer's loading thread. It resolves the current song to a fresh
     * googlevideo URL; results are cached briefly so seeks and retries do not re-extract.
     *
     * With a session the signed web player is asked first: that is what returns the account's
     * own quality (Premium on Opus, instead of the anonymous bitrate) and what plays tracks
     * that need an account. When it has nothing to offer, the extractor resolves the song as
     * before, so playback never depends on the web player answering.
     */
    fun resolveAudioUrlBlocking(videoId: String): String {
        val cached = urlCache[videoId]
        if (cached != null && System.currentTimeMillis() - cached.at < 25 * 60 * 1000L) {
            return cached.url
        }
        webAudioUrl(videoId)?.let { url ->
            urlCache[videoId] = CachedUrl(url, System.currentTimeMillis())
            return url
        }
        val info = streamInfo(videoId)
        android.util.Log.d(
            "YtmHls",
            "video=$videoId type=${info.streamType} audio=${info.audioStreams.size} " +
                "hls=${info.hlsUrl} dash=${info.dashMpdUrl}",
        )
        if (info.streamType == StreamType.LIVE_STREAM) {
            val hls = info.hlsUrl
            if (hls.isNullOrBlank()) {
                throw IOException("Este directo no se puede reproducir en este momento.")
            }
            urlCache[videoId] = CachedUrl(hls, System.currentTimeMillis())
            return hls
        }
        val streams = info.audioStreams.filter { !it.url.isNullOrBlank() }
        if (streams.isEmpty()) {
            // Live streams and some DASH-only videos expose their audio through HLS.
            val hls = info.hlsUrl
            android.util.Log.d(
                "YtmHls",
                "video=$videoId type=${info.streamType} hls=$hls dash=${info.dashMpdUrl}",
            )
            if (!hls.isNullOrBlank()) {
                urlCache[videoId] = CachedUrl(hls, System.currentTimeMillis())
                return hls
            }
            throw IOException("Esta canción no tiene audio reproducible.")
        }
        val audio = streams
            .filter { it.format == MediaFormat.M4A }
            .maxByOrNull { it.averageBitrate }
            ?: streams.maxByOrNull { it.averageBitrate }
            ?: throw IOException("Esta canción no tiene audio reproducible.")
        val url = audio.url ?: throw IOException("Esta canción no tiene audio reproducible.")
        urlCache[videoId] = CachedUrl(url, System.currentTimeMillis())
        return url
    }

    /**
     * Best audio URL the signed web player offers, or null when it answers with none (no
     * session, refused track, or only ciphered URLs). Never throws: the caller falls back.
     */
    private fun webAudioUrl(videoId: String): String? {
        if (!session.signedIn) return null
        return runCatching { innerTube.audiostreams(videoId) }.getOrNull()
            ?.firstOrNull()
            ?.also { stream ->
                android.util.Log.d(
                    "YtmWebAudio",
                    "video=$videoId itag=${stream.itag} bitrate=${stream.bitrate} " +
                        "mime=${stream.mimeType}",
                )
            }
            ?.url
    }

    /** HLS manifest used by live streams. */
    fun resolveHlsUrlBlocking(videoId: String): String {
        val info = streamInfo(videoId)
        val hls = info.hlsUrl
        if (hls.isNullOrBlank()) {
            throw IOException("Este directo no se puede reproducir en este momento.")
        }
        return hls
    }

    /** Extracts a stream, translating YouTube's restrictions into useful Spanish messages. */
    private fun streamInfo(videoId: String): StreamInfo = try {
        StreamInfo.getInfo(service, "https://music.youtube.com/watch?v=$videoId")
    } catch (error: AgeRestrictedContentException) {
        throw IOException(
            "Contenido con restricción de edad. Inicia sesión en Ajustes y vuelve a intentarlo.",
        )
    } catch (error: ContentNotAvailableException) {
        throw IOException("Este vídeo ya no está disponible en YouTube Music.")
    } catch (error: ExtractionException) {
        throw IOException(friendlyError(error.message))
    }

    /** Turns the extractor's English failure reasons into something readable in the app. */
    private fun friendlyError(raw: String?): String {
        val text = raw.orEmpty()
        return when {
            text.contains("age", ignoreCase = true) ||
                text.contains("confirm your age", ignoreCase = true) ->
                "Contenido con restricción de edad. Inicia sesión en Ajustes y vuelve a intentarlo."
            text.contains("private", ignoreCase = true) ->
                "Este vídeo es privado y no se puede reproducir."
            text.contains("country", ignoreCase = true) ||
                text.contains("geo", ignoreCase = true) ||
                text.contains("blocked", ignoreCase = true) ->
                "Este vídeo no está disponible en tu país."
            text.contains("unavailable", ignoreCase = true) ||
                text.contains("not available", ignoreCase = true) ||
                text.contains("removed", ignoreCase = true) ->
                "Este vídeo ya no está disponible en YouTube Music."
            text.contains("live", ignoreCase = true) ->
                "Este directo ha terminado o no se puede reproducir ahora mismo."
            else -> "No se pudo cargar esta canción. Inténtalo de nuevo."
        }
    }

    private fun mapItem(item: org.schabi.newpipe.extractor.InfoItem): SearchResult? = when (item) {
        is StreamInfoItem -> streamToTrack(item)?.let { SearchResult.Song(it) }
        is PlaylistInfoItem -> SearchResult.CollectionItem(
            Collection(
                url = item.url,
                title = item.name.orEmpty().ifBlank { "Playlist" },
                subtitle = item.uploaderName.orEmpty().ifBlank { "YouTube Music" },
                thumbnail = bestThumbnail(item.thumbnails),
                type = collectionType(item.url, item.playlistType),
                count = item.streamCount.takeIf { it > 0 },
            ),
        )
        is ChannelInfoItem -> SearchResult.Artist(
            name = item.name.orEmpty(),
            url = item.url,
            thumbnail = bestThumbnail(item.thumbnails),
        )
        else -> null
    }

    private fun streamToTrack(item: StreamInfoItem): Track? {
        val id = videoIdFromUrl(item.url) ?: return null
        val artist = item.uploaderName.orEmpty().ifBlank { "YouTube Music" }
        return Track(
            id = id,
            title = cleanTitle(item.name.orEmpty().ifBlank { "Unknown song" }, artist),
            artist = artist,
            thumbnail = bestThumbnail(item.thumbnails),
            durationSeconds = item.duration.coerceAtLeast(0),
            url = item.url,
            isLive = item.streamType == StreamType.LIVE_STREAM,
        )
    }

    /**
     * YouTube uploads repeat the artist and marketing suffixes in titles
     * ("Coldplay - Yellow (Official Video)"), which read badly in a music app.
     * Only trailing brackets that clearly are marketing noise are removed.
     */
    private fun cleanTitle(raw: String, artist: String): String {
        if (raw.isBlank()) return raw
        var title = raw.trim()
        var repeating = true
        while (repeating) {
            repeating = false
            val match = TRAILING_BRACKET.find(title)
            if (match != null && NOISE_WORDS.any { match.groupValues[1].contains(it, true) }) {
                title = title.removeRange(match.range).trimEnd()
                repeating = true
            }
        }
        val prefix = artist.trim()
        if (prefix.isNotBlank() && title.startsWith("$prefix - ", ignoreCase = true)) {
            val stripped = title.removePrefix("$prefix - ").trim()
            if (stripped.isNotEmpty()) title = stripped
        }
        return title.ifBlank { raw }
    }

    private fun collectionType(url: String, type: PlaylistInfo.PlaylistType?): CollectionType =
        if (url.contains("OLAK5uy_") || type == PlaylistInfo.PlaylistType.MIX_MUSIC) {
            CollectionType.ALBUM
        } else {
            CollectionType.PLAYLIST
        }

    private fun bestThumbnail(images: List<NpImage>?): String? {
        if (images.isNullOrEmpty()) return null
        val best = images
            .maxByOrNull { if (it.height > 0) it.height else if (it.width > 0) it.width else 0 }
            ?.url
            ?.takeIf { it.isNotBlank() }
        return getHighResThumbnailUrl(best, 800)
    }

    companion object {
        private const val TAG = "YtmFeed"
        private const val LIBRARY_TAG = "YtmLibrary"
        private const val HOME_CACHE_MS = 5 * 60 * 1000L

        private val TRAILING_BRACKET = Regex("\\((.*?)\\)$")

        private val NOISE_WORDS = listOf(
            "official",
            "lyric",
            "visualizer",
            "instrumental",
            "4k",
            "8k",
            "audio",
        )

        private val NON_MUSIC_WORDS = listOf(
            "accepts ",
            "reveals ",
            "opens up",
            "interview",
            "full speech",
            "full episode",
            "entertainment tonight",
            "good morning america",
            "hollywood reporter",
            "access hollywood",
            "newsnation",
            "podcast",
            "documentary",
            "behind the scenes",
            "reaction video",
        )
    }
}
