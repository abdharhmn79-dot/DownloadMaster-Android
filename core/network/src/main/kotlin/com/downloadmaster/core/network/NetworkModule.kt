package com.downloadmaster.core.network

import com.downloadmaster.core.common.RemoteFileInspector
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import okhttp3.OkHttpClient
import retrofit2.Retrofit

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    fun headService(client: OkHttpClient): FileHeadService = Retrofit.Builder()
        // Every call passes an absolute @Url; Retrofit still requires a base URL.
        .baseUrl("http://localhost/")
        .client(client)
        .build()
        .create(FileHeadService::class.java)

    @Provides
    fun inspector(inspector: HttpFileInspector): RemoteFileInspector = inspector
}
