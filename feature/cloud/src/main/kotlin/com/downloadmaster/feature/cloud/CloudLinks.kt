package com.downloadmaster.feature.cloud

import com.downloadmaster.core.cloud.CloudException
import com.downloadmaster.core.cloud.CloudProblem
import com.downloadmaster.core.cloud.CloudService
import com.downloadmaster.core.cloud.CloudSource
import com.downloadmaster.core.cloud.DriveClient
import com.downloadmaster.core.cloud.DropboxClient
import com.downloadmaster.core.cloud.DropboxSession
import com.downloadmaster.core.common.LinkResolver
import com.downloadmaster.core.common.ResolvedLink
import com.downloadmaster.core.common.SecretStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient

/** Gives the download engine a fresh link or token each time it starts a cloud file. */
class CloudLinkResolver @Inject constructor(
    private val google: GoogleAccess,
    private val drive: DriveClient,
    private val dropboxSession: DropboxSession,
    private val dropbox: DropboxClient,
) : LinkResolver {
    override suspend fun resolve(source: String): ResolvedLink {
        val file = CloudSource.decode(source)
            ?: throw CloudException(CloudProblem.REFUSED, "Unknown cloud file")
        return when (file.service) {
            CloudService.DRIVE -> ResolvedLink(
                drive.downloadUrl(file.id, file.exportType),
                mapOf("Authorization" to "Bearer ${google.token()}"),
            )
            CloudService.DROPBOX ->
                ResolvedLink(dropbox.temporaryLink(dropboxSession.accessToken(), file.id))
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
object CloudModule {
    @Provides
    fun drive(client: OkHttpClient): DriveClient = DriveClient(client)

    @Provides
    fun dropbox(client: OkHttpClient): DropboxClient = DropboxClient(client)

    @Provides
    @Singleton
    fun dropboxSession(store: SecretStore, client: OkHttpClient): DropboxSession = DropboxSession(store, client)

    @Provides
    fun links(resolver: CloudLinkResolver): LinkResolver = resolver
}
