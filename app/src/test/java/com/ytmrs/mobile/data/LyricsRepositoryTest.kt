package com.ytmrs.mobile.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LyricsRepositoryTest {
    private val folder: File = Files.createTempDirectory("letras").toFile()
    private val synced = """{"syncedLyrics":"[00:01.00]uno\n[00:02.50]dos","plainLyrics":"uno\ndos"}"""
    private val timedByYouTube = Lyrics(listOf(LyricLine(5, "yt")), null, false, "YouTube Music")

    private fun repository(network: FakeNetwork, youtube: () -> Lyrics? = { null }) =
        LyricsRepository(folder, { _, _ -> youtube() }, client = network.client)

    private fun ask(repository: LyricsRepository, id: String = "abc") =
        runBlocking { repository.lyricsFor(track(id)) }

    @Test
    fun `lyrics found once are there without a connection`() {
        val first = ask(repository(FakeNetwork { synced }))
        val later = ask(repository(FakeNetwork { offline() }, { offline() }))
        assertEquals(first, later)
        assertEquals(LyricLine(2500, "dos"), (later as LyricsResult.Found).lyrics.lines[1])
    }

    @Test
    fun `a failure is not remembered as a song without lyrics`() {
        var online = false
        val repository = repository(FakeNetwork { if (online) synced else offline() }, { null })
        assertEquals(LyricsResult.Failed, ask(repository))
        online = true
        assertTrue(ask(repository) is LyricsResult.Found)
    }

    @Test
    fun `timed lyrics go before plain ones, whatever the source`() {
        val network = FakeNetwork { sent ->
            if (sent.request.url.encodedPath == "/api/get") """{"plainLyrics":"uno"}""" else "[]"
        }
        assertEquals(timedByYouTube, (ask(repository(network) { timedByYouTube }) as LyricsResult.Found).lyrics)
        assertEquals("LRCLIB", (ask(repository(network), "otra") as LyricsResult.Found).lyrics.source)
    }

    @Test
    fun `YouTube Music answers when LRCLIB is down`() {
        val result = ask(repository(FakeNetwork { offline() }) { timedByYouTube })
        assertEquals(LyricsResult.Found(timedByYouTube), result)
    }

    @Test
    fun `an id that is not a video id never becomes a path`() {
        ask(repository(FakeNetwork { synced }), "../fuera")
        assertTrue(folder.walk().none { it.isFile })
    }
}
