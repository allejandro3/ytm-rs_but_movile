package com.ytmrs.mobile.data

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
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
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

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
            Account("Cuenta de Google", null)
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
        return Account(name ?: "Cuenta de Google", avatar)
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
                .put("hl", "es")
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

    private fun countryCode(): String =
        Locale.getDefault().country.takeIf { it.length == 2 }?.uppercase(Locale.ROOT) ?: "US"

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
                .put("hl", "es")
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
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .post(body.toString().toRequestBody(JSON))
            .header("Content-Type", "application/json")
            .header("User-Agent", USER_AGENT)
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
     * The audio streams YouTube's own web player offers for [videoId], best quality first.
     * Empty when there is no session or when the player refuses (no stream to hand over): the
     * caller then falls back to the extractor, which knows how to decipher a ciphered URL and
     * covers the anonymous case.
     */
    fun audiostreams(videoId: String): List<WebAudioStream> {
        if (session.cookies.isNullOrBlank()) return emptyList()
        return parseAudioStreams(player(videoId))
    }

    /**
     * The signed `player` call, the same one YouTube Music's web player makes. Without
     * `contentCheckOk`/`racyCheckOk` an age-restricted track answers with a wall instead of
     * its stream even for an adult account.
     */
    private fun player(videoId: String): JSONObject {
        val body = JSONObject()
            .put("context", context())
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
        val request = signedRequest(
            url = "https://music.youtube.com/youtubei/v1/player?key=$INNERTUBE_KEY&prettyPrint=false",
            body = body,
            // The client identity the web player itself declares.
            extraHeaders = mapOf(
                "X-YouTube-Client-Name" to "67",
                "X-YouTube-Client-Version" to CLIENT_VERSION,
            ),
        )
        // The player refusing (no session, poToken, bot wall) is a normal outcome, not a
        // failure: the caller falls back to the extractor.
        return runCatching { exec(request, "player") }.getOrNull() ?: JSONObject()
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
                    throw IOException("YouTube rechazó la petición (HTTP ${response.code}).")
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
            .header("Accept-Language", "es")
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

    /** Best-first audio streams out of a `player` answer. */
    private fun parseAudioStreams(root: JSONObject): List<WebAudioStream> {
        // Only "OK" is a song to hand over. A live stream answers LIVE_STREAM and goes to the
        // player as an HLS manifest, not as a file URL, so it must stay on the extractor's
        // path; everything else (age wall, geo block, login required) is not playable either.
        val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
        if (status.isNotBlank() && status != "OK") return emptyList()
        val streams = mutableListOf<WebAudioStream>()
        val streamingData = root.optJSONObject("streamingData")
        // WEB_REMIX keeps the high-quality audio-only URL apart from the DASH formats; it has
        // no bitrate of its own, so it is treated as the best one there is.
        streamingData?.optJSONObject("audioOnlyPlaybackAudioUrlRenderer")
            ?.optString("url")
            ?.takeIf { it.isNotBlank() }
            ?.let { url -> streams.add(WebAudioStream(url, 0, Int.MAX_VALUE, "audio/webm")) }
        streamingData?.optJSONArray("adaptiveFormats")?.let { formats ->
            for (i in 0 until formats.length()) {
                val format = formats.optJSONObject(i) ?: continue
                val mimeType = format.optString("mimeType")
                if (!mimeType.startsWith("audio/")) continue
                // A ciphered URL needs the player JavaScript to be decoded; that is the
                // extractor's job, so only plain URLs are offered here.
                val url = format.optString("url").takeIf { it.isNotBlank() } ?: continue
                streams.add(
                    WebAudioStream(
                        url = url,
                        itag = format.optInt("itag"),
                        bitrate = format.optInt("bitrate"),
                        mimeType = mimeType,
                    ),
                )
            }
        }
        return streams.sortedByDescending { it.bitrate }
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
        )
    }

    private fun twoRowCollection(renderer: JSONObject): Collection? {
        val title = renderer.optJSONObject("title").textRuns() ?: return null
        val endpoint = renderer.optJSONObject("navigationEndpoint")
        val browse = endpoint?.optJSONObject("browseEndpoint")
        val pageType = browse?.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")
            ?.optString("pageType").orEmpty()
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
        )
    }

    private fun flexText(renderer: JSONObject, index: Int): String? =
        renderer.optJSONArray("flexColumns")
            ?.optJSONObject(index)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text").textRuns()

    private fun collectionArtist(subtitle: String): String {
        var value = subtitle.trim()
        for (prefix in listOf("Álbum", "Single", "Sencillo", "EP", "Playlist")) {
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
        }.onFailure { Log.d(LIBRARY_TAG, "Radio de $videoId falló: ${it.message}") }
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
            }.onFailure { Log.d(LIBRARY_TAG, "Radio de $videoId (página $page) falló: ${it.message}") }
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
        val duration = parseDuration(
            renderer.optJSONArray("lengthText")?.optJSONObject(0)?.textRuns(),
        )
        return Track(
            id = videoId,
            title = title,
            artist = artist.orEmpty().ifBlank { "YouTube Music" },
            thumbnail = renderer.optJSONObject("thumbnail")
                ?.optJSONObject("thumbnails")?.bestThumbUrl(),
            durationSeconds = duration,
            url = "https://music.youtube.com/watch?v=$videoId",
            isExplicit = renderer.isExplicitItem(),
        )
    }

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
     * The account's "Me gusta" list — the same list the web shows as Library › Songs. Each song
     * comes with the entry id YouTube gave it in that list, which is what removing it takes.
     * Pages hold about fifty songs, so [pages] pages are read; a later page failing keeps the
     * ones already loaded. Without a session there is nothing to ask.
     */
    fun likedVideos(pages: Int = 2): List<Pair<Track, String>> {
        if (session.cookies.isNullOrBlank()) return emptyList()
        val out = mutableListOf<Pair<Track, String>>()
        var body = JSONObject()
            .put("context", context())
            .put("browseId", LIBRARY_SONGS)
        var left = pages.coerceAtLeast(1)
        while (left-- > 0) {
            val root = runCatching { post("browse", body) }.getOrNull() ?: break
            val (items, next) = shelfItems(root)
            items.forEach { item ->
                val renderer = item.optJSONObject("musicResponsiveListItemRenderer") ?: return@forEach
                val track = responsiveTrack(renderer) ?: return@forEach
                val setVideoId = renderer.optJSONObject("playlistItemData")
                    ?.optString("playlistSetVideoId").orEmpty()
                out.add(track to setVideoId)
            }
            if (next.isNullOrBlank()) break
            body = JSONObject().put("context", context()).put("continuation", next)
        }
        return out.distinctBy { it.first.id }
    }

    /**
     * The playlists saved to the account, in the same order Library › Playlists shows them.
     * Only lists: the albums of the account are not playlists and the app has no album page,
     * so their cards are skipped here. Needs a session.
     */
    fun savedPlaylists(pages: Int = 2): List<Collection> {
        if (session.cookies.isNullOrBlank()) return emptyList()
        val out = mutableListOf<Collection>()
        // The fixed token the web uses to open that library page sorted by recent activity.
        var body = JSONObject()
            .put("context", context())
            .put("continuation", SAVED_PLAYLISTS_TOKEN)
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
        }.onFailure { android.util.Log.d(LIBRARY_TAG, "Me gusta falló: ${it.message}") }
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
        }.onFailure { android.util.Log.d(LIBRARY_TAG, "Guardar playlist falló: ${it.message}") }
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
        }.onFailure { Log.d(LIBRARY_TAG, "Crear playlist falló: ${it.message}") }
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
     * Moves a song inside an account playlist using its [setVideoId].
     * [successorSetVideoId] is the entry id after which to place it (null/blank to move to top).
     */
    fun reorderPlaylistItem(playlistId: String, setVideoId: String, successorSetVideoId: String? = null): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        if (setVideoId.isBlank()) return false
        val action = JSONObject()
            .put("action", "ACTION_MOVE_VIDEO")
            .put("setVideoId", setVideoId)
        if (!successorSetVideoId.isNullOrBlank()) {
            action.put("movedSetVideoIdSuccessor", successorSetVideoId)
        }
        val actions = JSONArray().put(action)
        return editPlaylist(playlistId, actions)
    }

    /** Deletes one of the account's playlists. This cannot be undone on YouTube either. */
    fun deletePlaylist(playlistId: String): Boolean {
        if (session.cookies.isNullOrBlank()) return false
        val body = JSONObject()
            .put("context", context())
            .put("playlistId", playlistId)
        return runCatching { post("playlist/delete", body).confirmed() }
            .onFailure { Log.d(LIBRARY_TAG, "Borrar playlist falló: ${it.message}") }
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
        }.onFailure { Log.d(LIBRARY_TAG, "Playlists con $videoId fallaron: ${it.message}") }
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
            .onFailure { Log.d(LIBRARY_TAG, "Editar playlist $playlistId falló: ${it.message}") }
            .getOrDefault(false)
    }

    /** Every object stored under [key], wherever it is in the tree. */
    private fun collectNodes(node: Any?, visit: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("playlistAddToOptionRenderer")?.let(visit)
                node.keys().forEach { key -> collectNodes(node.opt(key), visit) }
            }
            is JSONArray -> for (i in 0 until node.length()) collectNodes(node.opt(i), visit)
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

        /**
         * The account's library songs list, the one the web opens as Library › Songs. It is
         * browsed like a playlist, page by page.
         */
        const val LIBRARY_SONGS = "FEmusic_liked_videos"

        /**
         * The fixed continuation token with which the web opens Library › Playlists, sorted by
         * recent activity. It is the same for every account, so it can be stored here.
         */
        const val SAVED_PLAYLISTS_TOKEN = "4qmFsgIrEhdGRW11c2ljX2xpa2VkX3BsYXlsaXN0cxoQZ2dNR0tnUUlBQkFCb0FZQg%3D%3D"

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

        /** The client version youtube.com's own web client declares. */
        const val WEB_CLIENT_VERSION = "2.20251120.01.00"
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
