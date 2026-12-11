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
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.MainActivity
import com.example.R
import com.google.common.util.concurrent.Futures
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
        const val ACTION_CLOSE_APP = "com.example.player.ACTION_CLOSE_APP"
        const val ACTION_FINISH_ACTIVITY = "com.example.player.ACTION_FINISH_ACTIVITY"
    }

    private var mediaSession: MediaSession? = null
    @Volatile
    private var closedByUserInService: Boolean = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closeSessionCommand = SessionCommand(ACTION_CLOSE_APP, Bundle.EMPTY)

    private val closeAppButton: CommandButton by lazy {
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(R.drawable.ic_notification_close)
            .setDisplayName(getString(R.string.cd_close_app))
            .setSessionCommand(closeSessionCommand)
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()
    }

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
                    val localBmp = if (uri.scheme.equals("file", ignoreCase = true)) {
                        runCatching {
                            uri.path?.let { path ->
                                val file = java.io.File(path)
                                if (file.exists() && file.length() > 0L) BitmapFactory.decodeFile(path) else null
                            }
                        }.getOrNull()
                    } else null

                    val bmp = localBmp ?: runCatching {
                        val model: Any = if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                            java.io.File(uri.path!!)
                        } else {
                            uri
                        }
                        val req = ImageRequest.Builder(applicationContext)
                            .data(model)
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

        val sessionCallback = object : MediaSession.Callback {
            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo
            ): MediaSession.ConnectionResult {
                val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon()
                    .add(closeSessionCommand)
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands)
                    .setMediaButtonPreferences(listOf(closeAppButton))
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle
            ): ListenableFuture<SessionResult> {
                if (customCommand.customAction == ACTION_CLOSE_APP) {
                    performFullCloseAndExit()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                return super.onCustomCommand(session, controller, customCommand, args)
            }
        }

        mediaSession = MediaSession.Builder(this, queueForwardingPlayer)
            .setSessionActivity(pendingIntent)
            .setBitmapLoader(coilBitmapLoader)
            .setCallback(sessionCallback)
            .setMediaButtonPreferences(listOf(closeAppButton))
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CLOSE_APP) {
            performFullCloseAndExit()
            return START_NOT_STICKY
        }
        val engine = SonoraPlaybackEngine.getInstance(applicationContext)
        if (engine.isClosedByUser) {
            stopForegroundAndCancelNotification()
            stopSelf()
            return START_NOT_STICKY
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val engine = SonoraPlaybackEngine.getInstance(applicationContext)
        if (closedByUserInService || engine.isClosedByUser) {
            stopForegroundAndCancelNotification()
            return
        }
        super.onUpdateNotification(session, startInForegroundRequired)
    }

    private fun performFullCloseAndExit() {
        closedByUserInService = true
        val engine = SonoraPlaybackEngine.getInstance(applicationContext)

        // Detach session from MediaSessionService first so state changes cannot re-post the notification
        runCatching {
            mediaSession?.let { session ->
                removeSession(session)
                session.release()
            }
            mediaSession = null
        }

        engine.shutdownAndCloseApp()

        // Notify MainActivity (even if currently in background) to finish and remove from recents
        runCatching {
            val finishIntent = Intent(ACTION_FINISH_ACTIVITY).setPackage(packageName)
            sendBroadcast(finishIntent)
        }

        stopForegroundAndCancelNotification()
        stopSelf()
    }

    private fun stopForegroundAndCancelNotification() {
        runCatching {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.cancel(NOTIFICATION_ID)
        }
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
        if (SonoraPlaybackEngine.getInstance(applicationContext).isClosedByUser) {
            return null
        }
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val engine = SonoraPlaybackEngine.getInstance(applicationContext)
        val player = mediaSession?.player
        if (engine.isClosedByUser || player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopForegroundAndCancelNotification()
            runCatching {
                mediaSession?.release()
                mediaSession = null
            }
            stopSelf()
        }
    }

    override fun onDestroy() {
        stopForegroundAndCancelNotification()
        serviceScope.cancel()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}
