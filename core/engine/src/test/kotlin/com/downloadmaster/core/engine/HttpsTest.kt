package com.downloadmaster.core.engine

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HttpsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun downloadsOverTls() = runBlocking {
        val password = "test-only".toCharArray()
        val file = File(folder.root, "key.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val exit = ProcessBuilder(
            keytool, "-genkeypair", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=localhost",
            "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-storetype", "PKCS12", "-alias", "t",
            "-keystore", file.path, "-storepass", String(password), "-keypass", String(password),
        ).inheritIO().start().waitFor()
        assertEquals(0, exit)
        val keys = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, password) } }
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(keys, password) }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
        val context = SSLContext.getInstance("TLS").apply { init(keyManagers.keyManagers, trust.trustManagers, null) }

        val https = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 50)
        https.httpsConfigurator = HttpsConfigurator(context)
        val server = TestServer(https)
        server.add("/s", Resource(3L * 1024 * 1024))
        val client = OkHttpClient.Builder()
            .sslSocketFactory(context.socketFactory, trust.trustManagers.single() as X509TrustManager)
            .build()
        val harness = Harness(folder.newFolder(), settings = MutableStateFlow(com.downloadmaster.core.common.AppSettings()), client = client)
        try {
            val done = harness.finish(harness.add("https://localhost:${server.port}/s"))
            assertEquals(expectedSha(3L * 1024 * 1024), File(done.finalPath!!).sha())
        } finally {
            harness.abandon()
            server.stop()
        }
    }
}
