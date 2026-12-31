package com.downloadmaster.feature.cloud

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.downloadmaster.core.cloud.CloudException
import com.downloadmaster.core.cloud.CloudProblem
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

private const val DRIVE_READ = "https://www.googleapis.com/auth/drive.readonly"

sealed interface GoogleGrant {
    data class Token(val value: String) : GoogleGrant
    /** The user has to approve on a Google screen. */
    data class NeedsConsent(val intent: PendingIntent) : GoogleGrant
}

/**
 * Google's official authorization client. No key or secret is in the app: Google
 * recognises it by package name and signing certificate, registered in Cloud Console.
 */
class GoogleAccess @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val client = Identity.getAuthorizationClient(context)

    private suspend fun authorize(): AuthorizationResult = suspendCancellableCoroutine { continuation ->
        val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE_READ))).build()
        client.authorize(request)
            .addOnSuccessListener { continuation.resume(it) }
            .addOnFailureListener { continuation.resumeWithException(it) }
    }

    suspend fun grant(): GoogleGrant {
        val result = try {
            authorize()
        } catch (error: ApiException) {
            throw CloudException(CloudProblem.AUTH, "Google sign-in failed (${error.statusCode})")
        }
        val consent = result.pendingIntent
        if (result.hasResolution() && consent != null) return GoogleGrant.NeedsConsent(consent)
        return GoogleGrant.Token(result.accessToken ?: throw CloudException(CloudProblem.AUTH, "No access token"))
    }

    /** For background work, where no consent screen can be shown. */
    suspend fun token(): String = when (val grant = grant()) {
        is GoogleGrant.Token -> grant.value
        is GoogleGrant.NeedsConsent -> throw CloudException(CloudProblem.AUTH, "Sign in to Google Drive again")
    }

    fun tokenFromConsent(data: Intent?): String? = try {
        client.getAuthorizationResultFromIntent(data).accessToken
    } catch (_: ApiException) {
        null
    }
}
