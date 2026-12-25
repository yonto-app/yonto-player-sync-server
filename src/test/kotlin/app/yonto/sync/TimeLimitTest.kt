package app.yonto.sync

import java.net.Socket
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** The server's own 30 seconds, waited out: they end a client that never reads, and leave alone a slow one that does. */
class TimeLimitTest {
    @Test
    fun `clients that never read their answers give their connections back`() = served { h ->
        val asked = (1..MOST_CONNECTIONS).map {
            h.smallSocket().also { socket -> runCatching { socket.getOutputStream().write(pull("10.1.0.$it")) } }
        }
        Thread.sleep(500)
        assertNotEquals(ANSWERED, runCatching { h.statusOf(ASK) }.getOrNull(), "the connections were not all taken")

        Thread.sleep(32_000)
        // Several held at once, since the harness's own idle connection ends by itself too.
        val answered = (1..MOST_CONNECTIONS / 2).map { h.smallSocket().also { socket -> socket.getOutputStream().write(ASK.toByteArray()) } }
        answered.forEach { assertEquals(ANSWERED, it.getInputStream().bufferedReader().readLine()) }
        (asked + answered).forEach(Socket::close)
    }

    @Test
    fun `a phone on a bad network sends and reads at its own pace`() = served { h ->
        val uploading = CompletableFuture.supplyAsync { h.uploadSlowly() }
        val whole = h.request("GET", "/v1/records", headers = h.headers()).text.length

        assertEquals(whole, h.downloadSlowly())
        assertEquals("HTTP/1.1 201 Created", uploading.get())
    }

    private fun served(test: (Harness) -> Unit) {
        System.setProperty("jdk.httpserver.maxConnections", MOST_CONNECTIONS.toString())
        Harness({ it.copy(behindProxy = true) }).use { h ->
            h.createAccount()
            h.pushLongPull()
            test(h)
        }
    }

    private fun Harness.uploadSlowly(): String? = smallSocket().use { socket ->
        val body = newAccountBody()
        val out = socket.getOutputStream()
        out.write("PUT /v1/account HTTP/1.1\r\nHost: x\r\nYonto-Account: lic_slow\r\nContent-Length: ${body.length}\r\n\r\n".toByteArray())
        body.chunked(body.length / SLOW_SECONDS + 1).forEach {
            out.write(it.toByteArray())
            Thread.sleep(1000)
        }
        socket.getInputStream().bufferedReader().readLine()
    }

    /** The size of the body that came. */
    private fun Harness.downloadSlowly(): Int = smallSocket().use { socket ->
        socket.getOutputStream().write(pull("10.2.0.1"))
        var answer = ""
        do {
            Thread.sleep(1000)
            val piece = String(socket.getInputStream().readNBytes(LONG_PULL_CHARS / SLOW_SECONDS), Charsets.ISO_8859_1)
            answer += piece
        } while (piece.isNotEmpty())
        answer.substringAfter("\r\n\r\n").length
    }

    /** From an address of its own, since one client's long answers share a part of the memory. */
    private fun pull(from: String) = "GET /v1/records HTTP/1.1\r\nConnection: close\r\nX-Forwarded-For: $from\r\n$KEYED\r\n".toByteArray()

    private companion object {
        const val MOST_CONNECTIONS = 10
        const val SLOW_SECONDS = 10
        const val LONG_PULL_CHARS = 1_400_000
        const val ANSWERED = "HTTP/1.1 404 Not Found"
        const val ASK = "GET /v1/joins HTTP/1.1\r\nHost: x\r\nYonto-Account: lic_other\r\n\r\n"
    }
}
