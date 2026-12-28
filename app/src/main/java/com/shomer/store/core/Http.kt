package com.shomer.store.core

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object Http {
    private const val UA = "ShomerStore"

    fun open(url: String, accept: String? = null, fresh: Boolean = false): HttpURLConnection {
        var current = url
        repeat(6) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", UA)
            if (fresh) {
                c.useCaches = false
                c.setRequestProperty("Cache-Control", "no-cache")
            }
            if (accept != null) c.setRequestProperty("Accept", accept)
            var handedOff = false
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without Location")
                    current = URL(URL(current), loc).toString()
                    return@repeat
                }
                if (code !in 200..299) throw IOException("HTTP $code for $current")
                handedOff = true
                return c
            } finally {
                if (!handedOff) c.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }

    fun text(url: String, accept: String? = null, fresh: Boolean = false): String =
        open(url, accept, fresh).let { c -> try { c.inputStream.bufferedReader().readText() } finally { c.disconnect() } }

    fun bytes(url: String, fresh: Boolean = false): ByteArray =
        open(url, fresh = fresh).let { c -> try { c.inputStream.readBytes() } finally { c.disconnect() } }

    /** Downloads to [dest]; returns the SHA-256 (hex) of what was written. */
    fun download(url: String, dest: File, onProgress: ((Long) -> Unit)? = null): String {
        val c = open(url, "application/octet-stream")
        val md = MessageDigest.getInstance("SHA-256")
        try {
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        total += n
                        onProgress?.invoke(total)
                    }
                    out.fd.sync()
                }
            }
        } finally {
            c.disconnect()
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
