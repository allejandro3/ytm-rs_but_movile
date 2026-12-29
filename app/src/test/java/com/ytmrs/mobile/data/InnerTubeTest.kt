package com.ytmrs.mobile.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerTubeTest {
    private val done = """{"status":"STATUS_SUCCEEDED"}"""

    private fun innerTube(network: FakeNetwork): InnerTube {
        val context = FakeContext()
        return InnerTube(signedInSession(context), VisitorStore(context), FakeDecoder, network.client)
    }

    // ---- Playlists -----------------------------------------------------------------------

    private fun row(id: String, entry: String, extra: String = "") = """
        {"musicResponsiveListItemRenderer":{$extra
          "playlistItemData":{"videoId":"$id","playlistSetVideoId":"$entry"},
          "flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Canción $id"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Coldplay",
              "navigationEndpoint":{"browseEndpoint":{"browseId":"UCcoldplay"}}}]}}}],
          "fixedColumns":[{"musicResponsiveListItemFixedColumnRenderer":{"text":{"runs":[{"text":"4:33"}]}}}]}}"""

    private fun page(own: Boolean, rows: String): String {
        val header = """{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Para correr"}]}}}"""
        val first = if (own) {
            """{"musicEditablePlaylistDetailHeaderRenderer":{"header":$header}}"""
        } else {
            header
        }
        return """{"contents":{"twoColumnBrowseResultsRenderer":{
            "tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[$first]}}}}],
            "secondaryContents":{"sectionListRenderer":{"contents":[
              {"musicPlaylistShelfRenderer":{"contents":[$rows]}}]}}}}}"""
    }

    private val more = """{"continuationItemRenderer":{"continuationEndpoint":
        {"continuationCommand":{"token":"PAGE2"}}}}"""

    @Test
    fun `own playlist is editable and read to the end with its entry ids`() {
        val greyed = "\"musicItemRendererDisplayPolicy\":\"MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT\","
        val network = FakeNetwork { sent ->
            if (sent.body!!.optString("continuation") == "PAGE2") {
                """{"onResponseReceivedActions":[{"appendContinuationItemsAction":
                    {"continuationItems":[${row("c", "E3")}]}}]}"""
            } else {
                page(own = true, rows = "${row("a", "E1")},${row("x", "EX", greyed)},${row("b", "E2")},$more")
            }
        }
        val playlist = innerTube(network).playlistPage("PL1")!!

        assertEquals("VLPL1", network.sent.first().body!!.getString("browseId"))
        assertTrue(playlist.editable)
        assertEquals("Para correr", playlist.title)
        assertEquals(listOf("a" to "E1", "b" to "E2", "c" to "E3"), playlist.tracks.map { it.id to it.setVideoId })
        assertEquals("UCcoldplay", playlist.tracks[0].artistId)
        assertEquals(273L, playlist.tracks[0].durationSeconds)
    }

    @Test
    fun `someone else's playlist is not editable`() {
        val network = FakeNetwork { page(own = false, rows = row("a", "E1")) }
        assertFalse(innerTube(network).playlistPage("PL1")!!.editable)
    }

    @Test
    fun `a move names the entry it goes before, and none for the end`() {
        val network = FakeNetwork { done }
        val api = innerTube(network)

        assertTrue(api.movePlaylistItem("PL1", "E1", "E3"))
        val sent = network.last("browse/edit_playlist").body!!
        assertEquals("PL1", sent.getString("playlistId"))
        val move = sent.getJSONArray("actions").getJSONObject(0)
        assertEquals("ACTION_MOVE_VIDEO_BEFORE", move.getString("action"))
        assertEquals("E1", move.getString("setVideoId"))
        assertEquals("E3", move.getString("movedSetVideoIdSuccessor"))

        assertTrue(api.movePlaylistItem("PL1", "E1", null))
        val toEnd = network.last("browse/edit_playlist").body!!.getJSONArray("actions").getJSONObject(0)
        assertFalse(toEnd.has("movedSetVideoIdSuccessor"))
    }

    @Test
    fun `a mirrored playlist moves by the account's own entries`() {
        val network = FakeNetwork { sent ->
            if (sent.path == "browse") {
                page(own = true, rows = "${row("a", "E1")},${row("b", "E2")},${row("c", "E3")}")
            } else {
                done
            }
        }
        val context = FakeContext()
        val session = signedInSession(context)
        val visitor = VisitorStore(context)
        val repository = MusicRepository(
            NewPipeDownloader(session), session, visitor, FeedCache(context),
            InnerTube(session, visitor, FakeDecoder, network.client),
        )
        // "solo-aqui" is only on the phone: the place is marked by the next one both have.
        val ok = kotlinx.coroutines.runBlocking {
            repository.moveInMirroredPlaylist("PL1", "a", listOf("solo-aqui", "c"))
        }
        assertTrue(ok)
        val move = network.last("browse/edit_playlist").body!!.getJSONArray("actions").getJSONObject(0)
        assertEquals("E1", move.getString("setVideoId"))
        assertEquals("E3", move.getString("movedSetVideoIdSuccessor"))
    }

    @Test
    fun `a dislike goes to its own endpoint, and a rejected one is not taken as done`() {
        var answer = done
        val network = FakeNetwork { answer }
        val api = innerTube(network)
        assertTrue(api.setTrackDisliked("vid"))
        assertEquals("vid", network.last("like/dislike").body!!.getJSONObject("target").getString("videoId"))
        answer = """{"status":"STATUS_FAILED"}"""
        assertFalse(api.setTrackDisliked("vid"))
    }

    // ---- Account audio -------------------------------------------------------------------

    private fun format(itag: Int, source: String) =
        """{"itag":$itag,"bitrate":$itag,"mimeType":"audio/x","contentLength":"9000000",$source}"""

    private val plain = "\"url\":\"https://r1.googlevideo.com/p?mn=x&n=abc\""
    private val ciphered = "\"signatureCipher\":" +
        "\"s=%3D321&sp=sig&url=https%3A%2F%2Fr1.googlevideo.com%2Fp%3Fmn%3Dx%26n%3Dabc\""

    private fun player(vararg formats: String) =
        """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[${formats.joinToString()}]}}"""

    @Test
    fun `the best format is taken and its challenges solved`() {
        val network = FakeNetwork { sent ->
            if (sent.path == "player") {
                player(format(140, plain), format(251, plain), format(141, plain), format(774, ciphered))
            } else {
                "ok"
            }
        }
        val api = innerTube(network)
        val stream = api.audioStream("vid")!!
        assertEquals(774, stream.itag)
        assertEquals("https://r1.googlevideo.com/p?mn=x&n=cba&sig=123%3D", stream.url)

        val asked = network.last("player").body!!
        assertEquals(
            20_500,
            asked.getJSONObject("playbackContext").getJSONObject("contentPlaybackContext")
                .getInt("signatureTimestamp"),
        )
        // The check reaches past the first megabyte, where a refused stream is cut off, and
        // the account's cookies do not go to it.
        val check = network.sent.last().request
        assertEquals("bytes=1572864-1572865", check.header("Range"))
        assertNull(check.header("Cookie"))

        assertEquals("a download is AAC", 141, api.audioStream("vid", aacOnly = true)!!.itag)
    }

    @Test
    fun `a stream that is refused or cut off is not offered`() {
        val refused = FakeNetwork { """{"playabilityStatus":{"status":"UNPLAYABLE"}}""" }
        assertNull(innerTube(refused).audioStream("vid"))
        val cut = FakeNetwork { sent -> if (sent.path == "player") player(format(251, plain)) else null }
        assertNull(innerTube(cut).audioStream("vid"))
    }

    private fun menu(vararg icons: String) = """{"actions":[{"openPopupAction":{"popup":
        {"multiPageMenuRenderer":{"header":{"activeAccountHeaderRenderer":{"accountName":{"runs":[{"text":"Yo"}]}}},
        "items":[${icons.joinToString { """{"compactLinkRenderer":{"icon":{"iconType":"$it"}}}""" }}]}}}}]}"""

    private fun logo(icon: String) =
        """{"topbar":{"desktopTopbarRenderer":{"logo":{"topbarLogoRenderer":{"iconImage":{"iconType":"$icon"}}}}}}"""

    private fun premium(menu: String?, logo: String?) = innerTube(
        FakeNetwork { if (it.host == "music.youtube.com") menu else logo },
    ).hasPremium()

    @Test
    fun `Premium is read from the account menu or from YouTube's logo`() {
        val free = menu("UNLIMITED", "MONETIZATION_ON")
        assertEquals(true, premium(menu("MONETIZATION_ON"), null))
        assertEquals(false, premium(free, logo("YOUTUBE_LOGO")))
        assertEquals(true, premium(free, logo("YOUTUBE_PREMIUM_LOGO")))
        assertEquals("a country without Premium offers no upgrade", false, premium(menu(), logo("YOUTUBE_LOGO")))
        assertNull(premium("{}", "{}"))
    }

    @Test
    fun `an artist's page gives songs, albums and playlists, and no other artists`() {
        fun card(title: String, id: String, type: String, overlay: String = "") =
            """{"musicTwoRowItemRenderer":{"title":{"runs":[{"text":"$title"}]},$overlay
               "navigationEndpoint":{"browseEndpoint":{"browseId":"$id","browseEndpointContextSupportedConfigs":
               {"browseEndpointContextMusicConfig":{"pageType":"$type"}}}}}}"""
        val play = """"thumbnailOverlay":{"musicItemThumbnailOverlayRenderer":{"content":{"musicPlayButtonRenderer":
            {"playNavigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"OLAK5uy_1"}}}}}},"""
        fun carousel(cards: String) = """{"musicCarouselShelfRenderer":{"contents":[$cards]}}"""
        val network = FakeNetwork {
            """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":
              {"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[${row("a", "")}]}},
              ${carousel(card("Parachutes", "MPREb_1", "MUSIC_PAGE_TYPE_ALBUM", play))},
              ${carousel(card("Esencial", "VLRDCLAK1", "MUSIC_PAGE_TYPE_PLAYLIST"))},
              ${carousel(card("Keane", "UCkeane", "MUSIC_PAGE_TYPE_ARTIST"))}]}}}}]}}}"""
        }
        val lists = innerTube(network).artistLists("UCcoldplay")
        assertEquals(listOf("a"), lists.tracks.map { it.id })
        assertEquals(listOf("https://music.youtube.com/playlist?list=OLAK5uy_1"), lists.albums.map { it.url })
        assertEquals(listOf("Esencial"), lists.playlists.map { it.title })
    }

    // ---- Explore, artists and history ----------------------------------------------------

    private fun column(sections: String) = """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[
        {"tabRenderer":{"content":{"sectionListRenderer":{"contents":[$sections]}}}}]}}}"""

    @Test
    fun `moods come in their groups, and one opens by its params`() {
        val network = FakeNetwork { sent ->
            if (sent.body!!.getString("browseId") == "FEmusic_moods_and_genres") {
                column(
                    """{"gridRenderer":{"header":{"gridHeaderRenderer":{"title":{"runs":[{"text":"Géneros"}]}}},"items":[
                       {"musicNavigationButtonRenderer":{"buttonText":{"runs":[{"text":"Bachata"}]},
                        "solid":{"leftStripeColor":4278232339},"clickCommand":{"browseEndpoint":{"params":"P1"}}}}]}}""",
                )
            } else {
                column("")
            }
        }
        val api = innerTube(network)
        val group = api.moods().single()
        assertEquals("Géneros", group.title)
        assertEquals(Mood("Bachata", "P1", 4278232339L.toInt()), group.moods.single())
        assertTrue(api.mood("P1").isEmpty())
        assertEquals("P1", network.sent.last().body!!.getString("params"))
    }

    @Test
    fun `the account's artists open by their channel, whatever the library calls it`() {
        val network = FakeNetwork {
            column(
                """{"musicShelfRenderer":{"contents":[
                   {"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":
                     {"text":{"runs":[{"text":"Coldplay"}]}}}],
                    "navigationEndpoint":{"browseEndpoint":{"browseId":"MPLAUCcoldplay"}}}},
                   {"musicResponsiveListItemRenderer":{"flexColumns":[],"navigationEndpoint":{"browseEndpoint":{"browseId":"FE"}}}}]}}""",
            )
        }
        val artist = innerTube(network).subscribedArtists().single()
        assertEquals("Coldplay", artist.name)
        assertEquals("https://www.youtube.com/channel/UCcoldplay", artist.url)
    }

    private fun tracking(url: String) =
        """{"playabilityStatus":{"status":"OK"},"playbackTracking":{"videostatsPlaybackUrl":{"baseUrl":"$url"}},
            "playerConfig":{"audioConfig":{"perceptualLoudnessDb":-10.5,"loudnessTargetLkfs":-14}}}"""

    @Test
    fun `a play is reported signed, and only to YouTube`() {
        val network = FakeNetwork { if (it.path == "player") tracking("https://s.youtube.com/api/stats/playback?docid=vid") else "" }
        val heard = mutableListOf<Pair<String, Float>>()
        val api = innerTube(network).apply { onLoudness = { id, db -> heard += id to db } }
        assertTrue(api.reportPlay("vid"))
        val ping = network.sent.last().request
        assertEquals("s.youtube.com", ping.url.host)
        assertEquals("vid", ping.url.queryParameter("docid"))
        assertEquals(16, ping.url.queryParameter("cpn")!!.length)
        assertTrue(ping.header("Cookie") != null)
        assertEquals("the same answer says how loud it is", listOf("vid" to 3.5f), heard)

        val elsewhere = FakeNetwork { tracking("https://s.youtube.com.evil.example/x") }
        assertFalse(innerTube(elsewhere).reportPlay("vid"))
        assertTrue(elsewhere.sent.none { "evil" in it.host })
    }

    // ---- Radio and lyrics ----------------------------------------------------------------

    @Test
    fun `a radio song has its length, cover and artist`() {
        val network = FakeNetwork {
            """{"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":
              {"watchNextTabbedResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"musicQueueRenderer":{"content":
              {"playlistPanelRenderer":{"contents":[{"playlistPanelVideoRenderer":{"videoId":"b",
                "title":{"runs":[{"text":"Yellow"}]},"lengthText":{"runs":[{"text":"4:33"}]},
                "thumbnail":{"thumbnails":[{"url":"https://x/y.jpg","width":400,"height":400}]},
                "longBylineText":{"runs":[{"text":"Coldplay","navigationEndpoint":{"browseEndpoint":{"browseId":"UCc"}}}]}
              }}]}}}}}}]}}}}}"""
        }
        val song = innerTube(network).radio("a", pages = 1).single()
        assertEquals(273L, song.durationSeconds)
        assertEquals("https://x/y.jpg", song.thumbnail)
        assertEquals("UCc", song.artistId)
    }

    private fun lyricsNetwork(lines: String) = FakeNetwork { sent ->
        when {
            sent.path == "next" -> """{"tabs":[{"browseEndpoint":{"browseId":"MPLYt_1"}}]}"""
            sent.request.header("X-YouTube-Client-Name") == "21" -> """{"contents":{"timedLyricsData":[$lines]}}"""
            else -> """{"contents":{"sectionListRenderer":{"contents":[
                {"musicDescriptionShelfRenderer":{"description":{"runs":[{"text":"uno\ndos"}]}}}]}}}"""
        }
    }

    private fun line(text: String, start: Int) =
        """{"lyricLine":"$text","cueRange":{"startTimeMilliseconds":"$start","endTimeMilliseconds":"9"}}"""

    @Test
    fun `YouTube Music's lyrics are timed only when every line is, and never signed`() {
        val network = lyricsNetwork("${line("uno", 1000)},${line("♪", 1500)},${line("dos", 2000)}")
        val timed = innerTube(network).lyrics("vid", 200)!!
        assertEquals(listOf(LyricLine(1000, "uno"), LyricLine(2000, "dos")), timed.lines)
        assertTrue(network.sent.all { it.request.header("Cookie") == null && it.request.header("Authorization") == null })

        val untimed = innerTube(lyricsNetwork("${line("uno", 1000)},{\"lyricLine\":\"dos\"}")).lyrics("vid", 200)!!
        assertFalse(untimed.isSynced)
        assertEquals("uno\ndos", untimed.plain)

        val otherVersion = innerTube(lyricsNetwork(line("uno", 900_000))).lyrics("vid", 200)!!
        assertFalse(otherVersion.isSynced)
    }

    @Test
    fun `a song without a lyrics tab has none`() {
        assertNull(innerTube(FakeNetwork { JSONObject().toString() }).lyrics("vid", 200))
    }
}
