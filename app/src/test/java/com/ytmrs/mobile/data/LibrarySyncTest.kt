package com.ytmrs.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySyncTest {
    private val song = track("song")
    private var online = true
    private var accountLikes = ""

    private val network = FakeNetwork { sent ->
        when {
            !online -> offline()
            sent.body?.optString("browseId") == "VLLM" && accountLikes != "ERROR" ->
                """{"contents":{"twoColumnBrowseResultsRenderer":{
                   "tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                     {"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Liked Music"}]}}}]}}}}],
                   "secondaryContents":{"sectionListRenderer":{"contents":[
                     {"musicPlaylistShelfRenderer":{"contents":[$accountLikes]}}]}}}}}"""
            sent.path.startsWith("like/") -> """{"status":"STATUS_SUCCEEDED"}"""
            else -> "{}"
        }
    }
    private val context = FakeContext()
    private val library = LibraryStore(context)
    private val sync = signedInSession(context).let { session ->
        val visitor = VisitorStore(context)
        val api = InnerTube(session, visitor, FakeDecoder, network.client)
        LibrarySync(
            MusicRepository(NewPipeDownloader(session), session, visitor, FeedCache(context), api),
            session,
            library,
        )
    }

    private fun liked(id: String) = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},
        "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$id"}]}}}]}}"""

    @Test
    fun `a song is liked or disliked, never both`() = runBlocking {
        sync.toggleLike(song)
        sync.toggleDislike(song)
        assertFalse(library.isLiked("song"))
        assertTrue(library.isDisliked("song"))
        assertEquals("like/dislike", network.sent.last().path)

        sync.toggleLike(song)
        assertTrue(library.isLiked("song"))
        assertFalse(library.isDisliked("song"))

        sync.toggleDislike(song)
        sync.toggleDislike(song)
        assertFalse(library.isDisliked("song"))
        assertEquals("like/removelike", network.sent.last().path)
    }

    @Test
    fun `an offline dislike waits, and replaces the like that was waiting`() = runBlocking {
        online = false
        sync.toggleLike(song)
        sync.toggleDislike(song)
        assertEquals(listOf(PendingLibraryOp("song", LibraryOp.DISLIKE_SONG)), library.pending.value)
        // It survives a restart.
        assertEquals(library.pending.value, LibraryStore(context).pending.value)
        assertTrue(LibraryStore(context).isDisliked("song"))

        // The account still lists it as liked, but the change is sent first.
        online = true
        sync.sync()
        assertTrue(library.pending.value.isEmpty())
        assertTrue(network.sent.any { it.path == "like/dislike" })
        assertTrue(library.isDisliked("song"))
    }

    @Test
    fun `an old like that was waiting does not undo a dislike the account took`() = runBlocking {
        online = false
        sync.toggleLike(song)
        online = true
        sync.toggleDislike(song)
        assertTrue(library.pending.value.isEmpty())
    }

    @Test
    fun `a song liked elsewhere since stops being disliked here`() = runBlocking {
        sync.toggleDislike(song)
        accountLikes = liked("song")
        sync.sync()
        assertTrue(library.isLiked("song"))
        assertFalse(library.isDisliked("song"))
    }

    @Test
    fun `a song un-liked elsewhere goes, and syncing never likes anything by itself`() = runBlocking {
        library.replaceLiked(listOf(track("quitada"), track("sigue")))
        accountLikes = liked("sigue")
        sync.sync()
        assertEquals(listOf("sigue"), library.liked.value.map { it.id })
        assertTrue(network.sent.none { it.path.startsWith("like/") })
    }

    @Test
    fun `an unread list erases nothing, and a like the account has not taken stays`() = runBlocking {
        library.replaceLiked(listOf(track("a")))
        accountLikes = "ERROR"
        sync.sync()
        assertEquals(listOf("a"), library.liked.value.map { it.id })

        online = false
        sync.toggleLike(song)
        sync.sync()
        assertEquals(listOf("song", "a"), library.liked.value.map { it.id })
    }

    @Test
    fun `only the phone's own playlists have a local id`() {
        assertNull(localPlaylistIdOf("https://music.youtube.com/playlist?list=PL1"))
        assertEquals("pl-1", localPlaylistIdOf("myplaylist://pl-1"))
    }

    @Test
    fun `an exported file name holds no folders`() {
        assertEquals("AC_DC - T.N.T_.m4a", exportFileName("AC/DC", "T.N.T?"))
        assertNotEquals("", exportFileName("", ""))
    }
}
