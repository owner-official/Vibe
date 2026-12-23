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
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.MainActivity
import com.example.R
import com.example.model.RepeatMode
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.util.Collections
import java.util.concurrent.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Tracks notification swipe/close events distinctly from the explicit Cross (`X`) close button.
 *
 * - 1st notification swipe-dismiss: keeps the song playing uninterrupted and re-posts the notification.
 * - 2nd notification swipe-dismiss (within the active window): stops the song and closes playback.
 * - Tapping the `X` close icon next to Next Song always closes immediately on the 1st click.
 */
internal class NotificationDismissTracker(
    private val doubleDismissWindowMs: Long = DEFAULT_DOUBLE_DISMISS_WINDOW_MS
) {
    enum class Outcome {
        KEEP_PLAYING_AND_REPOST,
        STOP_SONG_AND_CLOSE
    }

    private var dismissCount: Int = 0
    private var lastDismissTimestampMs: Long = 0L

    @Synchronized
    fun onNotificationDismissed(nowMs: Long = SystemClock.elapsedRealtime()): Outcome {
        if (dismissCount > 0 && (nowMs - lastDismissTimestampMs) > doubleDismissWindowMs) {
            dismissCount = 0
        }
        dismissCount += 1
        lastDismissTimestampMs = nowMs
        return if (dismissCount >= 2) {
            dismissCount = 0
            lastDismissTimestampMs = 0L
            Outcome.STOP_SONG_AND_CLOSE
        } else {
            Outcome.KEEP_PLAYING_AND_REPOST
        }
    }

    @Synchronized
    fun reset() {
        dismissCount = 0
        lastDismissTimestampMs = 0L
    }

    @Synchronized
    fun currentDismissCount(): Int = dismissCount

    companion object {
        const val DEFAULT_DOUBLE_DISMISS_WINDOW_MS = 30_000L
    }
}

@OptIn(UnstableApi::class)
class SonoraPlaybackService : MediaSessionService() {

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "sonora_media_playback_channel"
        const val NOTIFICATION_ID = 1042
        const val ACTION_CLOSE_APP = "com.example.player.ACTION_CLOSE_APP"
        const val ACTION_NOTIFICATION_DISMISSED = "com.example.player.ACTION_NOTIFICATION_DISMISSED"
        const val ACTION_FINISH_ACTIVITY = "com.example.player.ACTION_FINISH_ACTIVITY"
        private const val REQUEST_CODE_DISMISS = 2042
    }

    private var mediaSession: MediaSession? = null
    @Volatile
    private var closedByUserInService: Boolean = false
    private val dismissTracker = NotificationDismissTracker()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingBitmapFutures = Collections.synchronizedSet(mutableSetOf<SettableFuture<Bitmap>>())
    private val closeSessionCommand = SessionCommand(ACTION_CLOSE_APP, Bundle.EMPTY)

    // Cross (X) button next to Next Song in notification: 1 click immediately stops song & closes!
    private val closeAppButton: CommandButton by lazy {
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(R.drawable.ic_notification_close)
            .setDisplayName(getString(R.string.cd_close_app))
            .setSessionCommand(closeSessionCommand)
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build()
    }

    private val dismissResetPlayerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            dismissTracker.reset()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                closedByUserInService = false
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()

        val engine = SonoraPlaybackEngine.getInstance(applicationContext)
        engine.exoPlayer.addListener(dismissResetPlayerListener)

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

            override fun hasNextMediaItem(): Boolean {
                val s = engine.state.value
                return s.queue.isNotEmpty() &&
                    (s.repeatMode == RepeatMode.ALL || (s.currentIndex + 1) in s.queue.indices)
            }

            override fun hasPreviousMediaItem(): Boolean = engine.state.value.queue.isNotEmpty()

            override fun seekToNext() {
                dismissTracker.reset()
                engine.skipNext()
            }

            override fun seekToNextMediaItem() {
                dismissTracker.reset()
                engine.skipNext()
            }

            override fun seekToPrevious() {
                dismissTracker.reset()
                engine.skipPrevious()
            }

            override fun seekToPreviousMediaItem() {
                dismissTracker.reset()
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

        val dismissIntent = Intent(this, SonoraPlaybackService::class.java).apply {
            action = ACTION_NOTIFICATION_DISMISSED
        }
        val dismissPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_DISMISS,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notifPerf = com.example.util.DevicePerformanceProfile.detect(applicationContext)
        val notifArtPx = if (notifPerf.isLowRamDevice) notifPerf.artworkThumbnailMaxPx else 512

        // Coil-backed BitmapLoader guarantees album cover art renders reliably in Android Media Notification
        val coilBitmapLoader = object : BitmapLoader {
            override fun supportsMimeType(mimeType: String): Boolean = true

            override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> {
                val future = SettableFuture.create<Bitmap>()
                pendingBitmapFutures.add(future)
                serviceScope.launch {
                    try {
                        if (future.isCancelled) return@launch
                        val bmp = runCatching { decodeSampledBitmapFromBytes(data, notifArtPx) }.getOrNull()
                        if (!future.isDone) {
                            if (bmp != null) {
                                future.set(bmp)
                            } else {
                                future.setException(IllegalStateException("Could not decode cover bitmap"))
                            }
                        }
                    } finally {
                        pendingBitmapFutures.remove(future)
                    }
                }
                return future
            }

            override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
                val future = SettableFuture.create<Bitmap>()
                pendingBitmapFutures.add(future)
                serviceScope.launch {
                    try {
                        if (future.isCancelled) return@launch
                        val localBmp = if (uri.scheme.equals("file", ignoreCase = true)) {
                            runCatching {
                                uri.path?.let { path ->
                                    val file = java.io.File(path)
                                    if (file.exists() && file.length() > 0L) decodeSampledBitmapFromFile(file, notifArtPx) else null
                                }
                            }.getOrNull()
                        } else null

                        val bmp = localBmp ?: runCatching {
                            val model: Any = if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                                java.io.File(uri.path!!)
                            } else {
                                com.example.util.ArtworkUrlHelper.toCoilModel(uri.toString(), notifArtPx) ?: uri
                            }
                            val req = ImageRequest.Builder(applicationContext)
                                .data(model)
                                .size(notifArtPx, notifArtPx)
                                .precision(coil.size.Precision.INEXACT)
                                .allowRgb565(notifPerf.allowRgb565)
                                .allowHardware(false)
                                .build()
                            val res = applicationContext.imageLoader.execute(req)
                            ((res as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                        }.getOrNull()

                        if (!future.isDone) {
                            if (bmp != null) {
                                future.set(bmp)
                            } else {
                                val opts = BitmapFactory.Options().apply {
                                    inPreferredConfig = Bitmap.Config.RGB_565
                                }
                                val fallback = BitmapFactory.decodeResource(resources, R.drawable.img_default_album_art, opts)
                                if (fallback != null) future.set(fallback)
                                else future.setException(IllegalStateException("Could not load cover artwork"))
                            }
                        }
                    } finally {
                        pendingBitmapFutures.remove(future)
                    }
                }
                return future
            }
        }

        val delegateProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(NOTIFICATION_CHANNEL_ID)
            .setChannelName(R.string.notification_channel_playback)
            .setNotificationId(NOTIFICATION_ID)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_notification_music)
            }

        // Wrap DefaultMediaNotificationProvider to attach our 2-swipe deleteIntent while keeping
        // the Cross (X) button next to Next Song as a 1-tap immediate close!
        val dismissAwareProvider = object : MediaNotification.Provider {
            override fun createNotification(
                mediaSession: MediaSession,
                mediaButtonPreferences: ImmutableList<CommandButton>,
                actionFactory: MediaNotification.ActionFactory,
                onNotificationChangedCallback: MediaNotification.Provider.Callback
            ): MediaNotification {
                val wrappedCallback = MediaNotification.Provider.Callback { updated ->
                    updated.notification.deleteIntent = dismissPendingIntent
                    onNotificationChangedCallback.onNotificationChanged(updated)
                }
                val created = delegateProvider.createNotification(
                    mediaSession,
                    mediaButtonPreferences,
                    actionFactory,
                    wrappedCallback
                )
                created.notification.deleteIntent = dismissPendingIntent
                return created
            }

            override fun handleCustomCommand(
                session: MediaSession,
                action: String,
                extras: Bundle
            ): Boolean {
                if (action == ACTION_CLOSE_APP) {
                    performFullCloseAndExit()
                    return true
                }
                return delegateProvider.handleCustomCommand(session, action, extras)
            }
        }
        setMediaNotificationProvider(dismissAwareProvider)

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
        when (intent?.action) {
            ACTION_CLOSE_APP -> {
                // Cross (X) icon next to Next Song: 1 click immediately closes song & service!
                performFullCloseAndExit()
                return START_NOT_STICKY
            }
            ACTION_NOTIFICATION_DISMISSED -> {
                // Swiping/closing the notification itself:
                // 1st dismiss -> keep song playing & re-post notification!
                // 2nd dismiss -> stop song & close playback!
                val engine = SonoraPlaybackEngine.getInstance(applicationContext)
                if (closedByUserInService || engine.isClosedByUser) {
                    stopForegroundAndCancelNotification()
                    stopSelf()
                    return START_NOT_STICKY
                }
                when (dismissTracker.onNotificationDismissed()) {
                    NotificationDismissTracker.Outcome.KEEP_PLAYING_AND_REPOST -> {
                        mediaSession?.let { session ->
                            onUpdateNotification(session, true)
                        }
                        return START_STICKY
                    }
                    NotificationDismissTracker.Outcome.STOP_SONG_AND_CLOSE -> {
                        performStopPlaybackFromDoubleDismiss()
                        return START_NOT_STICKY
                    }
                }
            }
        }

        val engine = SonoraPlaybackEngine.getInstance(applicationContext)
        if (engine.isClosedByUser) {
            stopForegroundAndCancelNotification()
            stopSelf()
            return START_NOT_STICKY
        }
        closedByUserInService = false
        val result = super.onStartCommand(intent, flags, startId)
        val hasActiveTrack = engine.state.value.currentTrack != null
        val playerPlayWhenReady = engine.isPlayerInitialized && engine.exoPlayer.playWhenReady
        if (hasActiveTrack && (engine.isTransitioningTrack || playerPlayWhenReady || engine.state.value.isBuffering)) {
            mediaSession?.let { session ->
                onUpdateNotification(session, true)
            }
        }
        return if (!hasActiveTrack) {
            START_NOT_STICKY
        } else if (result == START_NOT_STICKY) {
            START_STICKY
        } else {
            result
        }
    }

    override fun onUpdateNotification(session: MediaSession, startInForegroundRequired: Boolean) {
        val engine = SonoraPlaybackEngine.getInstance(applicationContext)
        if (closedByUserInService || engine.isClosedByUser) {
            stopForegroundAndCancelNotification()
            return
        }
        val hasActiveTrack = engine.state.value.currentTrack != null
        val playerPlayWhenReady = engine.isPlayerInitialized && engine.exoPlayer.playWhenReady
        val keepInForeground = startInForegroundRequired ||
            (hasActiveTrack && (engine.isTransitioningTrack || playerPlayWhenReady || engine.state.value.isBuffering || engine.state.value.isPlaying))
        super.onUpdateNotification(session, keepInForeground)
    }

    /**
     * Triggered by a single tap on the Cross (`X`) button next to Next Song in the notification:
     * immediately stops playback, removes notification, and closes cleanly.
     */
    private fun performFullCloseAndExit() {
        closedByUserInService = true
        dismissTracker.reset()
        val engine = SonoraPlaybackEngine.getInstance(applicationContext)

        runCatching {
            mediaSession?.let { session ->
                removeSession(session)
                session.release()
            }
            mediaSession = null
        }

        engine.shutdownAndCloseApp()

        runCatching {
            val finishIntent = Intent(ACTION_FINISH_ACTIVITY).setPackage(packageName)
            sendBroadcast(finishIntent)
        }

        stopForegroundAndCancelNotification()
        stopSelf()
    }

    /**
     * Triggered when the user closes/swipes the notification 2 times:
     * stops the song and closes the playback notification cleanly (distinct from `X` button).
     */
    private fun performStopPlaybackFromDoubleDismiss() {
        closedByUserInService = true
        dismissTracker.reset()
        val engine = SonoraPlaybackEngine.getInstance(applicationContext)

        runCatching {
            mediaSession?.let { session ->
                removeSession(session)
                session.release()
            }
            mediaSession = null
        }

        engine.stopAndClear(stopService = false)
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

    /**
     * Closing/swiping the app away from Recents MUST NOT stop music playback!
     * Only tear down the service if the user explicitly closed playback via the notification
     * or if no track is loaded at all.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val engine = SonoraPlaybackEngine.getInstance(applicationContext)
        val hasActiveTrack = engine.state.value.currentTrack != null
        if (closedByUserInService || engine.isClosedByUser || !hasActiveTrack) {
            stopForegroundAndCancelNotification()
            runCatching {
                mediaSession?.release()
                mediaSession = null
            }
            stopSelf()
            return
        }
        // Keep background foreground playback alive and notification pinned when app is closed!
        mediaSession?.let { session ->
            onUpdateNotification(session, true)
        }
    }

    private fun decodeSampledBitmapFromFile(file: java.io.File, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun decodeSampledBitmapFromBytes(data: ByteArray, maxDim: Int): Bitmap? {
        if (data.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDim)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(data, 0, data.size, opts)
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= maxDim && height / (sample * 2) >= maxDim) {
            sample *= 2
        }
        return sample
    }

    override fun onDestroy() {
        val engine = SonoraPlaybackEngine.getInstance(applicationContext)
        if (engine.isPlayerInitialized) {
            runCatching {
                engine.exoPlayer.removeListener(dismissResetPlayerListener)
            }
        }
        synchronized(pendingBitmapFutures) {
            pendingBitmapFutures.forEach { future ->
                if (!future.isDone) {
                    future.setException(CancellationException("Playback service destroyed"))
                }
            }
            pendingBitmapFutures.clear()
        }
        stopForegroundAndCancelNotification()
        serviceScope.cancel()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}
