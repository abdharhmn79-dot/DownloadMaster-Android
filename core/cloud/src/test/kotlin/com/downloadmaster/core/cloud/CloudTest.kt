package com.downloadmaster.core.cloud

import com.downloadmaster.core.common.SecretStore
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * A local server that answers like the documented Drive and Dropbox endpoints.
 * It checks what this code sends; it does not prove that the real services accept it.
 */
class CloudTest {
    private class Seen(val path: String, val query: String?, val auth: String?, val body: String)

    private lateinit var server: HttpServer
    private val seen = mutableListOf<Seen>()
    private var answer: (Seen) -> Pair<Int, String> = { 200 to "{}" }
    private val http = OkHttpClient()
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 10)
        server.createContext("/") { exchange ->
            val request = Seen(
                exchange.requestURI.path, exchange.requestURI.query,
                exchange.requestHeaders.getFirst("Authorization"), exchange.requestBody.readBytes().decodeToString(),
            )
            seen += request
            val (status, text) = answer(request)
            val bytes = text.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.write(bytes)
            exchange.close()
        }
        server.start()
    }

    @After fun stop() = server.stop(0)

    private class MemoryStore : SecretStore {
        val values = HashMap<String, String>()
        override suspend fun get(key: String) = values[key]
        override suspend fun put(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }

    @Test fun drivelistsFoldersFilesShortcutsAndExports() = runBlocking {
        answer = {
            200 to """{"nextPageToken":"p2","files":[
                {"id":"f1","name":"مجلد","mimeType":"application/vnd.google-apps.folder"},
                {"id":"a","name":"فيلم.mp4","mimeType":"video/mp4","size":"42"},
                {"id":"d","name":"تقرير","mimeType":"application/vnd.google-apps.document"},
                {"id":"s","name":"link","mimeType":"application/vnd.google-apps.shortcut",
                 "shortcutDetails":{"targetId":"t","targetMimeType":"application/pdf"}},
                {"id":"x","name":"form","mimeType":"application/vnd.google-apps.form"}]}"""
        }
        val drive = DriveClient(http, base)
        val page = drive.list("tok", "it's")
        assertEquals("p2", page.nextCursor)
        assertEquals(listOf("f1", "a", "d", "t"), page.items.map { it.id })
        assertTrue(page.items[0].isFolder)
        assertEquals(42L, page.items[1].size)
        assertEquals("تقرير.docx", page.items[2].name)
        assertEquals("Bearer tok", seen.single().auth)
        assertTrue(seen.single().query!!.contains("""'it\'s' in parents and trashed = false"""))
        assertTrue(drive.downloadUrl("a b", null).endsWith("/files/a%20b?alt=media&supportsAllDrives=true"))
        assertTrue("/export?mimeType=" in drive.downloadUrl("d", page.items[2].exportType))
    }

    @Test fun dropboxListsPagesAndGivesLinks() = runBlocking {
        answer = { request ->
            when {
                request.path.endsWith("list_folder") -> 200 to
                    """{"entries":[{".tag":"folder","name":"صور","path_lower":"/صور","id":"id:1"},
                    {".tag":"file","name":"a.zip","id":"id:2","size":7}],"has_more":true,"cursor":"c1"}"""
                request.path.endsWith("continue") -> 200 to """{"entries":[],"has_more":false,"cursor":"c2"}"""
                else -> 200 to """{"link":"https://dl.example/x"}"""
            }
        }
        val dropbox = DropboxClient(http, base)
        val first = dropbox.list("tok")
        assertEquals(listOf("/صور", "id:2"), first.items.map { it.id })
        assertEquals("""{"path":"","limit":200}""", seen.last().body)
        assertNull(dropbox.list("tok", cursor = first.nextCursor).nextCursor)
        assertEquals("""{"cursor":"c1"}""", seen.last().body)
        assertEquals("https://dl.example/x", dropbox.temporaryLink("tok", "id:2"))
    }

    @Test fun errorsAreClassified() {
        for ((status, expected) in listOf(401 to CloudProblem.AUTH, 429 to CloudProblem.NETWORK, 409 to CloudProblem.REFUSED)) {
            answer = { status to "{}" }
            val error = assertThrows(CloudException::class.java) { runBlocking { DropboxClient(http, base).list("t") } }
            assertEquals(expected, error.problem)
        }
    }

    @Test fun pkceSignInValidatesStateAndRefreshes(): Unit = runBlocking {
        val store = MemoryStore()
        var now = 0L
        var issued = 0
        answer = { 200 to """{"access_token":"a${++issued}","expires_in":14400,"refresh_token":"r1"}""" }
        val session = DropboxSession(store, http, "$base/oauth2/token") { now }
        val url = session.begin("abc12345", "downloadmaster://oauth/dropbox").toHttpUrl()
        assertEquals("S256", url.queryParameter("code_challenge_method"))
        assertEquals("offline", url.queryParameter("token_access_type"))
        val state = url.queryParameter("state")!!

        assertThrows(CloudException::class.java) {
            runBlocking { session.complete("code", "forged", "downloadmaster://oauth/dropbox") }
        }
        assertTrue(seen.isEmpty())
        session.complete("code", state, "downloadmaster://oauth/dropbox")
        assertTrue("code_verifier=" in seen.single().body && "client_secret" !in seen.single().body)
        assertEquals("a1", session.accessToken())
        now += 14_400_000
        assertEquals("a2", session.accessToken())
        assertTrue("grant_type=refresh_token" in seen.last().body)
        assertTrue(session.connected())
        session.disconnect()
        assertThrows(CloudException::class.java) { runBlocking { session.accessToken() } }
    }

    @Test fun sourcesRoundTrip() {
        val source = CloudSource(CloudService.DRIVE, "id1", "application/pdf")
        assertEquals(source, CloudSource.decode(source.encode()))
        assertEquals(CloudSource(CloudService.DROPBOX, "id:2"), CloudSource.decode("DROPBOX\nid:2\n"))
        assertNull(CloudSource.decode("MEGA\nx"))
    }
}
