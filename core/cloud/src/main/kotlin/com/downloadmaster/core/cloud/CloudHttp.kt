package com.downloadmaster.core.cloud

import com.downloadmaster.core.files.Json
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Sends an API request and returns the JSON object it answers with. */
internal suspend fun OkHttpClient.json(request: Request): Map<*, *> = withContext(Dispatchers.IO) {
    try {
        newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val problem = when {
                    response.code == 401 -> CloudProblem.AUTH
                    // The token endpoint answers 400 when a refresh token was revoked.
                    response.code == 400 && "invalid_grant" in text -> CloudProblem.AUTH
                    response.code == 429 || response.code >= 500 -> CloudProblem.NETWORK
                    else -> CloudProblem.REFUSED
                }
                // The body may echo request details, so only the status is reported.
                throw CloudException(problem, "HTTP ${response.code}")
            }
            Json.parse(text) as? Map<*, *> ?: throw CloudException(CloudProblem.REFUSED, "Unexpected answer")
        }
    } catch (error: CloudException) {
        throw error
    } catch (error: IOException) {
        throw CloudException(CloudProblem.NETWORK, error.message ?: "Network error")
    } catch (error: IllegalArgumentException) {
        throw CloudException(CloudProblem.REFUSED, "Unreadable answer")
    }
}

internal fun Map<*, *>.string(key: String): String? = this[key]?.toString()

internal fun Map<*, *>.objects(key: String): List<Map<*, *>> =
    (this[key] as? List<*>)?.filterIsInstance<Map<*, *>>().orEmpty()
