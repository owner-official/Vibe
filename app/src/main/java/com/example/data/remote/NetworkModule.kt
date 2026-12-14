package com.example.data.remote

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.File
import java.util.concurrent.TimeUnit

object NetworkModule {

    @Volatile
    private var httpCache: Cache? = null

    private val sharedConnectionPool = ConnectionPool(12, 3, TimeUnit.MINUTES)

    // Default OkHttp maxRequestsPerHost is only 5, which queues parallel InnerTube
    // client races + catalog + artwork calls to youtube.com / googlevideo.com!
    private val sharedDispatcher: Dispatcher by lazy {
        Dispatcher().apply {
            maxRequests = 40
            maxRequestsPerHost = 12
        }
    }

    fun initHttpCache(cacheDir: File, maxSizeBytes: Long = 40L * 1024L * 1024L) {
        if (httpCache == null) {
            runCatching {
                httpCache = Cache(File(cacheDir, "http_cache"), maxSizeBytes.coerceAtLeast(10L * 1024L * 1024L))
            }
        }
    }

    fun clearHttpCache() {
        runCatching { httpCache?.evictAll() }
    }

    /**
     * Clean HTTP client with NO forced User-Agent or Accept header overrides and a warm
     * HTTP/2 connection pool for smooth, low-latency ExoPlayer streaming without chunk stutters.
     */
    val rawHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(sharedDispatcher)
            .connectionPool(sharedConnectionPool)
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Dedicated high-resilience client for offline song downloads (generous read timeout,
     * no whole-call timeout cap so slow mobile connections never cut off a full song download).
     */
    val downloadHttpClient: OkHttpClient by lazy {
        rawHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Fast-fail client for probing InnerTube clients, public Piped/Invidious proxies,
     * and bot-free fallback audio catalogs so playback starts quickly without multi-second hangs.
     */
    val fastProbeHttpClient: OkHttpClient by lazy {
        rawHttpClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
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
