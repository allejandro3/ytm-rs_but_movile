package com.ytmrs.mobile.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Which player script solves a stream's challenges: the web player's or the TV clients'. */
enum class PlayerScript { WEB, TV }

/**
 * What the web player's stream URLs need before they can be opened: its script's signature
 * timestamp (without it the player answers UNPLAYABLE) and the two challenges that script
 * solves. An interface so the tests do not need YouTube's player.
 */
interface StreamDecoder {
    fun signatureTimestamp(): Int
    fun signature(scrambled: String): String
    fun throttling(scrambled: String): String

    /** The same, for [script] (the TV clients use their own script and timestamp). */
    fun signatureTimestamp(script: PlayerScript): Int = signatureTimestamp()
    fun signature(scrambled: String, script: PlayerScript): String = signature(scrambled)
    fun throttling(scrambled: String, script: PlayerScript): String = throttling(scrambled)
}

/**
 * Solves them with yt-dlp's EJS solver (`assets/ejs`), the one the desktop client uses. There
 * it runs in QuickJS; here in the system WebView's own JavaScript engine, which needs nothing
 * added to the app. That WebView shows nothing, loads nothing and has no network or files: it
 * is only handed text, and only text comes out.
 *
 * Preparing a player takes a few seconds, once per version of it: what comes out is kept in
 * the cache folder. Every method blocks, so none may be called on the main thread.
 */
class WebPlayerDecoder(
    private val context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) : StreamDecoder {
    private class Player(
        val id: String,
        val timestamp: Int,
        val script: File,
        val checkedAt: Long,
        val kind: PlayerScript,
    ) {
        /** Cache stem: the TV script is kept apart from the web one under the same version. */
        val stem: String get() = if (kind == PlayerScript.TV) "$id-tv" else id
    }

    private val directory = File(context.cacheDir, "ejs-$EJS_VERSION")
    private val main = Handler(Looper.getMainLooper())

    private val players = mutableMapOf<PlayerScript, Player>()
    private val failedAt = mutableMapOf<PlayerScript, Long>()

    /** The engine with a player loaded, kept while songs are being resolved. */
    private var engine: Engine? = null
    private var loadedStem: String? = null
    // Never on the main thread itself: whoever holds the lock may be waiting for that thread.
    private val dropEngine = Runnable { Thread(::closeEngine, "ejs-idle").start() }

    @Synchronized
    override fun signatureTimestamp(): Int = current(PlayerScript.WEB).timestamp

    @Synchronized
    override fun signatureTimestamp(script: PlayerScript): Int = current(script).timestamp

    override fun signature(scrambled: String): String = solve("sig", scrambled, PlayerScript.WEB)

    override fun throttling(scrambled: String): String = solve("n", scrambled, PlayerScript.WEB)

    override fun signature(scrambled: String, script: PlayerScript): String =
        solve("sig", scrambled, script)

    override fun throttling(scrambled: String, script: PlayerScript): String =
        solve("n", scrambled, script)

    @Synchronized
    private fun solve(kind: String, challenge: String, scriptKind: PlayerScript): String {
        val player = players[scriptKind] ?: current(scriptKind)
        main.removeCallbacks(dropEngine)
        try {
            val ready = engine?.takeIf { loadedStem == player.stem && !it.gone } ?: run {
                closeEngine()
                Engine(context, main).also {
                    engine = it
                    it.run("window._r = {n: null, sig: null}; (function (_result) {\n${player.script.readText()}\n})(window._r); 'ok'")
                    loadedStem = player.stem
                }
            }
            return ready.run("window._r.$kind(${JSONObject.quote(challenge)})")
        } catch (error: IOException) {
            closeEngine()
            throw error
        } finally {
            main.postDelayed(dropEngine, IDLE_MS)
        }
    }

    @Synchronized
    private fun closeEngine() {
        engine?.close()
        engine = null
        loadedStem = null
    }

    /** The player YouTube serves now, prepared. Its version is checked again every hour. */
    private fun current(kind: PlayerScript): Player {
        val now = System.currentTimeMillis()
        players[kind]?.takeIf { now - it.checkedAt < PLAYER_TTL_MS }?.let { return it }
        // Each song would otherwise download and prepare a player that does not work again.
        if (now - (failedAt[kind] ?: 0L) < RETRY_MS) {
            throw IOException("El reproductor web no se pudo preparar")
        }
        return try {
            load(kind).also { players[kind] = it }
        } catch (error: IOException) {
            failedAt[kind] = now
            throw error
        }
    }

    private fun load(kind: PlayerScript): Player {
        val id = PLAYER_ID.find(get("https://www.youtube.com/iframe_api"))?.groupValues?.get(1)
            ?: throw IOException("Sin versión del reproductor web")
        val stem = if (kind == PlayerScript.TV) "$id-tv" else id
        val script = File(directory, "$stem.js")
        val note = File(directory, "$stem.sts")
        val now = System.currentTimeMillis()
        // The note is written last, so it never stands for half a script.
        note.takeIf { it.isFile && script.isFile }?.readText()?.trim()?.toIntOrNull()?.let {
            return Player(id, it, script, now, kind)
        }
        val path = if (kind == PlayerScript.TV) {
            "player_ias_tcl.vflset/en_US/base.js"
        } else {
            "player_ias.vflset/en_US/base.js"
        }
        val base = get("https://www.youtube.com/s/player/$id/$path")
        val timestamp = TIMESTAMP.find(base)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw IOException("El reproductor $id no dice su marca de tiempo")
        val prepared = prepare(base)
        directory.mkdirs()
        // Two versions are kept per script: YouTube goes back and forth during a rollout,
        // and one script's files must not count against the other's.
        directory.listFiles().orEmpty()
            .filter { it.extension == "sts" && it.nameWithoutExtension.endsWith("-tv") == (kind == PlayerScript.TV) }
            .sortedByDescending { it.lastModified() }.drop(1)
            .forEach { old ->
                old.delete()
                File(directory, "${old.nameWithoutExtension}.js").delete()
            }
        script.writeText(prepared)
        note.writeText(timestamp.toString())
        Log.d(TAG, "Reproductor $stem preparado en ${System.currentTimeMillis() - now} ms")
        return Player(id, timestamp, script, now, kind)
    }

    /** Takes the two functions that solve challenges out of the player's own script. */
    private fun prepare(base: String): String {
        val lib = asset("ejs/yt.solver.lib.min.js")
        val core = asset("ejs/yt.solver.core.js")
        val input = JSONObject()
            .put("type", "player")
            .put("player", base)
            .put("output_preprocessed", true)
            .put("requests", org.json.JSONArray())
        val engine = Engine(context, main)
        try {
            engine.run(
                "window.structuredClone = window.structuredClone || " +
                    "function (x) { return JSON.parse(JSON.stringify(x)); };\n" +
                    "$lib\nwindow.require = function (name) { return lib.lib[name]; };\n" +
                    "$core\nwindow._jsc = jsc; 'ok'",
                wrap = false,
            )
            return engine.run("window._jsc.default($input).preprocessed_player")
        } finally {
            engine.close()
        }
    }

    private fun asset(name: String): String =
        context.assets.open(name).use { it.reader().readText() }

    private fun get(url: String): String =
        client.newCall(Request.Builder().url(url).header("User-Agent", DownloadManager.USER_AGENT).build())
            .execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                response.body?.string().orEmpty()
            }

    /** A WebView used only for its JavaScript: made, used and destroyed on the main thread. */
    private class Engine(context: Context, private val main: Handler) {
        private var web: WebView? = null
        private val waiting = HashSet<CompletableFuture<String>>()

        /** The page's process died (low memory, usually): there is nothing left to ask. */
        @Volatile
        var gone = false
            private set

        init {
            check(Looper.myLooper() != Looper.getMainLooper()) { "Bloquearía la interfaz" }
            onMain { result ->
                web = create(context)
                result.complete("ok")
            }
        }

        @SuppressLint("SetJavaScriptEnabled")
        private fun create(context: Context) = WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.blockNetworkLoads = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                // Unhandled, this would take the whole app down with it.
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    gone = true
                    waiting.toList().forEach {
                        it.completeExceptionally(IOException("El motor de JavaScript se cerró"))
                    }
                    return true
                }
            }
        }

        /**
         * What [script] evaluates to, as text. An expression is wrapped so an exception in it
         * comes back as one; a script with declarations has to run as it is ([wrap] false).
         */
        fun run(script: String, wrap: Boolean = true): String {
            val source = if (!wrap) {
                script
            } else {
                "(function () { try { return {ok: String(eval(${JSONObject.quote(script)}))}; } " +
                    "catch (e) { return {error: String(e)}; } })()"
            }
            val raw = onMain { result ->
                val view = web
                if (view == null || gone) {
                    result.completeExceptionally(IOException("El motor de JavaScript se cerró"))
                } else {
                    view.evaluateJavascript(source) { result.complete(it ?: "null") }
                }
            }
            val value = JSONTokener(raw).nextValue()
            if (!wrap) {
                if (value != "ok") throw IOException("El solucionador no se pudo cargar")
                return "ok"
            }
            val answer = value as? JSONObject ?: throw IOException("Respuesta vacía")
            if (!answer.has("ok")) throw IOException("JavaScript: ${answer.optString("error").take(200)}")
            return answer.getString("ok")
        }

        fun close() {
            main.post {
                web?.destroy()
                web = null
            }
        }

        private fun onMain(block: (CompletableFuture<String>) -> Unit): String {
            val result = CompletableFuture<String>()
            main.post {
                waiting += result
                try {
                    block(result)
                } catch (error: RuntimeException) {
                    // No WebView on this device, or it is being updated right now.
                    result.completeExceptionally(IOException("Sin motor de JavaScript", error))
                }
            }
            try {
                return result.get(LIMIT_SECONDS, TimeUnit.SECONDS)
            } catch (error: ExecutionException) {
                throw error.cause as? IOException ?: IOException(error)
            } catch (error: TimeoutException) {
                throw IOException("El motor de JavaScript no responde", error)
            } finally {
                main.post { waiting -= result }
            }
        }
    }

    private companion object {
        const val TAG = "YtmWebAudio"

        /** yt-dlp/ejs: names the cache folder, because another version prepares differently. */
        const val EJS_VERSION = "0.9.0"
        const val PLAYER_TTL_MS = 60 * 60 * 1000L
        const val RETRY_MS = 10 * 60 * 1000L
        const val IDLE_MS = 30_000L
        const val LIMIT_SECONDS = 45L

        /** `player\/5203c085\/` in iframe_api's script. */
        val PLAYER_ID = Regex("player\\\\?/([0-9a-fA-F]{8})\\\\?/")
        // The web script's has 5 digits, the TV script's 8: 5 to 8, and no more behind it.
        val TIMESTAMP = Regex("(?:signatureTimestamp|sts)\\s*:\\s*(\\d{5,8})(?!\\d)")
    }
}
