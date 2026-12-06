package com.ytmrs.mobile.data

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import java.util.concurrent.TimeUnit

/**
 * NewPipeExtractor talks to the network through this class. OkHttp does the HTTP work and
 * follows YouTube's redirects; gzip is handled by OkHttp, so the header is dropped here.
 *
 * When the user has signed in, their cookies are attached to YouTube requests: that is what
 * lets age-restricted videos resolve and makes YouTube return the account's own data.
 */
class NewPipeDownloader(private val session: SessionStore) : Downloader() {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    override fun execute(request: Request): Response {
        val builder = okhttp3.Request.Builder().url(request.url())
        val headers = request.headers()
        headers.forEach { (name, values) ->
            if (name.equals("Accept-Encoding", ignoreCase = true) ||
                name.equals("Content-Length", ignoreCase = true) ||
                name.equals("Host", ignoreCase = true)
            ) {
                return@forEach
            }
            values.forEach { value -> builder.addHeader(name, value) }
        }

        val cookies = session.cookies
        val host = runCatching { java.net.URI(request.url()).host.orEmpty() }.getOrDefault("")
        if (!cookies.isNullOrBlank() && isYouTubeHost(host)) {
            builder.header("Cookie", cookies)
            // The same identity the InnerTube calls use, so playback and stats also belong to
            // the chosen Google login / brand channel instead of the first one.
            builder.header("X-Goog-AuthUser", session.authUser.toString())
            session.pageId?.let { builder.header("X-Goog-PageId", it) }
        }

        val data = request.dataToSend()
        val method = request.httpMethod()
        if (data != null) {
            val contentType = headers.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value?.firstOrNull()
                ?.toMediaTypeOrNull()
            builder.method(method, data.toRequestBody(contentType))
        } else {
            builder.method(method, null)
        }

        client.newCall(builder.build()).execute().use { response ->
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                response.body?.string().orEmpty(),
                response.request.url.toString(),
            )
        }
    }

    private fun isYouTubeHost(host: String): Boolean =
        host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtu.be" ||
            host.endsWith(".youtu.be")
}
