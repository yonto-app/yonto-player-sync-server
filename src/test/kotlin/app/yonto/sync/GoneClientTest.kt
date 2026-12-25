package app.yonto.sync

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A client that goes away gives its connection back at once, however far its request had come. */
class GoneClientTest {
    private lateinit var harness: Harness

    @BeforeTest
    fun start() {
        System.setProperty("jdk.httpserver.maxConnections", MOST_CONNECTIONS.toString())
        harness = Harness()
    }

    @AfterTest
    fun stop() = harness.close()

    @Test
    fun `before its headers end`() = dropMany("GET /v1/account HTTP/1.1\r\nHost: x\r\nX-Slow: 1\r\n")

    @Test
    fun `halfway through a body the server reads`() = dropMany("PUT /v1/account HTTP/1.1\r\n$NAMED$HALF_A_BODY")

    @Test
    fun `halfway through a body the server refuses`() = dropMany("POST /v1/records HTTP/1.1\r\n$NAMED$HALF_A_BODY")

    @Test
    fun `halfway through a body of a request answered with none`() {
        harness.createAccount()
        dropMany("DELETE /v1/wrap HTTP/1.1\r\n$KEYED$HALF_A_BODY")
    }

    @Test
    fun `before a short answer`() = dropMany("GET /v1/account HTTP/1.1\r\n$NAMED\r\n", wait = 0)

    @Test
    fun `halfway through a long answer`() {
        harness.createAccount()
        harness.pushLongPull()
        dropMany("GET /v1/records HTTP/1.1\r\n$KEYED\r\n") { it.getInputStream().readNBytes(1000) }
    }

    @Test
    fun `cut off by a failure there is no answer for`() {
        harness.onClock = { throw OutOfMemoryError("as a test has it") }
        val body = newAccountBody()
        dropMany("PUT /v1/account HTTP/1.1\r\n${NAMED}Content-Length: ${body.length}\r\n\r\n$body")
    }

    /** Three times the connections the server has, one after another, and it still answers well before a time limit frees any. */
    private fun dropMany(request: String, wait: Long = 20, beforeGoing: (Socket) -> Unit = {}) {
        repeat(3 * MOST_CONNECTIONS) {
            try {
                harness.smallSocket().use { socket ->
                    socket.getOutputStream().write(request.toByteArray())
                    beforeGoing(socket)
                    Thread.sleep(wait)
                    // Reset rather than closed, as a connection a network drops ends.
                    socket.setSoLinger(true, 0)
                }
            } catch (_: IOException) {
                // Turned away already: what the last lines find.
            }
        }
        Thread.sleep(500)
        val answer = runCatching { harness.statusOf("GET /v1/account HTTP/1.1\r\n$NAMED\r\n") }.getOrElse(Throwable::toString)
        assertEquals("HTTP/1.1 404 Not Found", answer)
    }

    private companion object {
        const val MOST_CONNECTIONS = 10
        const val NAMED = "Host: x\r\nYonto-Account: lic_nobody\r\n"
        const val HALF_A_BODY = "Content-Length: 5000\r\n\r\n{"
    }
}

val KEYED = "Host: x\r\nYonto-Account: $ACCOUNT\r\nYonto-Device: $DEVICE_A\r\nAuthorization: Yonto-Sync ${Vectors.auth}\r\nYonto-Device-Secret: ${Vectors.secret}\r\n"

/** A connection whose client takes in little before it reads, so a long answer waits on it. */
fun Harness.smallSocket() = Socket().apply {
    receiveBufferSize = 4096
    soTimeout = 40_000
    connect(InetSocketAddress("127.0.0.1", server.port))
}

fun Harness.statusOf(request: String): String? = smallSocket().use { socket ->
    socket.getOutputStream().write(request.toByteArray())
    socket.getInputStream().bufferedReader().readLine()
}

/** A whole account, as a device makes one. */
fun newAccountBody() =
    """{"verifier":"${Vectors.verifier}","generation":1,"device":{"id":"$DEVICE_A","platform":"ios","publicKey":"${Vectors.allowingKey}","signingKey":"${Vectors.joiningKey}","secretHash":"${Vectors.secretHash}"}}"""

/** Records whose first pull is a page of the most bytes one may be. */
fun Harness.pushLongPull() {
    val sealed = "A".repeat(80_000)
    val answer = push(*Array(LONG_PULL_RECORDS) { record(id = idOf(it), sealed = sealed) })
    assertEquals(LONG_PULL_RECORDS, answer.json.strings("taken").size)
}

const val LONG_PULL_RECORDS = 30
