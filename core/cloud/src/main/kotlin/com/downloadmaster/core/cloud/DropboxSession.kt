package com.downloadmaster.core.cloud

import com.downloadmaster.core.common.SecretStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private const val APP_KEY = "dropbox.app_key"
private const val REFRESH = "dropbox.refresh"
private const val VERIFIER = "dropbox.verifier"
private const val STATE = "dropbox.state"

/**
 * OAuth 2 authorization code flow with PKCE, as recommended for apps that cannot keep
 * a secret. Only the public app key is needed, and the user supplies it.
 */
class DropboxSession(
    private val store: SecretStore,
    private val http: OkHttpClient,
    private val tokenUrl: String = "https://api.dropboxapi.com/oauth2/token",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private var access: String? = null
    private var expiresAt = 0L

    private fun random(bytes: Int): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(bytes).also(SecureRandom()::nextBytes))

    suspend fun appKey(): String = store.get(APP_KEY).orEmpty()

    suspend fun connected(): Boolean = store.get(REFRESH) != null

    /** Returns the address to open in the browser. */
    suspend fun begin(appKey: String, redirect: String): String {
        val key = appKey.trim()
        require(key.matches(Regex("[A-Za-z0-9]{5,64}"))) { "That is not a Dropbox app key" }
        val verifier = random(48)
        val state = random(16)
        store.put(APP_KEY, key)
        store.put(VERIFIER, verifier)
        store.put(STATE, state)
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        return "https://www.dropbox.com/oauth2/authorize".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", key)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("token_access_type", "offline")
            .addQueryParameter("redirect_uri", redirect)
            .addQueryParameter("state", state)
            .build().toString()
    }

    /** Accepts the redirect only if it answers the request this app started. */
    suspend fun complete(code: String?, state: String?, redirect: String) = lock.withLock {
        val expected = store.get(STATE)
        val verifier = store.get(VERIFIER)
        if (code == null || verifier == null || expected == null || state != expected) {
            throw CloudException(CloudProblem.AUTH, "This sign-in was not started by the app")
        }
        store.put(STATE, null)
        val answer = token(
            FormBody.Builder().add("grant_type", "authorization_code").add("code", code)
                .add("code_verifier", verifier).add("client_id", appKey()).add("redirect_uri", redirect).build(),
        )
        val refresh = answer.string("refresh_token")
            ?: throw CloudException(CloudProblem.AUTH, "Dropbox did not grant ongoing access")
        store.put(REFRESH, refresh)
        store.put(VERIFIER, null)
        remember(answer)
    }

    suspend fun accessToken(): String = lock.withLock {
        access?.takeIf { clock() < expiresAt }?.let { return it }
        val refresh = store.get(REFRESH) ?: throw CloudException(CloudProblem.AUTH, "Not signed in to Dropbox")
        remember(
            token(
                FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refresh)
                    .add("client_id", appKey()).build(),
            ),
        )
    }

    suspend fun disconnect() = lock.withLock {
        store.put(REFRESH, null)
        access = null
    }

    private suspend fun token(body: FormBody) = http.json(Request.Builder().url(tokenUrl).post(body).build())

    private fun remember(answer: Map<*, *>): String {
        val token = answer.string("access_token") ?: throw CloudException(CloudProblem.AUTH, "No access token")
        // Renewed a minute early, so it does not expire in the middle of a request.
        expiresAt = clock() + ((answer.string("expires_in")?.toLongOrNull() ?: 0) - 60) * 1000
        access = token
        return token
    }
}
