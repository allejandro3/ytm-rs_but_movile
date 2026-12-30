package com.ytmrs.mobile.data

import android.content.res.Resources
import com.ytmrs.mobile.str
import com.ytmrs.mobile.R
import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit

/** A row of the YouTube Music home feed: either songs or albums/playlists. */
data class FeedSection(
    val title: String,
    val songs: List<Track> = emptyList(),
    val collections: List<Collection> = emptyList(),
)

/**
 * One audio stream the web player offers for a song. It is only worth asking when there is a
 * session: a signed-in request is what makes YouTube answer with the account's own quality
 * instead of the anonymous one, and it is what unlocks tracks that need an account.
 */
data class WebAudioStream(
    val url: String,
    val itag: Int,
    val bitrate: Int,
    val mimeType: String,
    /** The User-Agent this URL was made for; googlevideo refuses it to any other. */
    val userAgent: String = AudioClient.WEB,
)

/** YouTube's player answered, but said the song cannot play here: [status] and [reason]. */
class PlayerRefused(val status: String, val reason: String) : IOException("$status: $reason") {
    val isBotCheck: Boolean
        get() = status == "LOGIN_REQUIRED" &&
            (reason.contains("not a bot", ignoreCase = true) ||
                reason.contains("no eres un robot", ignoreCase = true))
    val needsAccount: Boolean
        get() = status == "LOGIN_REQUIRED" || message.orEmpty().contains("Premium")
    val notAvailable: Boolean
        get() = status == "ERROR" || status == "UNPLAYABLE"
}

/** One of Explore's moods or genres. [color] is the ARGB YouTube Music paints it with. */
data class Mood(val title: String, val params: String, val color: Int)

data class MoodGroup(val title: String, val moods: List<Mood>)

/** What Explore opens with. */
data class ExploreFeed(
    val albums: List<Collection>,
    val charts: List<FeedSection>,
    val artists: List<SearchResult.Artist>,
    val moods: List<MoodGroup>,
)

/** What an artist's YouTube Music page lists. */
data class ArtistLists(
    val tracks: List<Track>,
    val albums: List<Collection>,
    val playlists: List<Collection>,
)

/**
 * One of the identities a signed-in session can act as. A Google account has its own channel
 * ([pageId] is null) plus its brand channels, each with its own library and history. The
 * pageId of a brand channel is the `X-Goog-PageId` YouTube's own client sends.
 */
data class AccountChannel(
    val name: String,
    val avatar: String?,
    val handle: String?,
    val pageId: String?,
    val selected: Boolean,
) {
    /** Brand channels are shown apart, because their library is separate. */
    val isBrand: Boolean get() = pageId != null
}

/**
 * Small client for YouTube Music's own WEB_REMIX API. It is used for two things the public
 * extractor cannot do: loading the real home feed (personalized when the user is signed in)
 * and reading the account name/avatar after login.
 *
 * When [SessionStore] has cookies they are sent with every call, which is what turns the
 * anonymous feed into the user's own feed. With no account, [VisitorStore] supplies the
 * browsing identity YouTube expects instead, so anonymous calls go out identified and stable
 * rather than as a stranger every single time. WEB_REMIX is kept for both cases: the response
 * shapes the feed parser understands are the ones that client returns.
 */
class InnerTube(
    private val session: SessionStore,
    private val visitor: VisitorStore,
    private val decoder: StreamDecoder,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build(),
) {
    /** Told how loud a song is, in dB over YouTube's target, whenever a player says so. */
    var onLoudness: ((videoId: String, loudnessDb: Float) -> Unit)? = null

    /** The figure of the song's audio, or the one the player itself would go by. */
    private fun noteLoudness(videoId: String, root: JSONObject) {
        val formats = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
            ?.objectList().orEmpty()
        val config = root.optJSONObject("playerConfig")?.optJSONObject("audioConfig")
        val loudness = formats.firstOrNull { it.has("loudnessDb") }?.optDouble("loudnessDb")
            ?: config?.optDouble("perceptualLoudnessDb")
                ?.minus(config.optDouble("loudnessTargetLkfs", -14.0))
        if (loudness != null && !loudness.isNaN()) onLoudness?.invoke(videoId, loudness.toFloat())
    }

    /** Real home feed. Falls back to new releases when the home response is too sparse. */
    fun homeFeed(): List<FeedSection> {
        val sections = mutableListOf<FeedSection>()
        runCatching { parseFeed(browse("FEmusic_home")) }
            .getOrDefault(emptyList())
            .let(sections::addAll)
        if (sections.size < 4) {
            runCatching { parseFeed(browse("FEmusic_new_releases")) }
                .getOrDefault(emptyList())
                .filterNot { candidate -> sections.any { it.title == candidate.title } }
                .let(sections::addAll)
        }
        return sections.filter { it.songs.isNotEmpty() || it.collections.isNotEmpty() }
    }

    /**
     * The channels this session can act as: the account's own channel plus its brand accounts,
     * as listed by YouTube's switcher. The shape of the answer is not documented, so the
     * account entries are looked for by name anywhere in the response instead of following one
     * hard-coded path that Google may move next week.
     */
    fun accountsList(): List<AccountChannel> {
        if (session.cookies.isNullOrBlank()) return emptyList()
        val items = mutableListOf<JSONObject>()
        collectAccountItems(post("account/accounts_list", JSONObject().put("context", context())), items)
        val channels = items.mapNotNull { item ->
            val name = item.optJSONObject("accountName").textRuns() ?: return@mapNotNull null
            AccountChannel(
                name = name,
                avatar = item.optJSONObject("accountPhoto").bestThumbUrl(),
                handle = item.optJSONObject("channelHandle").textRuns(),
                pageId = brandPageId(item),
                selected = item.optBoolean("isSelected"),
            )
        }
        val distinct = channels.distinctBy { it.pageId ?: "primary:${it.name}" }
        // The account's own channel first, then the brand ones. What is checked is the
        // channel this app is acting as (the one stored), not the one Google's own page
        // has selected: otherwise the account's channel would always show as chosen.
        return distinct.sortedBy { if (it.isBrand) 1 else 0 }
            .map { channel -> channel.copy(selected = channel.pageId == session.pageId) }
    }

    /** Reads the brand channel id out of the entry's "act as this identity" endpoint. */
    private fun brandPageId(item: JSONObject): String? {
        val tokens = item.optJSONObject("serviceEndpoint")
            ?.optJSONObject("selectActiveIdentityEndpoint")
            ?.optJSONArray("supportedTokens") ?: return null
        for (i in 0 until tokens.length()) {
            val pageId = tokens.optJSONObject(i)
                ?.optJSONObject("pageIdToken")
                ?.optString("pageId")
                ?.takeIf { it.isNotBlank() } ?: continue
            return pageId
        }
        return null
    }

    /** Gathers every object stored under `accountItem`, wherever it is in the tree. */
    private fun collectAccountItems(node: Any?, out: MutableList<JSONObject>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("accountItem")?.let(out::add)
                node.keys().forEach { key -> collectAccountItems(node.opt(key), out) }
            }
            is JSONArray -> for (i in 0 until node.length()) {
                collectAccountItems(node.opt(i), out)
            }
        }
    }

    /** Reads the profile of the signed-in account, or null when the cookies are not valid. */
    fun account(): Account? {
        if (session.cookies.isNullOrBlank()) return null
        val body = JSONObject()
            .put("context", context())
            .put("user", JSONObject())
        return parseAccount(post("account/account_menu", body))
    }

    /**
     * Checks a cookie header the user just pasted, before it is stored: the account it belongs
     * to, or null when YouTube does not accept it. A network or server failure throws instead,
     * so the caller can tell "these cookies are wrong" from "we could not ask".
     *
     * It asks the same endpoint the app uses after signing in, with the pasted cookies only:
     * nothing here touches the session that is currently stored.
     */
    fun verifyCookies(cookies: String): Account? {
        val trimmed = cookies.trim()
        if (trimmed.isEmpty()) return null
        val auth = authHeader(trimmed, "https://music.youtube.com")
        val body = JSONObject()
            // The identity chosen for a previous account (a brand channel, another Google
            // login) must not leak into the check of a new one.
            .put("context", context(includeIdentity = false))
            .put("user", JSONObject())
        val request = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/account/account_menu?prettyPrint=false")
            .post(body.toString().toRequestBody(JSON))
            .header("Content-Type", "application/json")
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://music.youtube.com")
            .header("X-Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("Cookie", trimmed)
            .apply { auth?.let { header("Authorization", it) } }
            .build()
        val text = client.newCall(request).execute().use { response ->
            when {
                response.code == 401 || response.code == 403 -> return null
                !response.isSuccessful ->
                    throw IOException("YouTube Music HTTP ${response.code}")
            }
            response.body?.string().orEmpty()
        }
        // A signed-out answer is a definite "no", even when the status was 200.
        if (loggedOutAnswer(text)) return null
        parseAccount(JSONObject(text))?.let { return it }
        // The endpoint changed shape or answered without the profile header: the cookies can
        // still be sound, so youtube.com itself gets the last word.
        return if (confirmCookies(trimmed) == true) {
            Account(str(R.string.google_account), null)
        } else {
            null
        }
    }

    private fun parseAccount(root: JSONObject): Account? {
        val header = root.optJSONArray("actions")
            ?.optJSONObject(0)
            ?.optJSONObject("openPopupAction")
            ?.optJSONObject("popup")
            ?.optJSONObject("multiPageMenuRenderer")
            ?.optJSONObject("header")
            ?.optJSONObject("activeAccountHeaderRenderer")
            ?: return null
        val name = header.optJSONObject("accountName").textRuns()
        val avatar = header.optJSONObject("accountPhoto").bestThumbUrl()
            ?: header.optJSONObject("accountPhoto")?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail").bestThumbUrl()
        return Account(name ?: str(R.string.google_account), avatar)
    }

    private fun browse(browseId: String): JSONObject {
        val body = JSONObject()
            .put("context", context())
            .put("browseId", browseId)
        return post("browse", body)
    }

    private fun context(includeIdentity: Boolean = true): JSONObject = JSONObject()
        .put(
            "client",
            JSONObject()
                .put("clientName", "WEB_REMIX")
                .put("clientVersion", CLIENT_VERSION)
                .put("hl", contentLanguage())
                .put("gl", countryCode())
                .apply { visitor.data?.let { put("visitorData", it) } },
        )
        .put(
            "user",
            JSONObject()
                .put("lockedSafetyMode", false)
                // Acting as a brand channel needs both the header and this body field; the
                // body field is the one that decides which library the feed comes from.
                .apply { if (includeIdentity) session.pageId?.let { put("onBehalfOfUser", it) } },
        )

    /** Titles, shelves and moods come in the language the app is shown in. */
    private fun contentLanguage(): String =
        str(R.string.language_tag).substringBefore('-').ifBlank { "en" }

    private fun countryCode(): String =
        (runCatching { Resources.getSystem().configuration.locales[0].country }.getOrNull() ?: Locale.getDefault().country)
            .takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: "US"

    private fun post(endpoint: String, body: JSONObject): JSONObject {
        val request = signedRequest(
            url = "https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false",
            body = body,
        )
        return exec(request, endpoint)
    }

    /**
     * The same signed request, against another of YouTube's InnerTube front-ends. Only the
     * picker's "which playlists have this song" needs it: youtube.com answers that and
     * YouTube Music does not. Its own origin is sent, or Google refuses the call.
     */
    private fun postOn(url: String, body: JSONObject): JSONObject {
        val origin = "https://www.youtube.com"
        // youtube.com's own web client is a different one from WEB_REMIX: its client name and
        // version go both in the context and in the headers, as its player sends them.
        body.put("context", webContext())
        val request = signedRequest(
            url = url,
            body = body,
            origin = origin,
            extraHeaders = mapOf(
                "X-YouTube-Client-Name" to "1",
                "X-YouTube-Client-Version" to WEB_CLIENT_VERSION,
            ),
        )
        val endpoint = url.substringAfter("youtubei/v1/").substringBefore('?')
        return exec(request, endpoint, revokeOnAuthFailure = false)
    }

    /** The browsing identity of youtube.com's own web client, for its InnerTube endpoints. */
    private fun webContext(): JSONObject = JSONObject()
        .put(
            "client",
            JSONObject()
                .put("clientName", "WEB")
                .put("clientVersion", WEB_CLIENT_VERSION)
                .put("hl", contentLanguage())
                .put("gl", countryCode()),
        )

    /**
     * A WEB_REMIX request carrying everything YouTube's own web client sends: the browsing
     * identity, and — when there is a session — the cookies, the SAPISIDHASH signature and the
     * chosen identity (Google login and brand channel).
     */
    private fun signedRequest(
        url: String,
        body: JSONObject,
        origin: String = "https://music.youtube.com",
        extraHeaders: Map<String, String> = emptyMap(),
        userAgent: String = USER_AGENT,
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON))
            .header("Content-Type", "application/json")
            .header("User-Agent", userAgent)
            .header("Origin", origin)
            .header("X-Origin", origin)
            .header("Referer", "$origin/")
        extraHeaders.forEach { (name, value) -> builder.header(name, value) }
        visitor.data?.let { builder.header("X-Goog-Visitor-Id", it) }
        session.cookies?.takeIf { it.isNotBlank() }?.let { cookies ->
            builder.header("Cookie", cookies)
            // The signature is over this request's own origin: a hash made for
            // music.youtube.com sent to youtube.com is not accepted, and answers 401.
            authHeader(cookies, origin)?.let { builder.header("Authorization", it) }
            builder.identityHeaders()
        }
        return builder.build()
    }

    /**
     * Makes sure the anonymous browsing identity is at hand before the first call. YouTube
     * mints one on the `visitor_id` endpoint; when that fails nothing is lost, because every
     * answer also carries one (see [post]) — this only saves the first request from going out
     * unidentified.
     */
    fun ensureVisitorData() {
        if (visitor.data != null) return
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/visitor_id?key=$INNERTUBE_KEY&prettyPrint=false")
            .post(JSONObject().put("context", context()).toString().toRequestBody(JSON))
            .header("Content-Type", "application/json")
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    visitor.save(responseVisitorData(response.body?.string().orEmpty()))
                }
            }
        } catch (error: IOException) {
            // Minting is best-effort: every answer also carries an identity (see [post]), so
            // this only decides whether the first request goes out identified or the second.
        }
    }

    /**
     * The best audio the signed web player gives this account for [videoId], ready to open, or
     * null when there is no session, the player refuses or the URL does not answer. The caller
     * then falls back to the extractor.
     *
     * Same steps as the desktop client: the player is asked with its script's signature
     * timestamp, the best format is picked and only that one's challenges are solved. A
     * download asks for [aacOnly], because what it saves is an `.m4a`.
     */
    fun audioStream(videoId: String, aacOnly: Boolean = false): WebAudioStream? {
        if (session.cookies.isNullOrBlank()) return null
        val root = player(videoId, decoder.signatureTimestamp())
        // Only "OK" is a song to hand over. A live stream goes to the player as an HLS
        // manifest and stays on the extractor's path; the rest is not playable either.
        val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
        if (status != "OK") {
            Log.d(WEB_AUDIO_TAG, "$videoId -> ${status.ifBlank { "no response" }}")
            return null
        }
        // An externally hosted podcast episode: the feed's own file, played unchanged.
        if (root.optJSONObject("videoDetails")?.optBoolean("isExternallyHostedPodcast") == true) {
            val feed = root.optJSONObject("streamingData")?.optJSONArray("formats")
                ?.optJSONObject(0) ?: return null
            val feedUrl = feed.optString("url").takeIf { it.isNotBlank() } ?: return null
            return WebAudioStream(
                url = feedUrl,
                itag = feed.optInt("itag"),
                bitrate = feed.optInt("bitrate"),
                mimeType = feed.optString("mimeType"),
                userAgent = AudioClient.WEB,
            )
        }
        val formats = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
            ?.objectList().orEmpty()
        val format = pickAudioFormat(formats, aacOnly) ?: return null
        val url = playableUrl(format) ?: return null
        val length = format.optString("contentLength").toLongOrNull() ?: 0L
        if (!streamAnswers(url, length, AudioClient.WEB)) {
            Log.d(WEB_AUDIO_TAG, "$videoId itag=${format.optInt("itag")}: the URL does not respond")
            return null
        }
        return WebAudioStream(
            url = url,
            itag = format.optInt("itag"),
            bitrate = format.optInt("bitrate"),
            mimeType = format.optString("mimeType"),
            userAgent = AudioClient.WEB,
        )
    }

    /** The signed web player's stream as a [ResolvedAudio], or null when it offers none. */
    fun webAudioStream(videoId: String, aacOnly: Boolean = false): ResolvedAudio? =
        audioStream(videoId, aacOnly)?.let { stream ->
            ResolvedAudio(stream.url, stream.userAgent, stream.mimeType, "web")
        }

    // ---- Anonymous Apple clients (visionOS / iOS Producer) -------------------------------

    private data class AppleClient(
        val name: String,
        val id: String,
        val version: String,
        val userAgent: String,
        val model: String,
        val os: String,
        val osVersion: String,
    )

    private val visionOs = AppleClient(
        "VISIONOS", "101", "1.02", AudioClient.VISION_OS,
        "RealityDevice17,1", "visionOS", "26.5.23O471",
    )
    private val iosProducer = AppleClient(
        "IOS_PRODUCER", "92", "0.147.945", AudioClient.IOS_PRODUCER,
        "iPhone16,2", "iPhone", "18.3.2.22D82",
    )

    /**
     * The best stream the anonymous visionOS player gives for [videoId], with no account at
     * all: plain URLs, no cipher, served whole. Null when it has no file to give or the file
     * is cut off past the first megabyte (the caller then tries its HLS audio). Throws
     * [PlayerRefused] when YouTube says no — that answer is what steers the fallback chain.
     */
    fun visionOsAudioStream(videoId: String, aacOnly: Boolean = false): ResolvedAudio? {
        val root = applePlayer(visionOs, videoId).also { noteLoudness(videoId, it) }
        return pickAppleAudio(root, videoId, if (aacOnly) listOf(140, 139) else listOf(251, 140, 139))
            ?.let { (url, length, format) ->
                if (!streamAnswers(url, length, AudioClient.VISION_OS)) {
                    Log.d(WEB_AUDIO_TAG, "$videoId visionOS itag=${format.optInt("itag")}: truncated")
                    null
                } else {
                    ResolvedAudio(url, AudioClient.VISION_OS, format.optString("mimeType"), "visionos")
                }
            }
    }

    /** What iOS Producer gives: only AAC, for the Made for Kids songs visionOS refuses. */
    fun iosProducerAudioStream(videoId: String): ResolvedAudio? {
        val root = applePlayer(iosProducer, videoId)
        return pickAppleAudio(root, videoId, listOf(140, 139))
            ?.let { (url, length, format) ->
                if (!streamAnswers(url, length, AudioClient.IOS_PRODUCER)) {
                    null
                } else {
                    ResolvedAudio(url, AudioClient.IOS_PRODUCER, format.optString("mimeType"), "ios-producer")
                }
            }
    }

    /**
     * The visionOS player's audio as an HLS media playlist: what plays where its file URLs
     * are cut off, and (being a Safari client) the "Safari" step of the signed-in order.
     */
    fun visionOsHlsStream(videoId: String): ResolvedAudio? {
        val root = applePlayer(visionOs, videoId)
        val masterUrl = root.optJSONObject("streamingData")?.optString("hlsManifestUrl")
            ?.takeIf { it.isNotBlank() } ?: return null
        val master = getText(masterUrl, AudioClient.VISION_OS) ?: return null
        val formats = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
            ?.objectList().orEmpty()
        val track = pickAudioFormat(formats, listOf(140))
            ?.optJSONObject("audioTrack")?.optString("id")?.takeIf { it.isNotBlank() }
        val media = hlsAudioPlaylist(master, "234", track)
            ?: hlsMuxedPlaylist(master)
            ?: return null
        val mediaUrl = resolveAgainst(masterUrl, media)
        // Only hand the player a playlist YouTube actually serves.
        getText(mediaUrl, AudioClient.VISION_OS) ?: return null
        return ResolvedAudio(mediaUrl, AudioClient.VISION_OS, AudioClient.HLS_MIME, "visionos-hls")
    }

    /** The Safari-flavoured HLS: the same Apple client, asked for its manifest. */
    fun safariHlsStream(videoId: String): ResolvedAudio? = visionOsHlsStream(videoId)

    private fun pickAppleAudio(
        root: JSONObject,
        videoId: String,
        itags: List<Int>,
    ): Triple<String, Long, JSONObject>? {
        val formats = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
            ?.objectList().orEmpty()
        for (itag in itags) {
            val format = originalTrack(formats, itag) ?: continue
            val url = format.optString("url").takeIf { it.isNotBlank() } ?: continue
            val length = format.optString("contentLength").toLongOrNull() ?: continue
            if (length <= 0L) continue
            Log.d(WEB_AUDIO_TAG, "$videoId itag=$itag (Apple)")
            return Triple(url, length, format)
        }
        return null
    }

    /** The browsing identity to send, minted first when the device has none yet. */
    private fun visitorData(): String {
        if (visitor.data == null) runCatching { ensureVisitorData() }
        return visitor.data.orEmpty()
    }

    /** The anonymous `/player` call as [client], carrying no account at all. */
    private fun applePlayer(clientDef: AppleClient, videoId: String): JSONObject {
        val visitorData = visitorData()
        val clientJson = JSONObject()
            .put("clientName", clientDef.name)
            .put("clientVersion", clientDef.version)
            .put("deviceMake", "Apple")
            .put("deviceModel", clientDef.model)
            .put("userAgent", clientDef.userAgent)
            .put("osName", clientDef.os)
            .put("osVersion", clientDef.osVersion)
            .put("hl", "en")
            .put("gl", "US")
            .put("visitorData", visitorData)
        val body = JSONObject()
            .put("context", JSONObject().put("client", clientJson))
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        val builder = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(body.toString().toRequestBody(JSON))
            .header("Content-Type", "application/json")
            .header("User-Agent", clientDef.userAgent)
            .header("X-YouTube-Client-Name", clientDef.id)
            .header("X-YouTube-Client-Version", clientDef.version)
            .header("Origin", "https://www.youtube.com")
        if (visitorData.isNotBlank()) builder.header("X-Goog-Visitor-Id", visitorData)
        val text = client.newCall(builder.build()).execute().use { response ->
            val answer = response.body?.string().orEmpty()
            visitor.save(responseVisitorData(answer))
            if (!response.isSuccessful) {
                throw IOException("HTTP error ${response.code}")
            }
            answer
        }
        val root = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
        val status = root.optJSONObject("playabilityStatus")
        val code = status?.optString("status").orEmpty()
        if (code != "OK") {
            throw PlayerRefused(
                code.ifBlank { "UNPLAYABLE" },
                status?.optString("reason")?.takeIf { it.isNotBlank() } ?: "no reason given",
            )
        }
        return root
    }

    private fun getText(url: String, userAgent: String): String? =
        runCatching {
            client.newCall(
                Request.Builder().url(url).header("User-Agent", userAgent).build(),
            ).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        }.getOrNull()

    private fun resolveAgainst(base: String, ref: String): String =
        runCatching { java.net.URI(base).resolve(ref).toString() }.getOrDefault(ref)

    /** The URI of the audio rendition in group [group], [track]'s own when YouTube lists dubs. */
    private fun hlsAudioPlaylist(master: String, group: String, track: String?): String? {
        val wantedGroup = "GROUP-ID=\"$group\""
        val renditions = master.lineSequence()
            .map { it.trim() }
            .filter {
                it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") &&
                    it.contains(wantedGroup) && it.contains("URI=\"")
            }
            .toList()
        val wanted = track?.let { "YT-EXT-AUDIO-CONTENT-ID=\"$it\"" }
        val line = (if (wanted != null) renditions.firstOrNull { it.contains(wanted) } else null)
            ?: renditions.firstOrNull() ?: return null
        val start = line.indexOf("URI=\"") + 5
        val end = line.indexOf('"', start)
        return if (end > start) line.substring(start, end) else null
    }

    /** The lowest-bandwidth variant of a master playlist, for lives without audio renditions. */
    private fun hlsMuxedPlaylist(master: String): String? {
        var best: Pair<Long, String>? = null
        var pending: Long? = null
        for (raw in master.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                pending = line.substringAfter("#EXT-X-STREAM-INF:")
                    .split(',').firstOrNull { it.trim().startsWith("BANDWIDTH=") }
                    ?.substringAfter('=')?.trim()?.toLongOrNull() ?: Long.MAX_VALUE
            } else if (line.isNotEmpty() && !line.startsWith('#')) {
                val bw = pending ?: continue
                pending = null
                if (best == null || bw < best.first) best = bw to line
            }
        }
        return best?.second
    }

    // ---- Signed-in TV player -------------------------------------------------------------

    private data class TvProfile(
        val name: String,
        val userAgent: String,
        val device: Map<String, String> = emptyMap(),
    )

    private val tvProfiles = listOf(
        TvProfile("Cobalt", AudioClient.TV_COBALT),
        TvProfile(
            "Samsung", AudioClient.TV_SAMSUNG,
            mapOf(
                "deviceMake" to "Samsung",
                "deviceModel" to "UKS9800",
                "osName" to "Tizen",
                "osVersion" to "2.4.0",
            ),
        ),
    )

    @Volatile private var tvRefusals = 0
    @Volatile private var tvRestUntil = 0L

    /**
     * The best stream the signed-in TV player gives: the path for an account without Premium,
     * where the anonymous client is told to sign in. Each profile is asked in turn; a stream
     * is only handed over when its last byte answers (after any ads before the song).
     * Challenges are solved with the TV script via [decoder].
     */
    fun tvAudioStream(videoId: String, aacOnly: Boolean = false): ResolvedAudio? {
        if (session.cookies.isNullOrBlank()) return null
        if (System.currentTimeMillis() < tvRestUntil) {
            Log.d(WEB_AUDIO_TAG, "$videoId TV cooling down")
            return null
        }
        val sts = decoder.signatureTimestamp(PlayerScript.TV)
        var lastError: Throwable? = null
        for (profile in tvProfiles) {
            try {
                val root = tvPlayer(profile, videoId, sts).also { noteLoudness(videoId, it) }
                val formats = root.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats")
                    ?.objectList().orEmpty()
                val format = playableTvFormat(formats, aacOnly)
                if (format == null) {
                    lastError = IOException("no playable audio on TV ${profile.name}")
                    continue
                }
                val url = playableUrl(format, PlayerScript.TV) ?: continue
                val length = format.optString("contentLength").toLongOrNull() ?: 0L
                val ads = adsSeconds(root)
                if (ads > 0.0) {
                    // googlevideo refuses the URL until the ads before the song would be over.
                    val waitMs = (ads * 1000).toLong().coerceIn(0L, 120_000L)
                    Log.d(WEB_AUDIO_TAG, "$videoId TV: ${ads}s of ads, waiting")
                    Thread.sleep(waitMs)
                }
                if (length > 0L && !streamAnswers(url, length, profile.userAgent, lastByte = true)) {
                    Log.d(WEB_AUDIO_TAG, "$videoId TV ${profile.name}: the file does not open")
                    tvTurnedAway()
                    continue
                }
                tvWorked()
                return ResolvedAudio(
                    url, profile.userAgent, format.optString("mimeType"), "tv-${profile.name.lowercase()}",
                )
            } catch (error: PlayerRefused) {
                if (error.isBotCheck || error.status == "LOGIN_REQUIRED" &&
                    error.reason.startsWith("Please sign in", ignoreCase = true)
                ) {
                    tvTurnedAway()
                }
                lastError = error
            } catch (error: IOException) {
                if (tvIsRefusal(error)) tvTurnedAway()
                lastError = error
                Log.d(WEB_AUDIO_TAG, "$videoId TV ${profile.name} failed: ${error.message}")
            }
        }
        lastError?.let { Log.d(WEB_AUDIO_TAG, "$videoId TV: ${it.message}") }
        return null
    }

    private fun tvTurnedAway() {
        tvRefusals++
        if (tvRefusals >= 3) {
            tvRestUntil = System.currentTimeMillis() + 10 * 60 * 1000L
            tvRefusals = 0
        }
    }

    private fun tvWorked() {
        tvRefusals = 0
    }

    private fun tvIsRefusal(error: Throwable): Boolean {
        val message = error.message.orEmpty()
        return message.contains("HTTP error 401") || message.contains("HTTP error 403") ||
            message.contains("HTTP error 429")
    }

    /** A format that can actually be fetched: no DRM, and a URL (plain or ciphered). */
    private fun playableTvFormat(formats: List<JSONObject>, aacOnly: Boolean): JSONObject? {
        if (pickAudioFormat(formats, aacOnly) == null) return null
        val open = formats.filter { !it.has("drmFamilies") || it.isNull("drmFamilies") }
        val withUrl = open.filter {
            it.optString("url").isNotBlank() || it.optString("signatureCipher").isNotBlank()
        }
        return pickAudioFormat(withUrl, aacOnly)
    }

    /** How long the ads before the song run, in seconds (skippable ones count to the skip). */
    private fun adsSeconds(root: JSONObject): Double {
        val ads = mutableListOf<JSONObject>()
        val placements = root.optJSONArray("adPlacements")
        for (i in 0 until (placements?.length() ?: 0)) {
            val renderer = placements!!.optJSONObject(i)?.optJSONObject("adPlacementRenderer")
            if (renderer?.optJSONObject("config")?.optJSONObject("adPlacementConfig")
                    ?.optString("kind") == "AD_PLACEMENT_KIND_START"
            ) {
                renderer.optJSONObject("renderer")?.optJSONObject("instreamVideoAdRenderer")?.let { ads += it }
            }
        }
        val slots = root.optJSONArray("adSlots")
        for (i in 0 until (slots?.length() ?: 0)) {
            val slot = slots!!.optJSONObject(i)?.optJSONObject("adSlotRenderer") ?: continue
            if (slot.optJSONObject("adSlotMetadata")?.optString("triggerEvent") !=
                "SLOT_TRIGGER_EVENT_BEFORE_CONTENT"
            ) continue
            val shown = slot.optJSONObject("fulfillmentContent")?.optJSONObject("fulfilledLayout")
                ?.optJSONObject("playerBytesAdLayoutRenderer")
                ?.optJSONObject("renderingContent") ?: continue
            shown.optJSONObject("instreamVideoAdRenderer")?.let { ads += it }
            val sequential = shown.optJSONObject("playerBytesSequentialLayoutRenderer")
                ?.optJSONArray("sequentialLayouts")
            for (j in 0 until (sequential?.length() ?: 0)) {
                sequential!!.optJSONObject(j)
                    ?.optJSONObject("playerBytesAdLayoutRenderer")
                    ?.optJSONObject("renderingContent")
                    ?.optJSONObject("instreamVideoAdRenderer")?.let { ads += it }
            }
        }
        var total = 0.0
        for (ad in ads) {
            val seconds = if (ad.has("skipOffsetMilliseconds") && !ad.isNull("skipOffsetMilliseconds")) {
                ad.optDouble("skipOffsetMilliseconds") / 1000.0
            } else {
                ad.optString("playerVars").split('&')
                    .firstOrNull { it.startsWith("length_seconds=") }
                    ?.substringAfter('=')?.toDoubleOrNull()
            }
            if (seconds != null && seconds.isFinite() && seconds > 0.0) total += seconds
        }
        return total
    }

    /** The signed `/player` call as the TV app ([profile]), with its script's timestamp. */
    private fun tvPlayer(profile: TvProfile, videoId: String, signatureTimestamp: Int): JSONObject {
        val origin = "https://www.youtube.com"
        val clientJson = JSONObject()
            .put("clientName", "TVHTML5")
            .put("clientVersion", TV_CLIENT_VERSION)
            .put("userAgent", profile.userAgent)
            .put("hl", "en")
            .put("gl", "US")
            .put("visitorData", visitorData())
        profile.device.forEach { (key, value) -> clientJson.put(key, value) }
        val body = JSONObject()
            .put("context", JSONObject().put("client", clientJson))
            .put("videoId", videoId)
            .put(
                "playbackContext",
                JSONObject().put(
                    "contentPlaybackContext",
                    JSONObject()
                        .put("html5Preference", "HTML5_PREF_WANTS")
                        .put("signatureTimestamp", signatureTimestamp),
                ),
            )
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        val builder = Request.Builder()
            .url("$origin/youtubei/v1/player?prettyPrint=false")
            .post(body.toString().toRequestBody(JSON))
            .header("Content-Type", "application/json")
            .header("User-Agent", profile.userAgent)
            .header("X-YouTube-Client-Name", "7")
            .header("X-YouTube-Client-Version", TV_CLIENT_VERSION)
            .header("Origin", origin)
            .header("X-Origin", origin)
        visitor.data?.let { builder.header("X-Goog-Visitor-Id", it) }
        session.cookies?.takeIf { it.isNotBlank() }?.let { cookies ->
            builder.header("Cookie", cookies)
            authHeader(cookies, origin)?.let { builder.header("Authorization", it) }
            builder.identityHeaders()
        }
        val text = client.newCall(builder.build()).execute().use { response ->
            val answer = response.body?.string().orEmpty()
            visitor.save(responseVisitorData(answer))
            session.mergeServerCookies(response.headers("Set-Cookie"))
            if (!response.isSuccessful) throw IOException("HTTP error ${response.code}")
            answer
        }
        val root = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject()
        val status = root.optJSONObject("playabilityStatus")
        val code = status?.optString("status").orEmpty()
        if (code != "OK") {
            throw PlayerRefused(
                code.ifBlank { "UNPLAYABLE" },
                status?.optString("reason")?.takeIf { it.isNotBlank() } ?: "no reason given",
            )
        }
        return root
    }

    /** Has the web player's script ready before the first song asks for it. */
    fun prepareWebPlayer() {
        decoder.signatureTimestamp()
    }

    /** Has the TV player's script ready before the first song asks for it. */
    fun prepareTvPlayer() {
        decoder.signatureTimestamp(PlayerScript.TV)
    }

    /** The format to play, best first: see [PLAY_ITAGS] and [AAC_ITAGS]. */
    private fun pickAudioFormat(formats: List<JSONObject>, aacOnly: Boolean): JSONObject? =
        pickAudioFormat(formats, if (aacOnly) AAC_ITAGS.toList() else PLAY_ITAGS.toList())

    private fun pickAudioFormat(formats: List<JSONObject>, itags: List<Int>): JSONObject? {
        for (itag in itags) {
            originalTrack(formats, itag)?.let { return it }
        }
        return null
    }

    /**
     * The format with [itag] in the song's own language. A dubbed song repeats the itag once
     * per language, dubs first: the original track says so in its `xtags`, failing that the
     * default track is the song, failing that the first listed.
     */
    private fun originalTrack(formats: List<JSONObject>, itag: Int): JSONObject? {
        val matches = formats.filter { it.optInt("itag") == itag }
        if (matches.isEmpty()) return null
        return matches.firstOrNull { isOriginalTrack(it) }
            ?: matches.firstOrNull {
                it.optJSONObject("audioTrack")?.optBoolean("audioIsDefault") == true
            }
            ?: matches.first()
    }

    /** `xtags` (URL-safe base64) holds `acont=original` for the original audio track. */
    private fun isOriginalTrack(format: JSONObject): Boolean {
        val xtags = format.optString("xtags").takeIf { it.isNotBlank() } ?: return false
        val decoded = runCatching {
            val padded = xtags.trimEnd('=') + "=".repeat((4 - xtags.trimEnd('=').length % 4) % 4)
            java.util.Base64.getUrlDecoder().decode(padded)
        }.getOrNull() ?: return false
        val pair = byteArrayOf(0x05) + "acont".toByteArray() +
            byteArrayOf(0x12, 0x08) + "original".toByteArray()
        if (decoded.size < pair.size) return false
        return (0..decoded.size - pair.size).any { start ->
            (0 until pair.size).all { decoded[start + it] == pair[it] }
        }
    }

    /**
     * The URL of [format] with its challenges solved: either it comes plain, or as a
     * `signatureCipher` (`s=<challenge>&sp=<parameter>&url=<url>`).
     */
    private fun playableUrl(format: JSONObject): String? =
        playableUrl(format, PlayerScript.WEB)

    private fun playableUrl(format: JSONObject, script: PlayerScript): String? {
        val plain = format.optString("url").takeIf { it.isNotBlank() }
        val signed = plain ?: run {
            val cipher = format.optString("signatureCipher").takeIf { it.isNotBlank() } ?: return null
            val fields = cipher.split('&').associate { pair ->
                pair.substringBefore('=') to
                    URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
            }
            val base = fields["url"] ?: return null
            val scrambled = fields["s"] ?: return null
            val name = fields["sp"] ?: "signature"
            "$base&$name=${URLEncoder.encode(decoder.signature(scrambled, script), "UTF-8")}"
        }
        // Left unsolved, `n` slows the download to a crawl or has it refused.
        return THROTTLING.replace(signed) { match ->
            val solved = decoder.throttling(URLDecoder.decode(match.groupValues[2], "UTF-8"), script)
            match.groupValues[1] + URLEncoder.encode(solved, "UTF-8")
        }
    }

    /**
     * Whether googlevideo really serves [url]: past the first megabyte by default, which is
     * where it cuts streams it does not mean to serve whole; or its very last byte when
     * [lastByte] (the TV player's check). Asked before playing, so a refusal falls back
     * instead of stopping mid-song.
     */
    private fun streamAnswers(
        url: String,
        length: Long,
        userAgent: String,
        lastByte: Boolean = false,
    ): Boolean {
        val from = when {
            lastByte -> if (length > 0L) length - 1 else 0L
            length <= 0L -> 0L
            length > CUT_OFF_BYTES -> CUT_OFF_BYTES
            else -> length - 2
        }.coerceAtLeast(0L)
        val to = if (lastByte) from else from + 1
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Range", "bytes=$from-$to")
            .build()
        return runCatching {
            client.newCall(request).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /**
     * Whether the account has Premium, which is who the web player gives whole streams to.
     * Two checks, as the desktop client does, and either one saying yes is enough: YouTube's
     * own logo (YouTube Premium) and YouTube Music's account menu (Music Premium, which the
     * logo does not show). Null when neither could be read.
     */
    fun hasPremium(): Boolean? {
        if (session.cookies.isNullOrBlank()) return false
        val music = runCatching {
            musicPremiumInMenu(post("account/account_menu", JSONObject().put("context", context())))
        }.getOrNull()
        if (music == true) return true
        val youtube = runCatching {
            val home = postOn(
                "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false",
                JSONObject().put("browseId", "FEwhat_to_watch"),
            )
            val logo = home.optJSONObject("topbar")?.optJSONObject("desktopTopbarRenderer")
                ?.optJSONObject("logo")?.optJSONObject("topbarLogoRenderer")
            logo?.let {
                it.optJSONObject("iconImage")?.optString("iconType") == "YOUTUBE_PREMIUM_LOGO" ||
                    it.optJSONObject("tooltipText").textRuns().orEmpty()
                        .contains("premium", ignoreCase = true)
            }
        }.getOrNull()
        return youtube ?: music
    }

    /**
     * Whether an account menu is a Music Premium member's: it offers no upgrade and does list
     * "Paid memberships". Read by icons and page ids, never by the translated titles. Both are
     * asked for, because a country without Premium offers no upgrade either.
     */
    private fun musicPremiumInMenu(menu: JSONObject): Boolean? {
        if (parseAccount(menu) == null) return null
        val icons = mutableSetOf<String>()
        val pages = mutableSetOf<String>()
        walk(menu) { node ->
            node.optJSONObject("compactLinkRenderer")?.optJSONObject("icon")
                ?.optString("iconType")?.let(icons::add)
            node.optJSONObject("browseEndpoint")?.optString("browseId")?.let(pages::add)
            node.optJSONObject("urlEndpoint")?.optString("url")?.let(pages::add)
        }
        val upgrade = "UNLIMITED" in icons || "SPunlimited" in pages ||
            pages.any { it.contains("/music_premium") }
        val member = "MONETIZATION_ON" in icons || "SPmemberships" in pages ||
            pages.any { it.contains("/paid_memberships") }
        return !upgrade && member
    }

    /**
     * The signed `player` call, the same one YouTube Music's web player makes. Without
     * `contentCheckOk`/`racyCheckOk` an age-restricted track answers with a wall instead of
     * its stream even for an adult account.
     */
    private fun player(videoId: String, signatureTimestamp: Int): JSONObject {
        val context = context()
        context.getJSONObject("client").put("clientVersion", PLAYER_CLIENT_VERSION)
        val body = JSONObject()
            .put("context", context)
            .put("videoId", videoId)
            .put(
                "playbackContext",
                JSONObject().put(
                    "contentPlaybackContext",
                    JSONObject()
                        .put("html5Preference", "HTML5_PREF_WANTS")
                        .put("signatureTimestamp", signatureTimestamp),
                ),
            )
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        val request = signedRequest(
            url = "https://music.youtube.com/youtubei/v1/player?key=$INNERTUBE_KEY&prettyPrint=false",
            body = body,
            // The client identity the web player itself declares.
            extraHeaders = mapOf(
                "X-YouTube-Client-Name" to "67",
                "X-YouTube-Client-Version" to PLAYER_CLIENT_VERSION,
            ),
            userAgent = AudioClient.WEB,
        )
        // The player refusing (no session, poToken, bot wall) is a normal outcome, not a
        // failure: the caller falls back to the extractor.
        return (runCatching { exec(request, "player") }.getOrNull() ?: JSONObject())
            .also { noteLoudness(videoId, it) }
    }

    /**
     * Tells YouTube the account listened to a song, so it is in its history and counts for
     * its recommendations: what music.youtube.com does when a song starts, through the
     * address its own player answer carries. True when YouTube took it.
     */
    fun reportPlay(videoId: String): Boolean {
        val cookies = session.cookies?.takeIf { it.isNotBlank() } ?: return false
        val base = player(videoId, decoder.signatureTimestamp())
            .optJSONObject("playbackTracking")?.optJSONObject("videostatsPlaybackUrl")
            ?.optString("baseUrl")?.toHttpUrlOrNull() ?: return false
        // The session goes with it: only to YouTube, whatever the answer says.
        if (!base.isHttps || base.topPrivateDomain() != "youtube.com") return false
        val nonce = String(CharArray(16) { NONCE_ALPHABET[random.nextInt(NONCE_ALPHABET.length)] })
        val url = base.newBuilder()
            .setQueryParameter("ver", "2")
            .setQueryParameter("c", "WEB_REMIX")
            .setQueryParameter("cpn", nonce)
            .build()
        val origin = "https://music.youtube.com"
        val request = Request.Builder().url(url)
            .header("User-Agent", AudioClient.WEB)
            .header("Referer", "$origin/")
            .header("Cookie", cookies)
            .apply { authHeader(cookies, origin)?.let { header("Authorization", it) } }
            .identityHeaders()
            .build()
        return client.newCall(request).execute().use { it.isSuccessful }
    }

    private val random = SecureRandom()

    // ---- Explore -------------------------------------------------------------------------

    /** The moods and genres of Explore, in the groups YouTube Music has them. */
    fun moods(): List<MoodGroup> = feedSections(browse("FEmusic_moods_and_genres"))
        .mapNotNull { it.optJSONObject("gridRenderer") }
        .mapNotNull { grid ->
            val title = grid.optJSONObject("header")?.optJSONObject("gridHeaderRenderer")
                ?.optJSONObject("title").textRuns() ?: return@mapNotNull null
            val moods = grid.optJSONArray("items")?.objectList().orEmpty().mapNotNull { item ->
                val button = item.optJSONObject("musicNavigationButtonRenderer")
                val params = button?.optJSONObject("clickCommand")?.optJSONObject("browseEndpoint")
                    ?.optString("params")?.takeIf { it.isNotBlank() }
                val name = button?.optJSONObject("buttonText").textRuns()
                if (params == null || name == null) return@mapNotNull null
                val color = button?.optJSONObject("solid")?.optLong("leftStripeColor") ?: 0L
                Mood(name, params, color.toInt())
            }
            MoodGroup(title, moods).takeIf { moods.isNotEmpty() }
        }

    /** The playlists of one mood or genre. */
    fun mood(params: String): List<FeedSection> = parseFeed(
        post(
            "browse",
            JSONObject().put("context", context())
                .put("browseId", "FEmusic_moods_and_genres_category")
                .put("params", params),
        ),
    )

    fun newAlbums(): List<Collection> = feedSections(browse("FEmusic_new_releases_albums"))
        .mapNotNull { it.optJSONObject("gridRenderer") }
        .flatMap { parseItems(it.optJSONArray("items")).second }

    /** The charts of the country: their playlists, and the artists most listened to. */
    fun charts(): Pair<List<FeedSection>, List<SearchResult.Artist>> {
        val root = browse("FEmusic_charts")
        val artists = feedSections(root).mapNotNull { it.optJSONObject("musicCarouselShelfRenderer") }
            .flatMap { it.optJSONArray("contents")?.objectList().orEmpty() }
            .mapNotNull(::artistRow)
        return parseFeed(root) to artists.distinctBy { it.url }
    }

    /** An artist's row in a list, or null for a row of anything else. */
    private fun artistRow(item: JSONObject): SearchResult.Artist? {
        val renderer = item.optJSONObject("musicResponsiveListItemRenderer") ?: return null
        val id = renderer.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
            ?.optString("browseId")?.let(::artistChannelOf) ?: return null
        return SearchResult.Artist(
            name = flexText(renderer, 0) ?: return null,
            url = "https://www.youtube.com/channel/$id",
            thumbnail = renderer.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail").bestThumbUrl(),
        )
    }

    /** The channel of an artist's page. In the library's own list it comes as `MPLAUC…`. */
    private fun artistChannelOf(browseId: String): String? =
        browseId.removePrefix("MPLA").takeIf { it.startsWith("UC") }

    /** The sections of a page of one column, which is how most of YouTube Music's come. */
    private fun feedSections(root: JSONObject): List<JSONObject> = root.optJSONObject("contents")
        ?.optJSONObject("singleColumnBrowseResultsRenderer")
        ?.optJSONArray("tabs")?.optJSONObject(0)
        ?.optJSONObject("tabRenderer")?.optJSONObject("content")
        ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
        ?.objectList().orEmpty()

    // ---- Links ---------------------------------------------------------------------------

    /** A song by its id alone, as the queue lists it, or null when there is no such song. */
    fun song(videoId: String): Track? = radioPanel(
        post(
            "next",
            JSONObject().put("context", context())
                .put("videoId", videoId)
                .put("isAudioOnly", true)
                .put("enablePersistentPlaylistPanel", true),
        ),
    ).first.firstOrNull { it.id == videoId }

    /** The list of songs of an album, from its page (`MPREb…`). */
    fun albumPlaylistId(browseId: String): String? {
        var found: String? = null
        walk(browse(browseId)) { node ->
            val id = node.optString("playlistId")
            if (found == null && id.startsWith("OLAK5uy_")) found = id
        }
        return found
    }

    /**
     * Runs a signed request and returns the answer, throwing like [post] does on failure.
     *
     * Being signed out is decided by what YouTube says, not by one bad status: a 401/403 is
     * sent again (a refused request changed nothing), and the cookies are only dropped when
     * YouTube's own site no longer recognises them ([confirmSignedIn]). A captive portal or
     * a momentary refusal therefore never signs the account out.
     */
    private fun exec(request: Request, name: String, revokeOnAuthFailure: Boolean = true): JSONObject {
        var attempt = 0
        while (true) {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                Log.d("YtmSession", "$name -> ${response.code}")
                visitor.save(responseVisitorData(text))
                session.mergeServerCookies(response.headers("Set-Cookie"))
                if (response.code == 401 || response.code == 403) {
                    // Only a session can be refused: retrying an anonymous call would just
                    // make the guest wait for an answer that will not change.
                    if (session.signedIn && attempt < AUTH_RETRY_DELAYS_MS.size) {
                        Thread.sleep(AUTH_RETRY_DELAYS_MS[attempt])
                        attempt++
                        // `use` closes this answer; the loop sends the same request again.
                        return@use Unit
                    }
                    // A call the app can live without (the picker's ticks, for instance) must
                    // not throw the session away: it answers 401 for its own reasons now and
                    // then, and the answer without its ticks is still an answer.
                    if (revokeOnAuthFailure && session.signedIn && confirmSignedIn() == false) {
                        session.markRevoked()
                    }
                    throw IOException(str(R.string.youtube_rejected_the_request_http, response.code))
                }
                if (!response.isSuccessful) throw IOException("YouTube Music HTTP ${response.code}")
                // HTTP 200 can still be the signed-out page, and YouTube says so in the
                // response context; that one really is a session gone.
                if (revokeOnAuthFailure && session.signedIn && loggedOutAnswer(text)) {
                    Log.w("YtmSession", "$name answered as signed out")
                    // Confirm with the site before dropping a session, so a cached or
                    // proxied answer can't log the account out on its own.
                    if (confirmSignedIn() == false) session.markRevoked()
                }
                return JSONObject(text)
            }
        }
    }

    /** Whether a signed-in answer says it was actually served signed out. */
    private fun loggedOutAnswer(text: String): Boolean = runCatching {
        val services = JSONObject(text).optJSONObject("responseContext")
            ?.optJSONArray("serviceTrackingParams") ?: return@runCatching false
        for (service in 0 until services.length()) {
            val params = services.optJSONObject(service)?.optJSONArray("params") ?: continue
            for (i in 0 until params.length()) {
                val param = params.optJSONObject(i) ?: continue
                if (param.optString("key") == "logged_in" && param.optString("value") == "0") {
                    return@runCatching true
                }
            }
        }
        false
    }.getOrDefault(false)

    /**
     * Whether YouTube still knows the stored cookies, checked the way the desktop client
     * does: load youtube.com with them and look for the signed-in page's session id.
     * `null` when the answer can't tell (network error), so a flaky connection never signs
     * anyone out.
     */
    fun confirmSignedIn(): Boolean? {
        val cookies = session.cookies?.takeIf { it.isNotBlank() } ?: return false
        return confirmCookies(cookies, merge = true)
    }

    /**
     * The youtube.com session check behind [confirmSignedIn] and [verifyCookies]. When [merge]
     * is set the renewed cookies go back into the stored session; a check of cookies that are
     * not stored yet must not touch it.
     */
    private fun confirmCookies(cookies: String, merge: Boolean = false): Boolean? {
        val request = Request.Builder()
            .url("https://www.youtube.com/results?search_query=")
            .header("User-Agent", USER_AGENT)
            .header("Cookie", cookies)
            .header("Accept-Language", "en")
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (merge) session.mergeServerCookies(response.headers("Set-Cookie"))
                when {
                    response.code == 401 || response.code == 403 -> false
                    !response.isSuccessful -> null
                    else -> response.body?.string().orEmpty().contains("\"USER_SESSION_ID\":\"")
                }
            }
        } catch (error: IOException) {
            null
        }
    }


    /** Reads the browsing identity out of an answer, or null when it carries none. */
    private fun responseVisitorData(text: String): String? = runCatching {
        JSONObject(text).optJSONObject("responseContext")
            ?.optString("visitorData")
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * Asks YouTube to rotate the session cookies, which keeps a stored session alive for weeks
     * without the user having to log in again. Returns true when the session is still valid.
     */
    fun rotateCookies(): Boolean {
        val cookies = session.cookies?.takeIf { it.isNotBlank() } ?: return false
        val auth = authHeader(cookies, "https://music.youtube.com") ?: return false
        val request = Request.Builder()
            .url("https://accounts.youtube.com/RotateCookies")
            .post("".toRequestBody(JSON))
            .header("Content-Type", "application/json")
            .header("Cookie", cookies)
            .header("Authorization", auth)
            .identityHeaders()
            .header("X-Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("User-Agent", USER_AGENT)
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                android.util.Log.d("YtmSession", "rotateCookies -> ${response.code}")
                session.mergeServerCookies(response.headers("Set-Cookie"))
                when {
                    response.code == 401 || response.code == 403 -> {
                        // Only drop the session when YouTube's own site agrees it is gone: a
                        // proxy or a captive portal can answer 401 without it being over.
                        val stillSignedIn = confirmSignedIn()
                        if (stillSignedIn == false) session.markRevoked()
                        stillSignedIn != false
                    }
                    // 400 means "nothing to rotate right now"; the session is fine.
                    response.isSuccessful || response.code == 400 -> true
                    else -> false
                }
            }
        } catch (error: IOException) {
            false
        }
    }

    // ---- Home feed parsing ----------------------------------------------------------------

    private fun parseFeed(root: JSONObject): List<FeedSection> {
        val sections = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?: return emptyList()
        val result = mutableListOf<FeedSection>()
        for (i in 0 until sections.length()) {
            val item = sections.optJSONObject(i) ?: continue
            val carousel = item.optJSONObject("musicCarouselShelfRenderer")
            if (carousel != null) {
                val title = carousel.optJSONObject("header")
                    ?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
                    ?.optJSONObject("title").textRuns() ?: continue
                val parsed = parseItems(carousel.optJSONArray("contents"))
                if (parsed.first.isNotEmpty() || parsed.second.isNotEmpty()) {
                    result.add(FeedSection(title, parsed.first.take(20), parsed.second.take(20)))
                }
                continue
            }
            val shelf = item.optJSONObject("musicShelfRenderer") ?: continue
            val title = shelf.optJSONObject("header")
                ?.optJSONObject("musicHeaderRenderer")
                ?.optJSONObject("title").textRuns()
                ?: shelf.optJSONObject("title").textRuns()
                ?: continue
            val parsed = parseItems(shelf.optJSONArray("contents"))
            if (parsed.first.isNotEmpty() || parsed.second.isNotEmpty()) {
                result.add(FeedSection(title, parsed.first.take(20), parsed.second.take(20)))
            }
        }
        return result
    }

    private fun parseItems(items: JSONArray?): Pair<List<Track>, List<Collection>> {
        if (items == null) return emptyList<Track>() to emptyList()
        val songs = mutableListOf<Track>()
        val collections = mutableListOf<Collection>()
        for (i in 0 until items.length()) {
            val entry = items.optJSONObject(i) ?: continue
            entry.optJSONObject("musicTwoRowItemRenderer")?.let { renderer ->
                val track = twoRowTrack(renderer)
                if (track != null) {
                    songs.add(track)
                } else {
                    twoRowCollection(renderer)?.let(collections::add)
                }
            }
            entry.optJSONObject("musicResponsiveListItemRenderer")?.let { renderer ->
                responsiveTrack(renderer)?.let(songs::add)
            }
        }
        return songs.distinctBy { it.id } to collections.distinctBy { it.url }
    }

    private fun JSONObject.isExplicitItem(): Boolean {
        val badges = optJSONArray("badges") ?: return false
        for (i in 0 until badges.length()) {
            val badge = badges.optJSONObject(i)?.optJSONObject("musicInlineBadgeRenderer")
            val iconType = badge?.optJSONObject("icon")?.optString("iconType").orEmpty()
            val label = badge?.optJSONObject("accessibilityData")?.optJSONObject("accessibilityData")?.optString("label").orEmpty()
            if (iconType.contains("EXPLICIT", ignoreCase = true) || label.contains("Explicit", ignoreCase = true) || label.contains("Explícito", ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    private fun twoRowTrack(renderer: JSONObject): Track? {
        val videoId = renderer.optJSONObject("navigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId").orEmpty()
        if (videoId.isBlank()) return null
        val title = renderer.optJSONObject("title").textRuns() ?: return null
        val subtitle = renderer.optJSONObject("subtitle").textRuns().orEmpty()
        return Track(
            id = videoId,
            title = title,
            artist = subtitle.ifBlank { "YouTube Music" },
            thumbnail = renderer.optJSONObject("thumbnailRenderer")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail").bestThumbUrl(),
            durationSeconds = 0,
            url = "https://music.youtube.com/watch?v=$videoId",
            isExplicit = renderer.isExplicitItem(),
            artistId = renderer.optJSONObject("subtitle").artistChannel(),
        )
    }

    private fun twoRowCollection(renderer: JSONObject): Collection? {
        val title = renderer.optJSONObject("title").textRuns() ?: return null
        val endpoint = renderer.optJSONObject("navigationEndpoint")
        val browse = endpoint?.optJSONObject("browseEndpoint")
        val pageType = browse?.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")
            ?.optString("pageType").orEmpty()
        // An artist's card ("You might also like") is not a list of songs.
        if (pageType == "MUSIC_PAGE_TYPE_ARTIST") return null
        val browseId = browse?.optString("browseId").orEmpty()
        val overlayId = renderer.optJSONObject("thumbnailOverlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")
            ?.optJSONObject("watchPlaylistEndpoint")
            ?.optString("playlistId").orEmpty()
        val watchId = endpoint?.optJSONObject("watchPlaylistEndpoint")
            ?.optString("playlistId").orEmpty()
        val playlistId = when {
            pageType == "MUSIC_PAGE_TYPE_ALBUM" -> overlayId
            browseId.startsWith("VL") -> browseId.removePrefix("VL")
            watchId.isNotBlank() -> watchId
            else -> browseId.removePrefix("VL")
        }
        if (playlistId.isBlank()) return null
        val type = when {
            pageType == "MUSIC_PAGE_TYPE_ALBUM" || playlistId.startsWith("OLAK5uy_") ->
                CollectionType.ALBUM
            playlistId.startsWith("RD") -> CollectionType.MIX
            else -> CollectionType.PLAYLIST
        }
        return Collection(
            url = "https://music.youtube.com/playlist?list=$playlistId",
            title = title,
            subtitle = collectionArtist(renderer.optJSONObject("subtitle").textRuns().orEmpty()),
            thumbnail = renderer.optJSONObject("thumbnailRenderer")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail").bestThumbUrl(),
            type = type,
        )
    }

    private fun responsiveTrack(renderer: JSONObject): Track? {
        val playlistItemData = renderer.optJSONObject("playlistItemData")
        val videoId = playlistItemData
            ?.optString("videoId").orEmpty()
            .ifBlank {
                renderer.optJSONObject("overlay")
                    ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                    ?.optJSONObject("content")
                    ?.optJSONObject("musicPlayButtonRenderer")
                    ?.optJSONObject("playNavigationEndpoint")
                    ?.optJSONObject("watchEndpoint")
                    ?.optString("videoId").orEmpty()
            }
        if (videoId.isBlank()) return null
        val setVideoId = playlistItemData?.optString("playlistSetVideoId").orEmpty().takeIf { it.isNotBlank() }
        val title = flexText(renderer, 0) ?: return null
        val artist = flexText(renderer, 1).orEmpty()
        val duration = parseDuration(
            renderer.optJSONArray("fixedColumns")
                ?.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")
                ?.optJSONObject("text").textRuns(),
        )
        return Track(
            id = videoId,
            title = title,
            artist = artist.ifBlank { "YouTube Music" },
            thumbnail = renderer.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail").bestThumbUrl(),
            durationSeconds = duration,
            url = "https://music.youtube.com/watch?v=$videoId",
            isExplicit = renderer.isExplicitItem(),
            setVideoId = setVideoId,
            artistId = renderer.optJSONArray("flexColumns")
                ?.optJSONObject(1)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text").artistChannel(),
        )
    }

    /** The channel of the first artist a line of text links to, for opening its page. */
    private fun JSONObject?.artistChannel(): String? =
        this?.optJSONArray("runs")?.objectList()?.firstNotNullOfOrNull { run ->
            run.optJSONObject("navigationEndpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                ?.takeIf { it.startsWith("UC") }
        }

    private fun flexText(renderer: JSONObject, index: Int): String? =
        renderer.optJSONArray("flexColumns")
            ?.optJSONObject(index)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text").textRuns()

    private fun collectionArtist(subtitle: String): String {
        var value = subtitle.trim()
        for (prefix in listOf("Álbum", "Album", "Single", "Sencillo", "EP", "Playlist")) {
            if (value.startsWith(prefix, ignoreCase = true)) {
                value = value.removePrefix(prefix).trimStart(' ', '•', '·', '-', '|')
            }
        }
        return value.trim().ifBlank { "YouTube Music" }
    }

    // ---- Radio ---------------------------------------------------------------------------

    /**
     * The songs YouTube Music's radio for [videoId] recommends after it: the same list the web
     * player builds when you press "Start radio". It works signed in and signed out, so it is
     * what autoplay tops a queue up with.
     *
     * The radio is asked as a mix playlist (`RDAMVM<videoId>`) on the `next` endpoint, the way
     * the web client does; [pages] continuation pages are read after the first one, and a page
     * that fails keeps what came before. The seed itself is taken out: it is playing already.
     */
    fun radio(videoId: String, pages: Int = 2): List<Track> {
        val songs = mutableListOf<Track>()
        var token: String? = null
        runCatching {
            val body = JSONObject()
                .put("context", context())
                .put("playlistId", "RDAMVM$videoId")
                .put("params", RADIO_PARAMS)
                .put("enablePersistentPlaylistPanel", true)
                .put("isAudioOnly", true)
                .put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
            val first = post("next", body)
            val (items, firstToken) = radioPanel(first)
            songs += items
            token = firstToken
        }.onFailure { Log.d(LIBRARY_TAG, "Radio for $videoId failed: ${it.message}") }
        var page = 1
        while (page < pages && songs.size < RADIO_MIN) {
            val current = token ?: break
            token = null
            val pageTracks = runCatching {
                val body = JSONObject()
                    .put("context", context())
                    .put("continuation", current)
                    .put("enablePersistentPlaylistPanel", true)
                    .put("isAudioOnly", true)
                val (items, next) = radioPanel(post("next", body), continuation = true)
                token = next
                items
            }.onFailure { Log.d(LIBRARY_TAG, "Radio for $videoId (page $page) failed: ${it.message}") }
                .getOrNull().orEmpty()
            if (pageTracks.isEmpty()) break
            songs += pageTracks
            page++
        }
        // YouTube answers a radio with the seed first: it is the song already playing.
        return songs.distinctBy { it.id }.filterNot { it.id == videoId }
    }

    /** The songs of a radio answer, plus the token for the page after them. */
    private fun radioPanel(root: JSONObject, continuation: Boolean = false): Pair<List<Track>, String?> {
        val panel = if (continuation) {
            root.optJSONObject("continuationContents")?.optJSONObject("playlistPanelContinuation")
        } else {
            root.optJSONObject("contents")
                ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
                ?.optJSONObject("tabbedRenderer")
                ?.optJSONObject("watchNextTabbedResultsRenderer")
                ?.optJSONArray("tabs")?.optJSONObject(0)
                ?.optJSONObject("tabRenderer")?.optJSONObject("content")
                ?.optJSONObject("musicQueueRenderer")?.optJSONObject("content")
                ?.optJSONObject("playlistPanelRenderer")
        } ?: return emptyList<Track>() to null
        val tracks = panel.optJSONArray("contents")?.objectList()
            ?.mapNotNull { item ->
                // A row with a queue grip wraps the song's own renderer.
                val renderer = item.optJSONObject("playlistPanelVideoWrapperRenderer")
                    ?.optJSONObject("primaryRenderer")
                    ?.optJSONObject("playlistPanelVideoRenderer")
                    ?: item.optJSONObject("playlistPanelVideoRenderer")
                    ?: return@mapNotNull null
                panelTrack(renderer)
            }
            .orEmpty()
        return tracks to continuationToken(panel)
    }

    /** A song of a radio panel: id, title, artist, length and cover, as the queue rows want. */
    private fun panelTrack(renderer: JSONObject): Track? {
        val videoId = renderer.optString("videoId")
            .ifBlank {
                renderer.optJSONObject("navigationEndpoint")
                    ?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
            }
        if (videoId.isBlank()) return null
        val title = renderer.optJSONObject("title").textRuns() ?: return null
        val artist = renderer.optJSONObject("longBylineText")?.firstRun()
            ?: renderer.optJSONObject("shortBylineText")?.firstRun()
        val duration = parseDuration(renderer.optJSONObject("lengthText").textRuns())
        return Track(
            id = videoId,
            title = title,
            artist = artist.orEmpty().ifBlank { "YouTube Music" },
            thumbnail = renderer.optJSONObject("thumbnail").bestThumbUrl(),
            durationSeconds = duration,
            url = "https://music.youtube.com/watch?v=$videoId",
            isExplicit = renderer.isExplicitItem(),
            artistId = renderer.optJSONObject("longBylineText").artistChannel(),
        )
    }

    // ---- Lyrics --------------------------------------------------------------------------

    /**
     * The lyrics of a song's own Lyrics tab, or null when it has none. The web page has them
     * as plain text and the mobile app's with each line's time, so both are asked for. Sent
     * without the account, so looking a lyric up leaves no trace on it. Throws when YouTube
     * cannot be reached, which is not the same as having no lyrics.
     */
    fun lyrics(videoId: String, durationSeconds: Long): Lyrics? {
        val watch = anonymous("next", anonymousBody().put("videoId", videoId))
        var page: String? = null
        walk(watch) { node ->
            val id = node.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
            if (page == null && id.startsWith("MPLY")) page = id
        }
        val browseId = page ?: return null
        val timed = runCatching { timedLyrics(browseId, durationSeconds) }
            .onFailure { Log.d(LIBRARY_TAG, "Timed lyrics for $videoId: ${it.message}") }
            .getOrNull().orEmpty()
        val sections = anonymous("browse", anonymousBody().put("browseId", browseId))
            .optJSONObject("contents")?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")?.objectList().orEmpty()
        val plain = sections.firstNotNullOfOrNull { section ->
            section.optJSONObject("musicDescriptionShelfRenderer")
                ?.optJSONObject("description").textRuns()
        }
        if (timed.isEmpty() && plain == null) return null
        return Lyrics(lines = timed, plain = plain, instrumental = false, source = "YouTube Music")
    }

    /**
     * Every line with its time, as the Android app gets them, or nothing when one line lacks
     * its own or they run past the song's end (they are another version's then).
     */
    private fun timedLyrics(browseId: String, durationSeconds: Long): List<LyricLine> {
        val body = JSONObject()
            .put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", "ANDROID_MUSIC")
                        .put("clientVersion", ANDROID_CLIENT_VERSION)
                        .put("hl", contentLanguage())
                        .put("gl", countryCode()),
                ),
            )
            .put("browseId", browseId)
        val root = anonymous(
            endpoint = "browse",
            body = body,
            // Only the lines: the whole answer is over 600 KB of layout.
            query = "&fields=$TIMED_LYRICS_FIELDS",
            headers = mapOf(
                "User-Agent" to "com.google.android.apps.youtube.music/$ANDROID_CLIENT_VERSION " +
                    "(Linux; U; Android 14) gzip",
                "X-YouTube-Client-Name" to "21",
                "X-YouTube-Client-Version" to ANDROID_CLIENT_VERSION,
            ),
        )
        var rows: List<JSONObject> = emptyList()
        walk(root) { node -> node.optJSONArray("timedLyricsData")?.let { rows = it.objectList() } }
        val lines = rows.map { row ->
            val start = row.optJSONObject("cueRange")?.optString("startTimeMilliseconds")
                ?.toLongOrNull() ?: return emptyList()
            LyricLine(start, row.optString("lyricLine").trim())
        }
        if (durationSeconds > 0 && lines.any { it.timeMs > (durationSeconds + 1) * 1000 }) {
            return emptyList()
        }
        return lines.filter { it.text.isNotEmpty() && it.text != "♪" }
    }

    private fun anonymousBody(): JSONObject =
        JSONObject().put("context", context(includeIdentity = false))

    /** A request that carries nothing of the account, whether or not there is a session. */
    private fun anonymous(
        endpoint: String,
        body: JSONObject,
        query: String = "",
        headers: Map<String, String> = emptyMap(),
    ): JSONObject {
        val request = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false$query")
            .post(body.toString().toRequestBody(JSON))
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://music.youtube.com")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("YouTube Music HTTP ${response.code}")
            JSONObject(response.body?.string().orEmpty())
        }
    }

    // ---- Artist pages --------------------------------------------------------------------

    /** The songs, albums and playlists of an artist's own page, by its channel. */
    fun artistLists(channelId: String): ArtistLists {
        val sections = browse(channelId).optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
            ?.objectList().orEmpty()
        val songs = sections.mapNotNull { it.optJSONObject("musicShelfRenderer") }
            .flatMap { parseItems(it.optJSONArray("contents")).first }
        val lists = sections.mapNotNull { it.optJSONObject("musicCarouselShelfRenderer") }
            .flatMap { parseItems(it.optJSONArray("contents")).second }
            .distinctBy { it.url }
        val (albums, playlists) = lists.partition { it.type == CollectionType.ALBUM }
        return ArtistLists(songs, albums, playlists)
    }

    // ---- Playlist pages ------------------------------------------------------------------

    /**
     * A playlist as YouTube Music's own page has it: every song with its entry id
     * (`setVideoId`, what moving or removing it takes) and whether the account owns it, which
     * is what makes it editable. Null when the answer is not a playlist page.
     *
     * A page holds about a hundred songs. A later one failing keeps those already read.
     */
    fun playlistPage(playlistId: String, maxPages: Int = PLAYLIST_PAGES): PlaylistDetail? {
        val root = browse("VL$playlistId")
        val columns = root.optJSONObject("contents")
            ?.optJSONObject("twoColumnBrowseResultsRenderer") ?: return null
        val first = columns.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
            ?.optJSONObject(0) ?: return null
        // The account's own playlists wrap the header in an editable one.
        val own = first.optJSONObject("musicEditablePlaylistDetailHeaderRenderer")
        val header = first.optJSONObject("musicResponsiveHeaderRenderer")
            ?: own?.optJSONObject("header")?.optJSONObject("musicResponsiveHeaderRenderer")
            ?: return null
        val section = columns.optJSONObject("secondaryContents")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")?.optJSONObject(0)
        val shelf = section?.optJSONObject("musicPlaylistShelfRenderer")
            ?: section?.optJSONObject("musicShelfRenderer")
        var items = shelf?.optJSONArray("contents")?.objectList().orEmpty()
        var token = trailingToken(items) ?: shelf?.let(::continuationToken)
        val tracks = playlistTracks(items).toMutableList()
        var page = 1
        while (token != null && page < maxPages) {
            val body = JSONObject().put("context", context()).put("continuation", token)
            val next = runCatching { shelfItems(post("browse", body)) }
                .onFailure { Log.d(LIBRARY_TAG, "Page $page of $playlistId: ${it.message}") }
                .getOrNull() ?: break
            items = next.first
            token = next.second
            if (items.isEmpty()) break
            tracks += playlistTracks(items)
            page++
        }
        val owner = header.optJSONObject("facepile")?.optJSONObject("avatarStackViewModel")
            ?.optJSONObject("text")?.optString("content")?.takeIf { it.isNotBlank() }
            ?: header.optJSONObject("straplineTextOne").textRuns()
        return PlaylistDetail(
            url = "https://music.youtube.com/playlist?list=$playlistId",
            title = header.optJSONObject("title").textRuns() ?: "Playlist",
            subtitle = owner ?: "YouTube Music",
            thumbnail = header.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail").bestThumbUrl()
                ?: tracks.firstOrNull()?.thumbnail,
            type = CollectionType.PLAYLIST,
            tracks = tracks,
            editable = own != null,
        )
    }

    /** The songs of a playlist page, without the greyed-out ones nobody can play. */
    private fun playlistTracks(items: List<JSONObject>): List<Track> = items
        .mapNotNull { it.optJSONObject("musicResponsiveListItemRenderer") }
        .filterNot {
            it.optString("musicItemRendererDisplayPolicy") ==
                "MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT"
        }
        .mapNotNull(::responsiveTrack)

    // ---- Account library ----------------------------------------------------------------

    /**
     * Reads the playback history from the account (`FEmusic_history`).
     */
    fun accountHistory(pages: Int = 2): List<Track> {
        if (session.cookies.isNullOrBlank()) return emptyList()
        val out = mutableListOf<Track>()
        var body = JSONObject()
            .put("context", context())
            .put("browseId", "FEmusic_history")
        var left = pages.coerceAtLeast(1)
        while (left-- > 0) {
            val root = runCatching { post("browse", body) }.getOrNull() ?: break
            val (items, next) = shelfItems(root)
            items.forEach { item ->
                val renderer = item.optJSONObject("musicResponsiveListItemRenderer")
                    ?: item.optJSONObject("musicTwoRowItemRenderer")
                if (renderer != null) {
                    val track = if (renderer.has("flexColumns")) responsiveTrack(renderer) else twoRowTrack(renderer)
                    track?.let { out.add(it) }
                }
            }
            if (next.isNullOrBlank()) break
            body = JSONObject().put("context", context()).put("continuation", next)
        }
        return out.distinctBy { it.id }
    }

    /**
     * The songs the account likes: its "Liked Music" playlist, newest first. Not
     * Library › Songs, which is another list and leaves many liked ones out. Null when it could not be read, which is not the same as liking nothing.
     */
    fun likedSongs(): List<Track>? {
        if (session.cookies.isNullOrBlank()) return null
        return playlistPage(LIKED_SONGS)?.tracks?.distinctBy { it.id }
    }

    /**
     * The playlists saved to the account, in the same order Library › Playlists shows them.
     * Only lists: the albums of the account are not playlists and the app has no album page,
     * so their cards are skipped here. Needs a session.
     */
    fun savedPlaylists(pages: Int = 2): List<Collection> = savedLists(SAVED_PLAYLISTS_TOKEN, pages)

    /** The albums saved to the account, the latest first. */
    fun savedAlbums(): List<Collection> = savedLists(SAVED_ALBUMS_TOKEN, pages = 20)

    /** The artists the account is subscribed to. */
    fun subscribedArtists(): List<SearchResult.Artist> {
        if (session.cookies.isNullOrBlank()) return emptyList()
        val out = mutableListOf<SearchResult.Artist>()
        var (items, token) = shelfItems(browse("FEmusic_library_corpus_artists"))
        var page = 1
        while (true) {
            out += items.mapNotNull(::artistRow)
            val next = token ?: break
            if (items.isEmpty() || page++ >= 20) break
            val body = JSONObject().put("context", context()).put("continuation", next)
            val answer = runCatching { shelfItems(post("browse", body)) }.getOrNull() ?: break
            items = answer.first
            token = answer.second
        }
        return out.distinctBy { it.url }
    }

    private fun savedLists(firstToken: String, pages: Int): List<Collection> {
        if (session.cookies.isNullOrBlank()) return emptyList()
        val out = mutableListOf<Collection>()
        // The fixed token the web uses to open that library page sorted by recent activity.
        var body = JSONObject()
            .put("context", context())
            .put("continuation", firstToken)
        var left = pages.coerceAtLeast(1)
        while (left-- > 0) {
            val root = runCatching { post("browse", body) }.getOrNull() ?: break
            val page = savedGrid(root)
            out.addAll(page.first)
            if (page.second.isNullOrBlank()) break
            body = JSONObject().put("context", context()).put("continuation", page.second)
        }
        return out.distinctBy { it.url }
    }

    /** Like or un-like a song for the account. True when YouTube confirmed the change. */
    fun setTrackLiked(videoId: String, liked: Boolean): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        val body = JSONObject()
            .put("context", context())
            .put("target", JSONObject().put("videoId", videoId))
        return runCatching {
            val answer = post(if (liked) "like/like" else "like/removelike", body)
            answer.confirmed()
        }.onFailure { android.util.Log.d(LIBRARY_TAG, "Like failed: ${it.message}") }
            .getOrDefault(false)
    }

    /**
     * "No me gusta" for the account: YouTube stops recommending the song, and takes its like
     * away if it had one. [setTrackLiked] with false is what takes either of them back.
     */
    fun setTrackDisliked(videoId: String): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        val body = JSONObject()
            .put("context", context())
            .put("target", JSONObject().put("videoId", videoId))
        return runCatching { post("like/dislike", body).confirmed() }
            .onFailure { Log.d(LIBRARY_TAG, "Dislike failed: ${it.message}") }
            .getOrDefault(false)
    }

    /** Save (or un-save) one of the account's own playlists or a playlist from the catalog. */
    fun setPlaylistSaved(playlistId: String, saved: Boolean): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        val body = JSONObject()
            .put("context", context())
            .put("target", JSONObject().put("playlistId", playlistId))
        return runCatching {
            post(if (saved) "like/like" else "like/removelike", body).confirmed()
        }.onFailure { android.util.Log.d(LIBRARY_TAG, "Saving playlist failed: ${it.message}") }
            .getOrDefault(false)
    }

    /** "STATUS_SUCCEEDED", or an answer without a status: both mean YouTube did it. */
    private fun JSONObject.confirmed(): Boolean {
        val status = optString("status")
        return status.isBlank() || status.contains("SUCCEEDED", ignoreCase = true)
    }

    // ---- Own playlists -------------------------------------------------------------------

    /**
     * Creates a private playlist on the account, with [videoIds] in it if any, and returns its
     * id. What the app's own playlists are mirrored in when there is a session.
     */
    fun createPlaylist(title: String, videoIds: List<String> = emptyList()): String? {
        if (session.cookies.isNullOrBlank()) return null
        val body = JSONObject()
            .put("context", context())
            .put("title", title.trim().filterNot { it == '<' || it == '>' })
            .put("description", "")
            .put("privacyStatus", "PRIVATE")
        if (videoIds.isNotEmpty()) body.put("videoIds", JSONArray(videoIds))
        return runCatching {
            post("playlist/create", body).optString("playlistId").takeIf { it.isNotBlank() }
        }.onFailure { Log.d(LIBRARY_TAG, "Creating playlist failed: ${it.message}") }
            .getOrNull()
    }

    /** Adds [videoIds] to one of the account's playlists. True when YouTube confirmed it. */
    fun addToPlaylist(playlistId: String, videoIds: List<String>): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        if (videoIds.isEmpty()) return false
        // DROP_DUPLICATE: a song the list already has is not added twice.
        val actions = JSONArray(videoIds.map { videoId ->
            JSONObject()
                .put("action", "ACTION_ADD_VIDEO")
                .put("addedVideoId", videoId)
                .put("dedupeOption", "DEDUPE_OPTION_DROP_DUPLICATE")
        })
        return editPlaylist(playlistId, actions)
    }

    /**
     * Takes entries out of one of the account's playlists. Each pair is the song and its
     * entry id (`setVideoId`): without it the song goes wherever it is, which is what a
     * playlist read without entry ids needs.
     */
    fun removeFromPlaylist(playlistId: String, items: List<Pair<String, String>>): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        if (items.isEmpty()) return false
        val actions = JSONArray(items.map { (videoId, setVideoId) ->
            if (setVideoId.isBlank()) {
                JSONObject()
                    .put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID")
                    .put("removedVideoId", videoId)
            } else {
                JSONObject()
                    .put("action", "ACTION_REMOVE_VIDEO")
                    .put("removedVideoId", videoId)
                    .put("setVideoId", setVideoId)
            }
        })
        return editPlaylist(playlistId, actions)
    }

    /** Renames one of the account's playlists. */
    fun renamePlaylist(playlistId: String, title: String): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        val actions = JSONArray(
            listOf(
                JSONObject()
                    .put("action", "ACTION_SET_PLAYLIST_NAME")
                    .put("playlistName", title.trim().filterNot { it == '<' || it == '>' }),
            ),
        )
        return editPlaylist(playlistId, actions)
    }

    /**
     * Moves the entry [setVideoId] of an account playlist to just before the entry
     * [beforeSetVideoId], or to the end when that is null.
     */
    fun movePlaylistItem(playlistId: String, setVideoId: String, beforeSetVideoId: String?): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        if (setVideoId.isBlank()) return false
        val action = JSONObject()
            .put("action", "ACTION_MOVE_VIDEO_BEFORE")
            .put("setVideoId", setVideoId)
        if (!beforeSetVideoId.isNullOrBlank()) {
            action.put("movedSetVideoIdSuccessor", beforeSetVideoId)
        }
        return editPlaylist(playlistId, JSONArray().put(action))
    }

    /** Deletes one of the account's playlists. This cannot be undone on YouTube either. */
    fun deletePlaylist(playlistId: String): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        val body = JSONObject()
            .put("context", context())
            .put("playlistId", playlistId)
        return runCatching { post("playlist/delete", body).confirmed() }
            .onFailure { Log.d(LIBRARY_TAG, "Deleting playlist failed: ${it.message}") }
            .getOrDefault(false)
    }

    /**
     * The account's playlists that already hold [videoId], by id: what ticks the songs in
     * the "add to playlist" picker. Asked of youtube.com, not of YouTube Music, because
     * Music's own answer lists the playlists without saying which have the song. Empty when
     * there is no session or when YouTube does not say.
     */
    fun playlistsHolding(videoId: String): Set<String> {
        if (session.cookies.isNullOrBlank()) return emptySet()
        val body = JSONObject()
            .put("context", context())
            .put("videoIds", JSONArray(listOf(videoId)))
            .put("excludeWatchLater", true)
        val root = runCatching {
            postOn("https://www.youtube.com/youtubei/v1/playlist/get_add_to_playlist", body)
        }.onFailure { Log.d(LIBRARY_TAG, "Playlists containing $videoId failed: ${it.message}") }
            .getOrNull() ?: return emptySet()
        val out = mutableSetOf<String>()
        collectNodes(root) { node ->
            if (node.optString("containsSelectedVideos") == "ALL") {
                val id = node.optString("playlistId").removePrefix("VL")
                if (id.isNotBlank()) out.add(id)
            }
        }
        return out
    }

    private fun editPlaylist(playlistId: String, actions: JSONArray): Boolean {
        val body = JSONObject()
            .put("context", context())
            .put("playlistId", playlistId)
            .put("actions", actions)
        return runCatching { post("browse/edit_playlist", body).confirmed() }
            .onFailure { Log.d(LIBRARY_TAG, "Editing playlist $playlistId failed: ${it.message}") }
            .getOrDefault(false)
    }

    /** Every playlist option of the picker's answer, wherever it is in the tree. */
    private fun collectNodes(root: JSONObject, visit: (JSONObject) -> Unit) =
        walk(root) { node -> node.optJSONObject("playlistAddToOptionRenderer")?.let(visit) }

    /** Visits every object of an answer, for what YouTube does not keep in a fixed place. */
    private fun walk(node: Any?, visit: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                visit(node)
                node.keys().forEach { key -> walk(node.opt(key), visit) }
            }
            is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), visit)
        }
    }

    /** Song rows of a library answer, first page or continuation, plus the next page token. */
    private fun shelfItems(root: JSONObject): Pair<List<JSONObject>, String?> {
        val items = mutableListOf<JSONObject>()
        var token: String? = null
        // First page: tabs › content › sectionListRenderer, where the songs live in a shelf.
        val sections = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")?.optJSONArray("contents")
        sections?.forEachElement { section ->
            val shelf = section.optJSONObject("musicShelfRenderer") ?: return@forEachElement
            items += shelf.optJSONArray("contents")?.objectList().orEmpty()
            token = continuationToken(shelf) ?: token
        }
        // Later page: appended items, or a continued shelf.
        if (items.isEmpty()) {
            val appended = root.optJSONArray("onResponseReceivedActions")
                ?.optJSONObject(0)
                ?.optJSONObject("appendContinuationItemsAction")
                ?.optJSONArray("continuationItems")
                ?.objectList()
                .orEmpty()
            items += appended
            val contents = root.optJSONObject("continuationContents")
            val shelf = contents?.optJSONObject("musicShelfContinuation")
                ?: contents?.optJSONObject("musicPlaylistShelfContinuation")
            shelf?.let {
                items += it.optJSONArray("contents")?.objectList().orEmpty()
                token = continuationToken(it) ?: token
            }
        }
        return items to (token ?: trailingToken(items))
    }

    /** The grid of saved lists of a library answer plus the token for the page after it. */
    private fun savedGrid(root: JSONObject): Pair<List<Collection>, String?> {
        val collections = mutableListOf<Collection>()
        var token: String? = null
        val sectionList = root.optJSONObject("continuationContents")
            ?.optJSONObject("sectionListContinuation")
            ?.optJSONArray("contents")
        sectionList?.forEachElement { section ->
            val grid = section.optJSONObject("gridRenderer") ?: return@forEachElement
            collections += grid.optJSONArray("items")?.objectList()
                ?.mapNotNull { item -> item.optJSONObject("musicTwoRowItemRenderer")?.let(::twoRowCollection) }
                .orEmpty()
            token = continuationToken(grid) ?: token
        }
        val grid = root.optJSONObject("continuationContents")?.optJSONObject("gridContinuation")
        grid?.let {
            collections += it.optJSONArray("items")?.objectList()
                ?.mapNotNull { item -> item.optJSONObject("musicTwoRowItemRenderer")?.let(::twoRowCollection) }
                .orEmpty()
            token = continuationToken(it) ?: token
        }
        return collections to token
    }

    /** A playlist card of the saved lists grid: same [twoRowCollection] the feed rows use. */
    private fun JSONArray.forEachElement(block: (JSONObject) -> Unit) {
        for (i in 0 until length()) optJSONObject(i)?.let(block)
    }

    private fun JSONArray.objectList(): List<JSONObject> =
        (0 until length()).mapNotNull { optJSONObject(it) }

    private fun continuationToken(shelf: JSONObject): String? =
        shelf.optJSONArray("continuations")?.optJSONObject(0)
            ?.optJSONObject("nextContinuationData")?.optString("continuation")
            ?.takeIf { it.isNotBlank() }
            ?: shelf.optJSONArray("continuations")?.optJSONObject(0)
                ?.optJSONObject("nextRadioContinuationData")?.optString("continuation")
                ?.takeIf { it.isNotBlank() }

    /** The token a trailing "load more" item carries, when the page has no other one. */
    private fun trailingToken(items: List<JSONObject>): String? =
        items.lastOrNull()?.optJSONObject("continuationItemRenderer")
            ?.optJSONObject("continuationEndpoint")
            ?.optJSONObject("continuationCommand")
            ?.optString("token")?.takeIf { it.isNotBlank() }

    // ---- Auth and helpers -----------------------------------------------------------------

    /**
     * The headers that tell YouTube which identity a signed-in call belongs to: the Google
     * login, when more than one is signed in in the browser, and the brand channel, when one
     * is being acted as instead of the account's own channel.
     */
    private fun Request.Builder.identityHeaders(): Request.Builder {
        header("X-Goog-AuthUser", session.authUser.toString())
        session.pageId?.let { header("X-Goog-PageId", it) }
        return this
    }

    private fun authHeader(cookies: String, origin: String): String? {
        val sapisid = cookies.split(";")
            .asSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("__Secure-3PAPISID=") || it.startsWith("SAPISID=") }
            ?.substringAfter('=')
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val timestamp = System.currentTimeMillis() / 1000
        val hash = sha1("$timestamp $sapisid $origin")
        return "SAPISIDHASH ${timestamp}_$hash"
    }

    private fun sha1(value: String): String =
        MessageDigest.getInstance("SHA-1")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private fun JSONObject?.textRuns(): String? {
        if (this == null) return null
        optString("simpleText").takeIf { it.isNotBlank() }?.let { return it }
        val runs = optJSONArray("runs") ?: return null
        val builder = StringBuilder()
        for (i in 0 until runs.length()) {
            builder.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return builder.toString().trim().ifBlank { null }
    }

    /** The first run of a `runs` object: the artist of a radio row, without its album or views. */
    private fun JSONObject.firstRun(): String? =
        optJSONArray("runs")?.optJSONObject(0)?.optString("text")?.takeIf { it.isNotBlank() }

    private fun JSONObject?.bestThumbUrl(): String? {
        if (this == null) return null
        val thumbnails = optJSONArray("thumbnails") ?: return null
        var best: String? = null
        var bestSize = -1
        for (i in 0 until thumbnails.length()) {
            val thumb = thumbnails.optJSONObject(i) ?: continue
            val url = thumb.optString("url")
            val size = maxOf(thumb.optInt("width"), thumb.optInt("height"))
            if (url.isNotBlank() && size >= bestSize) {
                best = url
                bestSize = size
            }
        }
        return getHighResThumbnailUrl(best, 800)
    }

    private fun parseDuration(text: String?): Long {
        if (text.isNullOrBlank()) return 0
        val parts = text.trim().split(':').mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            1 -> parts[0]
            else -> 0
        }
    }

    private companion object {
        // The public InnerTube key YouTube's own web client ships in every request.
        const val INNERTUBE_KEY = "AIzaSyDCU8hByM-4DrUqRUYnGn-3llEO78bcxq8"

        /** The playlist every account keeps its liked songs in. */
        const val LIKED_SONGS = "LM"

        /**
         * The fixed continuation token with which the web opens Library › Playlists, sorted by
         * recent activity. It is the same for every account, so it can be stored here.
         */
        const val SAVED_PLAYLISTS_TOKEN = "4qmFsgIrEhdGRW11c2ljX2xpa2VkX3BsYXlsaXN0cxoQZ2dNR0tnUUlBQkFCb0FZQg%3D%3D"

        const val SAVED_ALBUMS_TOKEN = "4qmFsgIoEhRGRW11c2ljX2xpa2VkX2FsYnVtcxoQZ2dNR0tnUUlBQkFCb0FZQg%3D%3D"

        const val NONCE_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        const val LIBRARY_TAG = "YtmLibrary"

        /**
         * How a radio is asked for: the mix playlist of the song (`RDAMVM<videoId>`), with the
         * tuned-to settings YouTube's own player sends. The params are a fixed, base64-looking
         * string the web client ships; a plain radio works without them too, but this is what
         * returns the familiar "Mezcla relacionada".
         */
        const val RADIO_PARAMS = "wAEB8gECeAE%3D"

        /** A radio with fewer songs than this keeps asking for another page. */
        const val RADIO_MIN = 20
        /** Waits before re-sending a refused (401/403) signed request, one entry per retry. */
        val AUTH_RETRY_DELAYS_MS = longArrayOf(500, 1_500)
        const val CLIENT_VERSION = "1.20250101.00.00"

        /** The web player's own version, kept with the desktop client's: the player is pickier. */
        const val PLAYER_CLIENT_VERSION = "1.20260707.12.00"

        /** The TV player's own version, kept with the desktop client's. */
        const val TV_CLIENT_VERSION = "5.20260707"

        /** The Android app's, the only client that gets the lyrics with their times. */
        const val ANDROID_CLIENT_VERSION = "9.50.51"
        const val TIMED_LYRICS_FIELDS =
            "contents/elementRenderer/newElement/type/componentType/model/timedLyricsModel/" +
                "lyricsData/timedLyricsData(lyricLine,cueRange)"

        /**
         * Audio formats, best first. Premium has 774 (Opus) and 141 (AAC), both about
         * 256 kbps; 251 and 140 are the 128 kbps pair, and 139 the last resort.
         */
        val PLAY_ITAGS = intArrayOf(774, 141, 251, 140, 139)
        val AAC_ITAGS = intArrayOf(141, 140, 139)

        /** The `n` parameter of a stream URL, alone among those whose name ends in one. */
        val THROTTLING = Regex("([?&]n=)([^&]+)")

        /** Past where googlevideo cuts off a stream it does not mean to serve whole. */
        const val CUT_OFF_BYTES = 1_572_864L

        /** About two thousand songs: more than that is not a list anyone scrolls. */
        const val PLAYLIST_PAGES = 20
        const val WEB_AUDIO_TAG = "YtmWebAudio"

        /** The client version youtube.com's own web client declares. */
        const val WEB_CLIENT_VERSION = "2.20251120.01.00"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
