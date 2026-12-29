package com.ytmrs.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PlaybackDataTest {
    // ---- Links ---------------------------------------------------------------------------

    @Test
    fun `YouTube Music's links open what they name`() {
        val song = MusicLink.Song("yKNxeF4KMsY", null)
        assertEquals(song, parseMusicLink("https://music.youtube.com/watch?v=yKNxeF4KMsY&si=abc"))
        assertEquals(song, parseMusicLink("Mira esto: https://youtu.be/yKNxeF4KMsY?si=x."))
        assertEquals(song, parseMusicLink("https://m.youtube.com/shorts/yKNxeF4KMsY"))
        assertEquals(
            MusicLink.Song("yKNxeF4KMsY", "PL123"),
            parseMusicLink("https://music.youtube.com/watch?v=yKNxeF4KMsY&list=PL123"),
        )
        assertEquals(MusicLink.Playlist("PL123"), parseMusicLink("https://music.youtube.com/playlist?list=PL123"))
        assertEquals(MusicLink.Playlist("PL123"), parseMusicLink("https://music.youtube.com/browse/VLPL123"))
        assertEquals(MusicLink.Album("MPREb_abc"), parseMusicLink("https://music.youtube.com/browse/MPREb_abc"))
        assertEquals(MusicLink.Artist("UCabc"), parseMusicLink("https://music.youtube.com/channel/UCabc"))
    }

    @Test
    fun `other links, and pasted cookies, are not taken for one`() {
        assertNull(parseMusicLink("https://youtube.com.evil.example/watch?v=yKNxeF4KMsY"))
        assertNull(parseMusicLink("https://example.com/?u=youtube.com/watch"))
        assertNull(parseMusicLink("javascript://music.youtube.com/watch?v=yKNxeF4KMsY"))
        assertNull(parseMusicLink("https://music.youtube.com/watch?v=../../x"))
        assertNull(parseMusicLink("SID=a; SAPISID=b; __Secure-3PSID=youtube"))
        assertNull(parseMusicLink("""[{"domain":".youtube.com","name":"SID","value":"x"}]"""))
    }

    // ---- Queue ---------------------------------------------------------------------------

    private val file = File(Files.createTempDirectory("cola").toFile(), "queue.json")

    @Test
    fun `the queue comes back as it was left`() {
        val queue = SavedQueue(listOf(track("a"), track("b").copy(isExplicit = true, artistId = "UC1")), 1, 42_000)
        QueueStore(file).save(queue)
        assertEquals(queue, QueueStore(file).load())
        QueueStore(file).save(SavedQueue(emptyList(), 0, 0))
        assertNull(QueueStore(file).load())
        assertFalse(file.exists())
    }

    @Test
    fun `an endless queue keeps the songs around the one playing`() {
        val songs = (0 until 1_000).map { track("s$it") }
        for (index in listOf(0, 500, 999)) {
            QueueStore(file).save(SavedQueue(songs, index, 0))
            val kept = QueueStore(file).load()!!
            assertEquals(400, kept.tracks.size)
            assertEquals("s$index", kept.tracks[kept.index].id)
        }
    }

    @Test
    fun `a broken file is no queue`() {
        file.writeText("{\"tracks\":[{\"id\":")
        assertNull(QueueStore(file).load())
    }

    // ---- Volume --------------------------------------------------------------------------

    @Test
    fun `loud songs go down and quiet ones up only a little`() {
        assertEquals(-5f, LoudnessStore.correctionDb(5f), 0f)
        assertEquals(3f, LoudnessStore.correctionDb(-3f), 0f)
        assertEquals(6f, LoudnessStore.correctionDb(-20f), 0f)
        val store = LoudnessStore(FakeContext())
        assertNull(store.get("a"))
        store.put("a", 0f)
        assertEquals(0f, store.get("a"))
    }

    // ---- SponsorBlock --------------------------------------------------------------------

    @Test
    fun `segments are this video's own, and the server is not told which it is`() = runBlocking {
        val network = FakeNetwork {
            """[{"videoID":"otro","segments":[{"actionType":"skip","segment":[0,99],"videoDuration":0}]},
                {"videoID":"yKNxeF4KMsY","segments":[
                  {"actionType":"skip","segment":[200,210.5],"videoDuration":270},
                  {"actionType":"mute","segment":[50,60],"videoDuration":0},
                  {"actionType":"skip","segment":[0,2],"videoDuration":0},
                  {"actionType":"skip","segment":[10,10.2],"videoDuration":0}]}]"""
        }
        val blocks = SponsorBlock(network.client)
        val found = blocks.segments("yKNxeF4KMsY")
        assertEquals(listOf(0L to 2_000L, 200_000L to 210_500L), found.map { it.startMs to it.endMs })
        assertTrue(found[1].fits(271_000))
        assertFalse("marked on another cut", found[1].fits(300_000))

        val asked = network.sent.single().request.url
        assertEquals(4, asked.pathSegments.last().length)
        assertFalse(asked.toString().contains("yKNxeF4KMsY"))
        // Remembered: the same song again asks nothing.
        blocks.segments("yKNxeF4KMsY")
        assertEquals(1, network.sent.size)
        assertTrue(SponsorBlock(FakeNetwork { offline() }.client).segments("x").isEmpty())
    }
}
