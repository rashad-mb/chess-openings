package com.rashadmb.chess

import com.rashadmb.chess.core.parseMoves
import com.rashadmb.chess.core.position
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Stands in for lichess.org, and answers each request with a status and a text. */
class FakeLichess(private val answer: (path: String) -> Pair<Int, String>) : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val requests = java.util.concurrent.CopyOnWriteArrayList<String>()

    init {
        Lichess.server = "http://127.0.0.1:${socket.localPort}"
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val client = try { socket.accept() } catch (_: java.io.IOException) { break }
                client.use {
                    val reader = it.getInputStream().bufferedReader()
                    val path = reader.readLine().orEmpty().split(' ').getOrElse(1) { "" }
                    while (!reader.readLine().isNullOrEmpty()) { /* The rest of the request. */ }
                    requests.add(path)
                    val (status, text) = answer(path)
                    it.getOutputStream().write(
                        "HTTP/1.1 $status x\r\nContent-Length: ${text.length}\r\nConnection: close\r\n\r\n$text".toByteArray())
                }
            }
        }
    }

    override fun close() = socket.close()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LichessTest {
    private fun position(text: String) = parseMoves(text, 100).position

    @Test fun answersAreKeptAndBreaksAreRespected() = runBlocking {
        var status = 200
        FakeLichess { status to """{"depth":40,"pvs":[{"moves":"g1f3 b8c6","cp":-35},{"moves":"d2d4","cp":-50}]}""" }.use { server ->
            val known = position("1. a3 e5 2. h3 d5")
            repeat(2) {
                val found = Lichess.evaluate(known, 2)!!
                assertEquals(listOf("g1f3", "d2d4"), found.map { it.move.uci })
                assertEquals(-35, found[0].score)
            }
            assertEquals(1, server.requests.size)
            assertTrue(server.requests[0], server.requests[0].endsWith("&multiPv=2"))
            assertNull("one move is missing", Lichess.evaluate(known, 3))

            status = 404
            val unknown = position("1. a3 e5 2. h3 a6")
            repeat(2) { assertNull(Lichess.evaluate(unknown, 1)) }
            assertEquals(3, server.requests.size)
            assertEquals(1, Lichess.usage().found)

            status = 429
            assertNull(Lichess.evaluate(position("1. a3 e5 2. h3 b6"), 1))
            assertNull(Lichess.evaluate(position("1. a3 e5 2. h3 c6"), 1))
            assertEquals("Lichess has asked for a break (429).", Lichess.usage().problem)
            assertEquals("no request during the break", 4, server.requests.size)
        }
    }
}
