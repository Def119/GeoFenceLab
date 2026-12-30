package com.geofencelab

import android.content.SharedPreferences
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody
import okio.ForwardingSource
import okio.buffer
import java.io.IOException

/** Charges HTTP response bodies and tile requests to a persisted user-initiated region. */
internal class OpenFreeMapQuota(private val prefs: SharedPreferences) : Interceptor {
    private val lock = Any()
    private var activeId: Long? = null

    fun create(id: Long) = synchronized(lock) {
        check(prefs.edit().putLong("region", id).putInt("tiles", 0).putLong("bytes", 0).commit())
    }

    fun activate(id: Long): Boolean = synchronized(lock) {
        if (prefs.getLong("region", -1) != id || exhausted(id)) return false
        activeId = id
        true
    }

    fun pause() = synchronized(lock) { activeId = null }

    fun exhausted(id: Long): Boolean = synchronized(lock) {
        prefs.getLong("region", -1) == id &&
            (prefs.getInt("tiles", 0) >= MAX_TILES || prefs.getLong("bytes", 0) >= MAX_BYTES)
    }

    internal fun reserve(id: Long, bytes: Long): Long = synchronized(lock) {
        if (prefs.getLong("region", -1) != id) throw IOException("Offline region changed")
        val used = prefs.getLong("bytes", 0)
        val allowed = minOf(bytes, MAX_BYTES - used)
        if (allowed <= 0 || !prefs.edit().putLong("bytes", used + allowed).commit()) {
            throw IOException("Offline download byte limit reached")
        }
        allowed
    }

    private fun refund(id: Long, bytes: Long) = synchronized(lock) {
        if (bytes > 0 && prefs.getLong("region", -1) == id) {
            prefs.edit().putLong("bytes", prefs.getLong("bytes", 0) - bytes).commit()
        }
    }

    internal fun claim(path: String): Long? = synchronized(lock) {
        activeId?.also {
            if (exhausted(it)) throw IOException("Offline download limit reached")
            if (isTile(path)) {
                val count = prefs.getInt("tiles", 0)
                if (count >= MAX_TILES || !prefs.edit().putInt("tiles", count + 1).commit()) {
                    throw IOException("Offline download tile limit reached")
                }
            }
        }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val id = claim(request.url.encodedPath) ?: return chain.proceed(request)
        val response = chain.proceed(request)
        val body = response.body ?: return response
        val declared = body.contentLength()
        if (declared == 0L) return response
        val source = object : ForwardingSource(body.source()) {
            private var readBytes = 0L

            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                if (byteCount == 0L) return 0
                if (declared >= 0 && readBytes >= declared) return -1
                val requested = if (declared >= 0) minOf(byteCount, declared - readBytes) else byteCount
                val reservation = reserve(id, requested)
                // Failed reads retain their reservation, since the transfer may already have occurred.
                val read = super.read(sink, reservation)
                val actual = read.coerceAtLeast(0)
                refund(id, reservation - actual)
                readBytes += actual
                return read
            }
        }.buffer()
        return response.newBuilder().body(object : ResponseBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun source() = source
        }).build()
    }

    companion object {
        const val MAX_TILES = 3_000
        const val MAX_BYTES = 50_000_000L
        private val tilePath = Regex("""/[^?]*/\d+/\d+/\d+\.(pbf|mvt|png|webp|jpg|jpeg)$""")
        internal fun isTile(path: String) = tilePath.matches(path)
    }
}
