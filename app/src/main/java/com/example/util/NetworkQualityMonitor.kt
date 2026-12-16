package com.example.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.model.AudioQualityPreference
import com.example.model.VideoQualityPreference
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Real-time Internet Speed & Connection Quality Monitor for Owner's Vibe.
 *
 * Powers `AudioQualityPreference.AUTO` and `VideoQualityPreference.AUTO` (default):
 *  - Inspects active Android [ConnectivityManager] + [NetworkCapabilities]
 *    (`linkDownstreamBandwidthKbps`, Wi-Fi/Ethernet/Cellular, metered vs unmetered).
 *  - Blends OS capacity with live observed CDN transfer throughput recorded by
 *    [com.example.player.YouTubeChunkedDataSource] / media reads so users on slow or
 *    congested connections automatically stream lower, stutter-free bitrates and resolutions,
 *    while fast connections get crisp HD / 320K audio seamlessly.
 */
object NetworkQualityMonitor {

    enum class SpeedTier(
        val badgeLabel: String,
        val recommendedAudio: AudioQualityPreference,
        val recommendedVideoHeight: Int,
        val recommendedVideoPreference: VideoQualityPreference
    ) {
        ULTRA_SLOW(
            badgeLabel = "Very Slow",
            recommendedAudio = AudioQualityPreference.LOW,
            recommendedVideoHeight = 240,
            recommendedVideoPreference = VideoQualityPreference.P240
        ),
        SLOW(
            badgeLabel = "Slow",
            recommendedAudio = AudioQualityPreference.LOW,
            recommendedVideoHeight = 360,
            recommendedVideoPreference = VideoQualityPreference.P360
        ),
        MODERATE(
            badgeLabel = "Balanced",
            recommendedAudio = AudioQualityPreference.MEDIUM,
            recommendedVideoHeight = 480,
            recommendedVideoPreference = VideoQualityPreference.P480
        ),
        FAST(
            badgeLabel = "Fast",
            recommendedAudio = AudioQualityPreference.HIGH,
            recommendedVideoHeight = 720,
            recommendedVideoPreference = VideoQualityPreference.P720
        ),
        ULTRA_FAST(
            badgeLabel = "Ultra Fast",
            recommendedAudio = AudioQualityPreference.VERY_HIGH,
            recommendedVideoHeight = 1080,
            recommendedVideoPreference = VideoQualityPreference.P1080
        )
    }

    data class ConnectionSnapshot(
        val tier: SpeedTier,
        val effectiveKbps: Int,
        val isUnmetered: Boolean,
        val transportLabel: String
    ) {
        val summaryText: String
            get() {
                val audioLabel = "${tier.recommendedAudio.targetKbps}K"
                val videoLabel = "${tier.recommendedVideoHeight}p"
                return "$transportLabel (${tier.badgeLabel}) · $audioLabel / $videoLabel"
            }
    }

    private const val THROUGHPUT_STALE_MS = 2 * 60 * 1000L

    @Volatile
    private var appContext: Context? = null

    private val observedThroughputKbps = AtomicInteger(0)
    private val lastSampleAtMs = AtomicLong(0L)

    fun init(context: Context) {
        appContext = context.applicationContext ?: context
    }

    /**
     * Records a live download chunk measurement from ExoPlayer / DataSource reads so `AUTO`
     * reacts quickly when a fast connection throttles down (or recovers).
     */
    fun recordTransferSample(bytesRead: Long, elapsedMs: Long) {
        if (bytesRead < 8_192L || elapsedMs < 20L) return
        val sampleKbps = ((bytesRead * 8L) / elapsedMs).toInt().coerceIn(24, 150_000)
        val now = System.currentTimeMillis()
        val prev = observedThroughputKbps.get()
        val prevAt = lastSampleAtMs.get()
        val blended = if (prev <= 0 || (now - prevAt) > THROUGHPUT_STALE_MS) {
            sampleKbps
        } else {
            ((prev * 65) + (sampleKbps * 35)) / 100
        }
        observedThroughputKbps.set(blended)
        lastSampleAtMs.set(now)
    }

    internal fun resetSamplesForTest() {
        observedThroughputKbps.set(0)
        lastSampleAtMs.set(0L)
    }

    fun getCurrentSnapshot(context: Context? = appContext): ConnectionSnapshot {
        val freshObserved = observedThroughputKbps.get().takeIf {
            it > 0 && (System.currentTimeMillis() - lastSampleAtMs.get()) <= THROUGHPUT_STALE_MS
        } ?: 0

        if (context == null) {
            return classifyFromSignals(
                hasInternet = true,
                isUnmetered = true,
                isCellular = false,
                isWifiOrEthernet = true,
                osDownstreamKbps = 0,
                observedKbps = freshObserved
            )
        }

        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val caps = if (network != null) cm.getNetworkCapabilities(network) else null
            if (caps == null) {
                return@runCatching classifyFromSignals(
                    hasInternet = false,
                    isUnmetered = false,
                    isCellular = false,
                    isWifiOrEthernet = false,
                    osDownstreamKbps = 0,
                    observedKbps = freshObserved
                )
            }
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val isUnmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val isCellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
            val isWifiOrEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            val osDown = caps.linkDownstreamBandwidthKbps.takeIf { it > 0 } ?: 0

            classifyFromSignals(
                hasInternet = hasInternet,
                isUnmetered = isUnmetered,
                isCellular = isCellular,
                isWifiOrEthernet = isWifiOrEthernet,
                osDownstreamKbps = osDown,
                observedKbps = freshObserved
            )
        }.getOrElse {
            classifyFromSignals(
                hasInternet = true,
                isUnmetered = true,
                isCellular = false,
                isWifiOrEthernet = true,
                osDownstreamKbps = 0,
                observedKbps = freshObserved
            )
        }
    }

    /**
     * Pure classifier converting OS network signals + live observed CDN speed into an optimal tier.
     */
    internal fun classifyFromSignals(
        hasInternet: Boolean,
        isUnmetered: Boolean,
        isCellular: Boolean,
        isWifiOrEthernet: Boolean,
        osDownstreamKbps: Int,
        observedKbps: Int
    ): ConnectionSnapshot {
        val transportLabel = when {
            !hasInternet -> "Offline"
            isWifiOrEthernet && isUnmetered -> "Wi-Fi"
            isWifiOrEthernet -> "Wi-Fi Metered"
            isCellular -> "Mobile Data"
            else -> "Network"
        }

        if (!hasInternet) {
            return ConnectionSnapshot(
                tier = SpeedTier.SLOW,
                effectiveKbps = 0,
                isUnmetered = false,
                transportLabel = transportLabel
            )
        }

        // Link capacity reported by Android can overestimate real CDN throughput on congested links,
        // so trust fresh observed CDN speed heavily whenever we have recent measurements.
        val effectiveKbps = when {
            observedKbps > 0 && osDownstreamKbps > 0 -> {
                if (observedKbps < osDownstreamKbps) {
                    ((observedKbps * 85) + (osDownstreamKbps.coerceAtMost(observedKbps * 2) * 15)) / 100
                } else {
                    observedKbps
                }
            }
            observedKbps > 0 -> observedKbps
            osDownstreamKbps > 0 -> osDownstreamKbps
            isWifiOrEthernet && isUnmetered -> 6_500
            isCellular -> 1_800
            else -> 2_500
        }

        // Note: on slow or congested connections, drop down aggressively to protect smooth playback;
        // on metered mobile data without super high throughput, keep video around 480p-720p unless >8 Mbps.
        val tier = when {
            effectiveKbps < 220 -> SpeedTier.ULTRA_SLOW
            effectiveKbps < 520 -> SpeedTier.SLOW
            effectiveKbps < 1_500 -> SpeedTier.MODERATE
            isCellular && !isUnmetered && effectiveKbps < 8_000 -> SpeedTier.FAST
            effectiveKbps < 5_000 -> SpeedTier.FAST
            else -> SpeedTier.ULTRA_FAST
        }

        return ConnectionSnapshot(
            tier = tier,
            effectiveKbps = effectiveKbps,
            isUnmetered = isUnmetered,
            transportLabel = transportLabel
        )
    }

    /**
     * Resolves [AudioQualityPreference.AUTO] into the concrete target bitrate tier for the active connection.
     * Any explicit manual user choice (MAX / 320K / 256K / 160K / 96K / 48K) is returned unchanged.
     */
    fun resolveEffectiveAudioQuality(
        preference: AudioQualityPreference,
        context: Context? = appContext
    ): AudioQualityPreference {
        if (preference != AudioQualityPreference.AUTO) return preference
        return getCurrentSnapshot(context).tier.recommendedAudio
    }

    /**
     * Resolves the adaptive peak video height cap when [VideoQualityPreference.AUTO] is active.
     */
    fun resolveAutoVideoCapHeight(context: Context? = appContext): Int {
        return getCurrentSnapshot(context).tier.recommendedVideoHeight
    }

    fun resolveEffectiveVideoQuality(
        preference: VideoQualityPreference,
        context: Context? = appContext
    ): VideoQualityPreference {
        if (preference != VideoQualityPreference.AUTO) return preference
        return getCurrentSnapshot(context).tier.recommendedVideoPreference
    }
}
