package com.example.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.Cache
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.File
import java.util.concurrent.TimeUnit

object NetworkModule {

    @Volatile
    private var httpCache: Cache? = null

    fun initHttpCache(cacheDir: File) {
        if (httpCache == null) {
            runCatching {
                httpCache = Cache(File(cacheDir, "http_cache"), 50L * 1024L * 1024L)
            }
        }
    }

    fun clearHttpCache() {
        runCatching { httpCache?.evictAll() }
    }

    /**
     * Clean HTTP client with NO forced User-Agent or Accept header overrides.
     * Essential for NewPipeExtractor (InnerTube ANDROID_VR / IOS / WEB spoofing)
     * and Media3 ExoPlayer googlevideo.com / audio CDN playback so YouTube never
     * flags requests as bots or rejects media streams with HTTP 403.
     */
    val rawHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Fast-fail client for probing InnerTube clients, public Piped/Invidious proxies,
     * and bot-free fallback audio catalogs so playback starts quickly without multi-second hangs.
     */
    val fastProbeHttpClient: OkHttpClient by lazy {
        rawHttpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    /**
     * General API client for Audius & Piped Retrofit services with HTTP disk cache.
     * Only adds default headers when not already set by the request.
     */
    val okHttpClient: OkHttpClient by lazy {
        rawHttpClient.newBuilder()
            .apply { httpCache?.let { cache(it) } }
            .addInterceptor { chain ->
                val original = chain.request()
                val builder = original.newBuilder()
                if (original.header("User-Agent") == null) {
                    builder.header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                    )
                }
                if (original.header("Accept") == null) {
                    builder.header("Accept", "application/json, */*;q=0.8")
                }
                chain.proceed(builder.build())
            }
            .build()
    }

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    val audiusApi: AudiusApiService by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.audius.co/v1/")
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(AudiusApiService::class.java)
    }

    val pipedApi: PipedApiService by lazy {
        Retrofit.Builder()
            .baseUrl("https://pipedapi.kavin.rocks/")
            .client(fastProbeHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(PipedApiService::class.java)
    }
}
