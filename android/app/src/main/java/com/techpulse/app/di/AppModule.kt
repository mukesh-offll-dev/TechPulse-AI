package com.techpulse.app.di

import android.content.Context
import androidx.room.Room
import com.techpulse.app.BuildConfig
import com.techpulse.app.data.local.AppDatabase
import com.techpulse.app.data.remote.AuthInterceptor
import com.techpulse.app.data.remote.IdTokenProvider
import com.techpulse.app.data.remote.TechPulseApi
import com.techpulse.app.data.remote.TokenRefreshAuthenticator
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.time.Duration
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides @Singleton
    fun json(): Json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    @Provides @Singleton
    fun okHttp(tokens: IdTokenProvider): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(AuthInterceptor(tokens))
        .authenticator(TokenRefreshAuthenticator(tokens))
        // Generous timeouts: a free-tier backend (Render) can take up to ~1 minute to wake from sleep.
        .connectTimeout(Duration.ofSeconds(30))
        .readTimeout(Duration.ofSeconds(90))
        .apply {
            if (BuildConfig.DEBUG) {
                addInterceptor(HttpLoggingInterceptor().apply {
                    level = HttpLoggingInterceptor.Level.BASIC
                    redactHeader("Authorization")
                })
            }
        }
        .build()

    @Provides @Singleton
    fun api(client: OkHttpClient, json: Json): TechPulseApi = Retrofit.Builder()
        .baseUrl(BuildConfig.API_BASE_URL)
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(TechPulseApi::class.java)

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "techpulse.db")
            // The server is authoritative: if a future schema change has no migration, rebuild and resync.
            .fallbackToDestructiveMigration(dropAllTables = true)
            .build()
}
