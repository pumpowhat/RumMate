package com.group6.roommate.core.di

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import coil.ImageLoader
import com.group6.roommate.BuildConfig
import com.group6.roommate.core.auth.AuthInterceptor
import com.group6.roommate.core.auth.RefreshApi
import com.group6.roommate.core.auth.TokenAuthenticator
import com.group6.roommate.core.auth.TokenStore
import com.group6.roommate.feature.room.RoomDirectoryCache
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.BufferedSink
import retrofit2.Invocation
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun authenticatedImageLoader(@ApplicationContext context: Context, retrofit: Retrofit): ImageLoader =
        ImageLoader.Builder(context).callFactory { retrofit.callFactory() }.build()

    @Provides
    @Singleton
    fun tokenStore(@ApplicationContext context: Context): TokenStore = TokenStore(
        PreferenceDataStoreFactory.create {
            context.noBackupFilesDir.resolve("session_tokens.preferences_pb")
        },
    )

    @Provides
    @Singleton
    fun json(): Json = Json { ignoreUnknownKeys = true }

    @Provides
    @Singleton
    internal fun roomDirectory(@ApplicationContext context: Context, tokens: TokenStore, json: Json) =
        RoomDirectoryCache(PreferenceDataStoreFactory.create {
            context.noBackupFilesDir.resolve("room_directory.preferences_pb")
        }, tokens, json)

    @Provides
    @Singleton
    fun retrofit(tokens: TokenStore, json: Json): Retrofit {
        check(BuildConfig.BASE_URL.isNotBlank()) { "Configure the rummateApiBaseUrl Gradle property." }
        return createApiRetrofit(BuildConfig.BASE_URL.toHttpUrl(), tokens, json, clientBuilder())
    }

    private fun clientBuilder() = OkHttpClient.Builder().apply {
        // Server-side Gemini OCR can take up to 15s (OkHttp's default read timeout is 10s).
        readTimeout(30, TimeUnit.SECONDS)
        if (BuildConfig.DEBUG) {
            addInterceptor { chain ->
                val request = chain.request()
                val operation = request.tag(Invocation::class.java)?.method()?.name ?: request.method
                val startedAt = SystemClock.elapsedRealtime()
                chain.proceed(request).also { response ->
                    val duration = SystemClock.elapsedRealtime() - startedAt
                    Log.d("RoomMateHttp", "$operation: HTTP ${response.code} in ${duration}ms")
                }
            }
        }
    }
}

internal fun createApiRetrofit(
    baseUrl: HttpUrl,
    tokens: TokenStore,
    json: Json,
    client: OkHttpClient.Builder = OkHttpClient.Builder(),
): Retrofit {
    val retrofit = Retrofit.Builder()
        .baseUrl(baseUrl)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))

    // Rotating the same refresh token twice may revoke its family on the server.
    val refreshClient = client.build().newBuilder()
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .addInterceptor { chain ->
            val request = chain.request()
            val body = checkNotNull(request.body)
            val oneShotBody = object : RequestBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
                override fun isOneShot() = true
            }
            chain.proceed(request.newBuilder().method(request.method, oneShotBody).build())
        }
        .build()
    val refreshApi = retrofit.client(refreshClient).build().create(RefreshApi::class.java)

    return retrofit.client(
        client.addInterceptor(AuthInterceptor(tokens, baseUrl))
            .authenticator(TokenAuthenticator(tokens, baseUrl, refreshApi))
            .build(),
    ).build()
}
