package com.vknxworks.vaultctrl.data.bw

import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.Collections

/**
 * Security review (2026-12-15): the access token only ever goes to the account's own server, redirects are never
 * followed (so no token or request body reaches another host, and https can't be turned into http), and addresses
 * other than https (or this device) are refused before connecting.
 */
class NetworkSafetyTest {
    private lateinit var own: HttpServer
    private lateinit var other: HttpServer
    /** (path, Authorization header) of every request each server saw. */
    private val ownSeen = Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
    private val otherSeen = Collections.synchronizedList(mutableListOf<Pair<String, String?>>())

    private fun server(seen: MutableList<Pair<String, String?>>, redirectTo: () -> String): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                seen += ex.requestURI.path to ex.requestHeaders.getFirst("Authorization")
                if (ex.requestURI.path.endsWith("/redirect")) {
                    ex.responseHeaders.add("Location", redirectTo())
                    ex.sendResponseHeaders(302, -1)
                } else {
                    val b = "file".toByteArray()
                    ex.sendResponseHeaders(200, b.size.toLong())
                    ex.responseBody.use { it.write(b) }
                }
                ex.close()
            }
            start()
        }

    private fun base(s: HttpServer) = "http://127.0.0.1:${s.address.port}"

    @Before
    fun up() {
        other = server(otherSeen) { "" }
        own = server(ownSeen) { base(other) + "/stolen" }
    }

    @After
    fun down() {
        own.stop(0)
        other.stop(0)
    }

    private fun api(): Api = Api(Urls.of("self", base(own)), "device", "test").apply {
        setTokens(Tokens(access = "SECRET-TOKEN", refresh = "r", expires = Dates.now() + 3600))
    }

    @Test
    fun tokenOnlyForTheOwnServer() {
        val a = api()
        // A server-relative address: the account's server, with the token.
        assertEquals("file", a.download("/attachments/1").toString(Charsets.UTF_8))
        assertEquals("Bearer SECRET-TOKEN", ownSeen.last().second)
        // Another host (here: another port on the same machine, the closest look-alike): no token.
        assertEquals("file", a.download(base(other) + "/blob").toString(Charsets.UTF_8))
        assertNull(otherSeen.last().second)
    }

    @Test
    fun redirectsAreNotFollowed() {
        val a = api()
        try {
            a.download("/redirect")
            fail("a redirect must not count as a download")
        } catch (e: ApiException) {
            assertEquals(302, e.status)
        }
        // The other server never saw the request, let alone the token.
        assertTrue(otherSeen.isEmpty())
        try {
            a.call("GET", "/redirect")
            fail()
        } catch (e: ApiException) {
            assertEquals(302, e.status)
        }
        assertTrue(otherSeen.isEmpty())
    }

    @Test
    fun plainHttpOnlyForThisDevice() {
        val a = api()
        for (bad in listOf("http://198.51.100.7/file", "ftp://example.org/file", "file:///etc/passwd", "http://localhost.evil.example/x")) {
            assertTrue(bad, runCatching { a.download(bad) }.exceptionOrNull() is ApiException)
        }
        for (bad in listOf("http://example.org", "http://127.0.0.1.evil.example", "http://10.0.0.1")) {
            assertTrue(bad, runCatching { Urls.of("self", bad) }.isFailure)
        }
        assertTrue(runCatching { a.uploadAzure("http://example.org/blob", ByteArray(1)) }.isFailure)
    }
}
