package com.olchat.app.di

import com.olchat.app.data.providers.CleartextNotAllowedException
import com.olchat.app.data.providers.CleartextPolicy
import com.olchat.app.data.providers.OLChatJson
import com.olchat.app.data.server.DataStoreServerPrefs
import com.olchat.app.data.server.ServerPrefs
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.domain.util.AppClock
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @Singleton
    fun provideJson(): Json = OLChatJson

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor { chain ->
            val request = chain.request()
            // Enforce the cleartext rule at the HTTP layer as well (see network_security_config.xml).
            if (request.url.scheme == "http" && !CleartextPolicy.isLocalHost(request.url.host)) throw CleartextNotAllowedException()
            chain.proceed(request)
        }
        .build()

    @Provides
    @Singleton
    fun provideClock(): AppClock = AppClock.SYSTEM

    @Provides
    @Singleton
    fun provideServerPrefs(settings: SettingsRepository): ServerPrefs = DataStoreServerPrefs(settings)
}
