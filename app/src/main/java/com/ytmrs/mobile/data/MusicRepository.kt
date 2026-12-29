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
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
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
 * A song YouTube only gives to an account that may hear it: asking again changes nothing.
 * [refused] is what to say when the account was not given it either.
 */
class NeedsAccountException(message: String, val refused: String) : IOException(message)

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
    private val innerTube: InnerTube,
) {
    private val service = ServiceList.YouTube

    private data class CachedUrl(val resolved: ResolvedAudio, val at: Long)
    private val urlCache = ConcurrentHashMap<String, CachedUrl>()

    /** What was last heard about the account's Premium; a null [value] is "it did not say". */
    private data class CachedPremium(val value: Boolean?, val at: Long)

    /** When YouTube last answered that this connection is asking for too much. */
    @Volatile
    private var limitedAt = 0L

    @Volatile
    private var premium: CachedPremium? = null

    /** Goes up with every change of account or channel. */
    @Volatile
    private var sessionEpoch = 0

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

    /** The songs the account likes, or null when signed out or when YouTube does not answer. */
    suspend fun likedSongs(): List<Track>? =
        withContext(Dispatchers.IO) {
            val songs = runCatching { innerTube.likedSongs() }
                .onFailure { Log.d(LIBRARY_TAG, "Me gusta falló: ${it.message}") }
                .getOrNull()
            Log.d(LIBRARY_TAG, "Me gusta de la cuenta: ${songs?.size ?: "sin respuesta"}")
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

    /**
     * New albums, charts, moods and genres. Each part is asked for on its own and one missing
     * does not take the others with it; it fails only when none of them came.
     */
    suspend fun explore(): ExploreFeed = withContext(Dispatchers.IO) {
        coroutineScope {
            fun <T> ask(name: String, empty: T, block: () -> T) = async {
                runCatching(block)
                    .onFailure { Log.d(TAG, "Explorar, $name: ${it.message}") }
                    .getOrDefault(empty)
            }
            val albums = ask("álbumes", emptyList()) { innerTube.newAlbums() }
            val charts = ask("listas", emptyList<FeedSection>() to emptyList<SearchResult.Artist>()) {
                innerTube.charts()
            }
            val moods = ask("géneros", emptyList()) { innerTube.moods() }
            val (lists, artists) = charts.await()
            ExploreFeed(albums.await(), lists, artists, moods.await()).also {
                if (it.albums.isEmpty() && it.charts.isEmpty() && it.moods.isEmpty()) {
                    throw IOException("No se pudo cargar Explorar.")
                }
            }
        }
    }

    suspend fun mood(params: String): List<FeedSection> =
        withContext(Dispatchers.IO) { innerTube.mood(params) }

    suspend fun accountAlbums(): List<Collection> =
        withContext(Dispatchers.IO) { innerTube.savedAlbums() }

    suspend fun accountArtists(): List<SearchResult.Artist> =
        withContext(Dispatchers.IO) { innerTube.subscribedArtists() }

    /** A song by its id alone, for opening a link. */
    suspend fun song(videoId: String): Track? =
        withContext(Dispatchers.IO) { innerTube.song(videoId) }

    /** The address of an album's songs, from the id of its page. */
    suspend fun albumUrl(browseId: String): String? = withContext(Dispatchers.IO) {
        innerTube.albumPlaylistId(browseId)?.let { "https://music.youtube.com/playlist?list=$it" }
    }

    /** Adds a song to the account's YouTube history. Never throws: it can only not be there. */
    suspend fun reportPlay(videoId: String): Boolean = withContext(Dispatchers.IO) {
        val ok = runCatching { innerTube.reportPlay(videoId) }.getOrDefault(false)
        Log.d(LIBRARY_TAG, "Historial de YouTube, $videoId -> $ok")
        ok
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

    /** "No me gusta" on the account. True when YouTube confirmed the change. */
    suspend fun setTrackDisliked(videoId: String): Boolean =
        withContext(Dispatchers.IO) { innerTube.setTrackDisliked(videoId) }

    /** The lyrics of a song's own YouTube Music tab. Throws when it cannot be asked. */
    fun youtubeLyricsBlocking(videoId: String, durationSeconds: Long): Lyrics? =
        innerTube.lyrics(videoId, durationSeconds)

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

    /**
     * Moves a song of an account playlist to just before [before], or to the end when null.
     * Both come from [playlist], so they carry their entry ids.
     */
    suspend fun moveInRemotePlaylist(playlistId: String, track: Track, before: Track?): Boolean =
        withContext(Dispatchers.IO) {
            val entry = track.setVideoId ?: return@withContext false
            // Without its entry id the place is unknown, and "to the end" would be wrong.
            if (before != null && before.setVideoId == null) return@withContext false
            val ok = innerTube.movePlaylistItem(playlistId, entry, before?.setVideoId)
            Log.d(LIBRARY_TAG, "Mover en la playlist $playlistId ($entry) -> $ok")
            ok
        }

    /**
     * The same move for the account's copy of one of this phone's playlists, which only knows
     * its songs by video id: the entries are read from the account first. [following] are the
     * songs after it on the phone; the first one the account also has marks the place.
     */
    suspend fun moveInMirroredPlaylist(
        playlistId: String,
        videoId: String,
        following: List<String>,
    ): Boolean = withContext(Dispatchers.IO) {
        val remote = runCatching { innerTube.playlistPage(playlistId) }.getOrNull()?.tracks
            ?: return@withContext false
        val track = remote.firstOrNull { it.id == videoId } ?: return@withContext false
        val before = following.firstNotNullOfOrNull { id -> remote.firstOrNull { it.id == id } }
        moveInRemotePlaylist(playlistId, track, before)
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
        sessionEpoch++
        premium = null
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

    /**
     * An album or a playlist. Playlists are read from YouTube Music's own page, which has every
     * song, its entry id and whether the account can edit it; albums and mixes, and any list
     * that page does not give, come from the extractor as before.
     */
    suspend fun playlist(url: String): PlaylistDetail = withContext(Dispatchers.IO) {
        val id = playlistIdOfUrl(url)
        if (id != null && !id.startsWith("OLAK5uy_") &&
            (!id.startsWith("RD") || id.startsWith("RDCLAK"))
        ) {
            runCatching { innerTube.playlistPage(id) }
                .onFailure { Log.d(LIBRARY_TAG, "Página de $id: ${it.message}") }
                .getOrNull()
                ?.takeIf { it.tracks.isNotEmpty() || it.editable }
                ?.let { return@withContext it.copy(url = url) }
        }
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
        val detail = coroutineScope {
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
        val channelId = channelUrl?.let(::channelIdOf)
        if (channelId == null || detail.tracks.isNotEmpty() ||
            detail.albums.isNotEmpty() || detail.playlists.isNotEmpty()
        ) {
            return@withContext detail
        }
        // Many artists' own channel ("… - Topic") has nothing on youtube.com's page, which is
        // the one the extractor reads; their YouTube Music page does.
        val lists = runCatching { innerTube.artistLists(channelId) }.getOrNull()
            ?: return@withContext detail
        detail.copy(
            name = normalizeArtist(detail.name),
            tracks = lists.tracks,
            albums = lists.albums,
            playlists = lists.playlists,
        )
    }

    /** The `UC…` id in a channel's address, when it has one. */
    private fun channelIdOf(url: String): String? =
        url.substringAfter("/channel/", "").substringBefore('/').takeIf { it.startsWith("UC") }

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
     * googlevideo URL plus the User-Agent that URL was made for; results are cached briefly
     * so seeks and retries do not re-extract — cached together, because a URL opened with
     * another client's User-Agent is refused (403).
     */
    fun resolveResolvedAudioBlocking(videoId: String): ResolvedAudio {
        val cached = urlCache[videoId]
        if (cached != null && System.currentTimeMillis() - cached.at < 25 * 60 * 1000L) {
            return cached.resolved
        }
        return resolveAudio(videoId, aacOnly = false).also { resolved ->
            urlCache[videoId] = CachedUrl(resolved, System.currentTimeMillis())
        }
    }

    /** The playback URL for [videoId] (see [resolveResolvedAudioBlocking]). */
    fun resolveAudioUrlBlocking(videoId: String): String =
        resolveResolvedAudioBlocking(videoId).url

    /**
     * The stream to save a song from. Premium's Opus is passed over for its AAC, because a
     * download is an `.m4a`; for the same reason the URL playback cached is not reused.
     */
    fun resolveDownloadAudioBlocking(videoId: String): ResolvedAudio =
        resolveAudio(videoId, aacOnly = true)

    /** The download URL for [videoId] (see [resolveDownloadAudioBlocking]). */
    fun resolveDownloadUrlBlocking(videoId: String): String =
        resolveDownloadAudioBlocking(videoId).url

    /**
     * The desktop client's order, in Android terms (see `backend.rs:resolve`):
     *
     * 1. With Premium and its player ready, the signed-in web player first (falling through
     *    to standard quality when it has nothing).
     * 2. The anonymous visionOS player — plain URLs for everyone else, signed in or not.
     * 3. When visionOS asks for an account (age restriction, Premium-only, or the bot check
     *    "confirma que no eres un robot"): the signed-in players — TV without Premium,
     *    the web player with it — then the Safari-flavoured HLS when blocked, and last
     *    the extractor (on-device equivalent of yt-dlp).
     * 4. When visionOS says the song is gone, blocked here, or turns the connection down
     *    (HTTP 403): one signed-in retry (web with Premium, else TV then the extractor),
     *    and after it iOS Producer — what plays Made for Kids songs.
     * 5. A live broadcast only its HLS playlist.
     */
    private fun resolveAudio(videoId: String, aacOnly: Boolean): ResolvedAudio {
        val premium = accountPremiumAnswer()
        if (premium == true) {
            webAudio(videoId, aacOnly)?.let { return it }
        }
        val visionError = try {
            innerTube.visionOsAudioStream(videoId, aacOnly)?.let { return it }
            null
        } catch (error: PlayerRefused) {
            error
        } catch (error: IOException) {
            Log.d("YtmWebAudio", "$videoId visionOS falló: ${error.message}")
            null
        }
        if (visionError != null) {
            return resolveAfterVisionRefusal(videoId, aacOnly, visionError, premium)
        }
        // visionOS answered but has no file it will serve whole: its HLS audio still plays
        // (and a live broadcast has nothing else).
        if (!aacOnly) {
            runCatching { innerTube.visionOsHlsStream(videoId) }
                .onFailure { Log.d("YtmWebAudio", "$videoId HLS visionOS falló: ${it.message}") }
                .getOrNull()?.let { return it }
        }
        // Nothing classified the failure: let the signed-in players and the extractor try,
        // in the usual order, instead of giving up on the song.
        if (session.signedIn) {
            signedInChain(videoId, aacOnly, blocked = false, premium = premium)
                ?.let { return it }
        }
        return newPipeAudio(videoId, aacOnly)
    }

    /** What follows a visionOS refusal, per the desktop client's classification. */
    private fun resolveAfterVisionRefusal(
        videoId: String,
        aacOnly: Boolean,
        error: PlayerRefused,
        premium: Boolean?,
    ): ResolvedAudio {
        val blocked = error.isBotCheck
        if (error.needsAccount) {
            if (!session.signedIn) throw explainRefusal(error)
            signedInChain(videoId, aacOnly, blocked = blocked, premium = premium)
                ?.let { return it }
            throw explainRefusal(error)
        }
        if (error.notAvailable || connectionRefused(error)) {
            if (session.signedIn) {
                signedInRetry(videoId, aacOnly, premium)?.let { return it }
            }
            // Last, so the others don't wait for it: iOS Producer plays Made for Kids songs.
            runCatching { innerTube.iosProducerAudioStream(videoId) }
                .onFailure { Log.d("YtmWebAudio", "$videoId iOS Producer falló: ${it.message}") }
                .getOrNull()?.let { return it }
            throw explainRefusal(error)
        }
        throw explainRefusal(error)
    }

    /**
     * The signed-in players in turn (`signed_in_order`): the web player with Premium, the
     * TV player without it, then — playback only, when the bot check blocked visionOS —
     * the Safari HLS, and last the extractor. A TV failure is not the error shown: it
     * stands in for the extractor, which gets its own say if it is reached.
     */
    private fun signedInChain(
        videoId: String,
        aacOnly: Boolean,
        blocked: Boolean,
        premium: Boolean?,
    ): ResolvedAudio? {
        var lastError: Throwable? = null
        val accountPlayer: () -> ResolvedAudio? = {
            if (premium == true) webAudio(videoId, aacOnly) else tvAudio(videoId, aacOnly)
        }
        runCatching { accountPlayer() }
            .onFailure { error ->
                Log.d("YtmWebAudio", "$videoId jugador de la cuenta falló: ${error.message}")
                if (premium == true) lastError = error
            }
            .getOrNull()?.let { return it }
        if (!aacOnly && blocked) {
            runCatching { innerTube.safariHlsStream(videoId) }
                .onFailure { Log.d("YtmWebAudio", "$videoId Safari HLS falló: ${it.message}") }
                .getOrNull()?.let { return it }
        }
        try {
            return newPipeAudio(videoId, aacOnly)
        } catch (error: Throwable) {
            logResolved(videoId, "extractor", error)
            throw lastError ?: error
        }
    }

    /**
     * The signed-in retry for a song visionOS says is gone or refused here
     * (`signed_in_retry_sources`): with Premium only its web player, without it the TV
     * player and then the extractor.
     */
    private fun signedInRetry(videoId: String, aacOnly: Boolean, premium: Boolean?): ResolvedAudio? {
        if (premium == true) return webAudio(videoId, aacOnly)
        tvAudio(videoId, aacOnly)?.let { return it }
        return runCatching { newPipeAudio(videoId, aacOnly) }
            .onFailure { logResolved(videoId, "extractor (reintento)", it) }
            .getOrNull()
    }

    private fun logResolved(videoId: String, source: String, error: Throwable) {
        Log.d("YtmWebAudio", "$videoId $source falló: ${error.message}")
    }

    /** Best audio the signed web player offers this account, or null. Never throws. */
    private fun webAudio(videoId: String, aacOnly: Boolean): ResolvedAudio? {
        if (!session.signedIn) return null
        return runCatching { innerTube.webAudioStream(videoId, aacOnly) }
            .onFailure { Log.d("YtmWebAudio", "$videoId web falló: ${it.message}") }
            .getOrNull()
            ?.also { Log.d("YtmWebAudio", "video=$videoId web ${it.source} mime=${it.mimeType}") }
    }

    /** Best audio the signed TV player offers this account, or null. Never throws. */
    private fun tvAudio(videoId: String, aacOnly: Boolean): ResolvedAudio? {
        if (!session.signedIn) return null
        return runCatching { innerTube.tvAudioStream(videoId, aacOnly) }
            .onFailure { Log.d("YtmWebAudio", "$videoId TV falló: ${it.message}") }
            .getOrNull()
            ?.also { Log.d("YtmWebAudio", "video=$videoId TV ${it.source} mime=${it.mimeType}") }
    }

    /**
     * The extractor's audio with its User-Agent (and its HLS manifest for a live stream,
     * playback only). Throws the same Spanish errors playback always showed.
     */
    private fun newPipeAudio(videoId: String, aacOnly: Boolean): ResolvedAudio {
        val info = streamInfo(videoId)
        android.util.Log.d(
            "YtmHls",
            "video=$videoId type=${info.streamType} audio=${info.audioStreams.size} " +
                "hls=${info.hlsUrl} dash=${info.dashMpdUrl}",
        )
        if (info.streamType == StreamType.LIVE_STREAM) {
            val hls = info.hlsUrl
            if (hls.isNullOrBlank() || aacOnly) {
                throw IOException("Este directo no se puede reproducir en este momento.")
            }
            return ResolvedAudio(hls, AudioClient.NEWPIPE, AudioClient.HLS_MIME, "extractor")
        }
        val streams = info.audioStreams.filter { !it.url.isNullOrBlank() }
        if (streams.isEmpty()) {
            // Live streams and some DASH-only videos expose their audio through HLS.
            val hls = info.hlsUrl
            android.util.Log.d(
                "YtmHls",
                "video=$videoId type=${info.streamType} hls=$hls dash=${info.dashMpdUrl}",
            )
            if (!hls.isNullOrBlank() && !aacOnly) {
                return ResolvedAudio(hls, AudioClient.NEWPIPE, AudioClient.HLS_MIME, "extractor")
            }
            throw IOException("Esta canción no tiene audio reproducible.")
        }
        val audio = streams
            .filter { it.format == MediaFormat.M4A }
            .maxByOrNull { it.averageBitrate }
            ?: streams.maxByOrNull { it.averageBitrate }
            ?: throw IOException("Esta canción no tiene audio reproducible.")
        val url = audio.url ?: throw IOException("Esta canción no tiene audio reproducible.")
        return ResolvedAudio(url, AudioClient.NEWPIPE, null, "extractor")
    }

    /** Whether the visionOS failure was the bot check, an account wall, or a plain refusal. */
    private fun connectionRefused(error: Throwable): Boolean {
        if (error is PlayerRefused && error.isBotCheck) return true
        val message = error.message.orEmpty().lowercase()
        return message.contains("not a bot") || message.contains("no eres un robot") ||
            message.contains("http error 403")
    }

    /** A refusal turned into the words the UI shows, in Spanish and as a [NeedsAccountException] when an account is what is missing. */
    private fun explainRefusal(error: PlayerRefused): IOException = when {
        error.isBotCheck -> limited()
        error.reason.contains("age", ignoreCase = true) -> ageRestricted()
        error.notAvailable -> IOException("Este vídeo ya no está disponible en YouTube Music.")
        error.needsAccount -> NeedsAccountException(
            "YouTube pide iniciar sesión para escuchar esta canción. " +
                "Inicia sesión en Ajustes y vuelve a intentarlo.",
            refused = "YouTube no entrega esta canción sin iniciar sesión.",
        )
        connectionRefused(error) -> limited()
        else -> IOException("No se pudo cargar esta canción. Inténtalo de nuevo.")
    }

    /**
     * Gets the account's player ready before its first song, so the song does not wait the
     * seconds a new version of the script takes: the web one with Premium, the TV one without.
     */
    suspend fun prepareAccountAudio() = withContext(Dispatchers.IO) {
        if (!session.signedIn) return@withContext
        val premium = accountPremiumAnswer()
        runCatching {
            if (premium == true) innerTube.prepareWebPlayer() else innerTube.prepareTvPlayer()
        }.onFailure { Log.d("YtmWebAudio", "Reproductor de la cuenta: ${it.message}") }
        Unit
    }

    /**
     * Whether the account has Premium, asked once and remembered for a while: it is only then
     * that the web player's streams come whole. Null when it cannot be told, so playback goes
     * on to the TV player and is asked again soon.
     */
    private fun accountPremiumAnswer(): Boolean? {
        if (!session.signedIn) return false
        val now = System.currentTimeMillis()
        premium?.let { known ->
            val fresh = if (known.value == null) PREMIUM_RETRY_MS else PREMIUM_CACHE_MS
            if (now - known.at < fresh) return known.value
        }
        val asked = sessionEpoch
        val answer = runCatching { innerTube.hasPremium() }.getOrNull()
        Log.d(TAG, "Premium: ${answer ?: "sin respuesta"}")
        // Another account may have signed in while this one was being asked about.
        if (asked == sessionEpoch) premium = CachedPremium(answer, now)
        return answer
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
        // While YouTube is limiting this connection, asking for song after song (an album
        // being downloaded, a queue skipping ahead) only makes it last longer.
        if (System.currentTimeMillis() - limitedAt < LIMIT_PAUSE_MS) throw limited()
        StreamInfo.getInfo(service, "https://music.youtube.com/watch?v=$videoId")
    } catch (error: AgeRestrictedContentException) {
        throw ageRestricted()
    } catch (error: SignInConfirmNotBotException) {
        limitedAt = System.currentTimeMillis()
        throw limited()
    } catch (error: ContentNotAvailableException) {
        throw IOException("Este vídeo ya no está disponible en YouTube Music.")
    } catch (error: ExtractionException) {
        // The app shows a guess in plain words: this is what was really said.
        Log.d(TAG, "Extractor, $videoId: $error (${error.cause})")
        if (AGE_WORD.containsMatchIn(error.message.orEmpty())) throw ageRestricted()
        throw IOException(friendlyError(error.message))
    }

    private fun limited() = NeedsAccountException(
        "YouTube ha limitado por ahora las escuchas sin cuenta desde esta conexión. " +
            "Inicia sesión en Ajustes, prueba con otra red o vuelve a intentarlo más tarde.",
        refused = "YouTube ha limitado por ahora las escuchas desde esta conexión, y sin Premium " +
            "no entrega el audio a tu cuenta aquí. Prueba con otra red o más tarde.",
    )

    private fun ageRestricted() = NeedsAccountException(
        "Contenido con restricción de edad. Inicia sesión en Ajustes y vuelve a intentarlo.",
        refused = "Esta canción tiene restricción de edad y YouTube no la entrega a tu cuenta aquí.",
    )

    /** Turns the extractor's English failure reasons into something readable in the app. */
    private fun friendlyError(raw: String?): String {
        val text = raw.orEmpty()
        return when {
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
            artistId = channelIdOf(item.uploaderUrl.orEmpty()),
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
        private const val PREMIUM_CACHE_MS = 6 * 60 * 60 * 1000L
        private const val PREMIUM_RETRY_MS = 5 * 60 * 1000L
        private const val LIMIT_PAUSE_MS = 2 * 60 * 1000L

        /** "age" as a word: YouTube's other reasons say "page" and "message". */
        private val AGE_WORD = Regex("\\bage\\b", RegexOption.IGNORE_CASE)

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
