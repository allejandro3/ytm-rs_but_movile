package com.ytmrs.mobile.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** A Context with preferences in memory and files in a temporary folder. */
class FakeContext : ContextWrapper(null) {
    private val stores = HashMap<String, SharedPreferences>()
    private val files: File = Files.createTempDirectory("ytm").toFile().apply { deleteOnExit() }

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        stores.getOrPut(name) { FakePreferences() }

    override fun getFilesDir(): File = files
    override fun getCacheDir(): File = files
    override fun getApplicationContext(): Context = this
}

class FakePreferences : SharedPreferences {
    private val values = HashMap<String, Any?>()

    override fun getAll(): Map<String, *> = values
    override fun getString(key: String, def: String?) = values[key] as String? ?: def
    override fun getStringSet(key: String, def: Set<String>?) = def
    override fun getInt(key: String, def: Int) = values[key] as Int? ?: def
    override fun getLong(key: String, def: Long) = values[key] as Long? ?: def
    override fun getFloat(key: String, def: Float) = values[key] as Float? ?: def
    override fun getBoolean(key: String, def: Boolean) = values[key] as Boolean? ?: def
    override fun contains(key: String) = key in values
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private fun put(key: String, value: Any?) = apply { values[key] = value }
        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, value: Set<String>?) = put(key, value)
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)
        override fun remove(key: String) = apply { values.remove(key) }
        override fun clear() = apply { values.clear() }
        override fun commit() = true
        override fun apply() = Unit
    }
}

/** One request the app sent, and its JSON body when it had one. */
class Sent(val request: Request, val body: JSONObject?) {
    val path: String get() = request.url.encodedPath.removePrefix("/youtubei/v1/")
    val host: String get() = request.url.host
}

/**
 * Stands in for the network: [answer] gives the JSON text of each request, null for a 403, or
 * throws an IOException for a connection that is not there.
 */
class FakeNetwork(private val answer: (Sent) -> String?) {
    val sent = mutableListOf<Sent>()

    val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val text = Buffer().also { request.body?.writeTo(it) }.readUtf8()
        val one = Sent(request, text.takeIf { it.startsWith("{") }?.let(::JSONObject))
        synchronized(sent) { sent += one }
        val reply = answer(one)
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(if (reply == null) 403 else 200)
            .message("")
            .body(reply.orEmpty().toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    fun last(path: String): Sent = sent.last { it.path == path }
}

/** Undoes "challenges" that are only text reversed, so what was solved can be seen. */
object FakeDecoder : StreamDecoder {
    override fun signatureTimestamp() = 20_500
    override fun signature(scrambled: String) = scrambled.reversed()
    override fun throttling(scrambled: String) = scrambled.reversed()
}

fun signedInSession(context: Context = FakeContext()): SessionStore {
    context.getSharedPreferences("ytm_session", 0).edit()
        .putString("cookies", "SID=a; SAPISID=b").apply()
    return SessionStore(context, decrypt = { it })
}

fun track(id: String, setVideoId: String? = null, seconds: Long = 200) = Track(
    id = id,
    title = "Canción $id",
    artist = "Artista",
    thumbnail = null,
    durationSeconds = seconds,
    url = "https://music.youtube.com/watch?v=$id",
    setVideoId = setVideoId,
)

fun offline(): Nothing = throw IOException("sin conexión")
