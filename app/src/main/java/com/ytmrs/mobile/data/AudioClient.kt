package com.ytmrs.mobile.data

/**
 * A stream ready to be played or downloaded: where it is and which client asked YouTube for
 * it. googlevideo ties many URLs to the client that requested them (its User-Agent, mostly),
 * and refuses them with 403 when another one opens them.
 */
data class ResolvedAudio(
    val url: String,
    val userAgent: String,
    val mimeType: String? = null,
    val source: String = "",
) {
    fun headers(): Map<String, String> = mapOf("User-Agent" to userAgent)
}

/** The User-Agents the desktop client uses for each player, kept in one place. */
object AudioClient {
    /** visionOS player. Also a current Safari-like UA, which YouTube accepts for its web player. */
    const val SAFARI =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 " +
            "(KHTML, like Gecko) Version/26.0 Safari/605.1.15"

    /** The anonymous visionOS player. */
    const val VISION_OS = SAFARI

    /** The iOS Producer player, for Made for Kids songs visionOS refuses. */
    const val IOS_PRODUCER =
        "com.google.ios.youtubeproducer/0.147.945 " +
            "(iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    /** The signed-in web player, at the quality it gives Premium accounts. */
    const val WEB =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36"

    /** The TV player's two profiles, in the order they are asked. */
    const val TV_COBALT = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
    const val TV_SAMSUNG =
        "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 " +
            "(KHTML, like Gecko) Version/2.4.0 TV Safari/538.1"

    /** What NewPipeExtractor's URLs were asked for with, and ExoPlayer's old default. */
    const val NEWPIPE =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    const val HLS_MIME = "application/x-mpegURL"
}
