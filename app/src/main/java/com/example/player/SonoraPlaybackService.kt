package com.example.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.MainActivity
import com.example.R
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class SonoraPlaybackService : MediaSessionService() {

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "sonora_media_playback_channel"
        const val NOTIFICATION_ID = 1042
    }

    private var mediaSession: MediaSession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()

        val engine = SonoraPlaybackEngine.getInstance(applicationContext)

        // Wrap ExoPlayer with ForwardingPlayer so lock-screen & notification Next/Previous buttons
        // always stay enabled and drive SonoraPlaybackEngine's full multi-track queue!
        val queueForwardingPlayer = object : ForwardingPlayer(engine.exoPlayer) {
            override fun getAvailableCommands(): Player.Commands {
                return super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> engine.state.value.queue.isNotEmpty()
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun hasNextMediaItem(): Boolean = engine.state.value.queue.size > 1
            override fun hasPreviousMediaItem(): Boolean = engine.state.value.queue.isNotEmpty()

            override fun seekToNext() {
                engine.skipNext()
            }

            override fun seekToNextMediaItem() {
                engine.skipNext()
            }

            override fun seekToPrevious() {
                engine.skipPrevious()
            }

            override fun seekToPreviousMediaItem() {
                engine.skipPrevious()
            }
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Coil-backed BitmapLoader guarantees album cover art renders reliably in Android Media Notification
        val coilBitmapLoader = object : BitmapLoader {
            override fun supportsMimeType(mimeType: String): Boolean = true

            override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
                val future = SettableFuture.create<Bitmap>()
                serviceScope.launch {
                    val bmp = runCatching { BitmapFactory.decodeByteArray(data, 0, data.size) }.getOrNull()
                    if (bmp != null) {
                        future.set(bmp)
                    } else {
                        future.setException(IllegalStateException("Could not decode cover bitmap"))
                    }
                }
                return future
            }

            override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
                val future = SettableFuture.create<Bitmap>()
                serviceScope.launch {
                    val bmp = runCatching {
                        val req = ImageRequest.Builder(applicationContext)
                            .data(uri)
                            .size(512, 512)
                            .allowHardware(false)
                            .build()
                        val res = applicationContext.imageLoader.execute(req)
                        ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                    }.getOrNull()

                    if (bmp != null) {
                        future.set(bmp)
                    } else {
                        val fallback = BitmapFactory.decodeResource(resources, R.drawable.img_default_album_art)
                        if (fallback != null) future.set(fallback)
                        else future.setException(IllegalStateException("Could not load cover artwork"))
                    }
                }
                return future
            }
        }

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(NOTIFICATION_CHANNEL_ID)
            .setChannelName(R.string.notification_channel_playback)
            .setNotificationId(NOTIFICATION_ID)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_notification_music)
            }
        setMediaNotificationProvider(notificationProvider)

        mediaSession = MediaSession.Builder(this, queueForwardingPlayer)
            .setSessionActivity(pendingIntent)
            .setBitmapLoader(coilBitmapLoader)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(NOTIFICATION_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    getString(R.string.notification_channel_playback),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Background music playback controls with album artwork"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}
