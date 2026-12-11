package com.example.ui.player

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.player.SonoraPlaybackEngine
import kotlinx.coroutines.flow.SharedFlow

private const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

/**
 * Hardware-accelerated Official YouTube Chromium WebView Video Engine.
 *
 * - Primary stage: Official YouTube IFrame JS Player API loaded with `https://www.youtube.com`
 *   base origin so YouTube's built-in BotGuard / PO Token validation succeeds on ANY network
 *   (including cloud streaming emulators and restricted mobile carriers).
 * - Automatic Fallback stage: If a music label disables third-party embedding (YouTube Error 101/150/153),
 *   seamlessly switches inside the same WebView to `https://m.youtube.com/watch?v={videoId}` with a
 *   surgical full-bleed `<video>` theatre script so EVERY video plays cleanly inside the player frame!
 * - Synchronized bidirectionally with `SonoraPlaybackEngine` (Play/Pause, Seek, Speed, Aspect Ratio, Auto-Advance).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun EmbeddedYouTubeWebPlayer(
    videoId: String,
    startPositionMs: Long,
    playbackSpeed: Float,
    preferredQuality: String = "hd720",
    commands: SharedFlow<SonoraPlaybackEngine.EmbeddedVideoCommand>,
    onProgress: (videoId: String, positionMs: Long, durationMs: Long, isPlaying: Boolean, isBuffering: Boolean) -> Unit,
    onAspectRatio: (videoId: String, ratio: Float) -> Unit,
    onEnded: (videoId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadedVideoId by remember { mutableStateOf<String?>(null) }
    var useMobileWatchFallback by remember(videoId) { mutableStateOf(false) }

    val latestStartSeconds by rememberUpdatedState(
        (startPositionMs / 1000L).coerceAtLeast(0L)
    )
    val initialStartSeconds = remember(videoId) {
        (startPositionMs / 1000L).coerceAtLeast(0L)
    }

    // Execute Play / Pause / Seek / Speed commands emitted by SonoraPlaybackEngine
    LaunchedEffect(commands, webViewRef, useMobileWatchFallback) {
        commands.collect { cmd ->
            val wv = webViewRef ?: return@collect
            val js = when (cmd) {
                is SonoraPlaybackEngine.EmbeddedVideoCommand.Play ->
                    "window.__sonoraPlay && window.__sonoraPlay();"
                is SonoraPlaybackEngine.EmbeddedVideoCommand.Pause ->
                    "window.__sonoraPause && window.__sonoraPause();"
                is SonoraPlaybackEngine.EmbeddedVideoCommand.SeekTo -> {
                    val sec = (cmd.positionMs / 1000.0).coerceAtLeast(0.0)
                    "window.__sonoraSeek && window.__sonoraSeek($sec);"
                }
                is SonoraPlaybackEngine.EmbeddedVideoCommand.SetSpeed ->
                    "window.__sonoraSetRate && window.__sonoraSetRate(${cmd.speed});"
                is SonoraPlaybackEngine.EmbeddedVideoCommand.SetQuality -> {
                    val safeQ = cmd.youtubeQuality.replace(Regex("""[^a-zA-Z0-9_]"""), "")
                    "window.__sonoraSetQuality && window.__sonoraSetQuality('$safeQ');"
                }
            }
            mainHandler.post {
                runCatching { wv.evaluateJavascript(js, null) }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.removeJavascriptInterface("SonoraVideoBridge")
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(AndroidColor.BLACK)
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                keepScreenOn = true

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    loadsImagesAutomatically = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    builtInZoomControls = false
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    userAgentString = MOBILE_CHROME_UA
                }

                runCatching {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)
                }

                webChromeClient = object : WebChromeClient() {
                    override fun getDefaultVideoPoster(): android.graphics.Bitmap {
                        return android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
                    }
                }

                val bridge = object {
                    @JavascriptInterface
                    fun onProgress(vid: String, posSec: Double, durSec: Double, playing: Boolean, buffering: Boolean) {
                        mainHandler.post {
                            onProgress(
                                vid,
                                (posSec * 1000.0).toLong().coerceAtLeast(0L),
                                (durSec * 1000.0).toLong().coerceAtLeast(0L),
                                playing,
                                buffering
                            )
                        }
                    }

                    @JavascriptInterface
                    fun onAspectRatio(vid: String, ratio: Float) {
                        mainHandler.post {
                            onAspectRatio(vid, ratio)
                        }
                    }

                    @JavascriptInterface
                    fun onEnded(vid: String) {
                        mainHandler.post {
                            onEnded(vid)
                        }
                    }

                    @JavascriptInterface
                    fun onEmbedBlocked(vid: String) {
                        mainHandler.post {
                            if (!useMobileWatchFallback) {
                                useMobileWatchFallback = true
                                val wv = webViewRef ?: return@post
                                loadMobileWatchFallback(wv, vid, latestStartSeconds)
                            }
                        }
                    }
                }
                addJavascriptInterface(bridge, "SonoraVideoBridge")

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val host = request?.url?.host?.lowercase().orEmpty()
                        // Keep all YouTube / Google media navigation inside the embedded stage
                        return !(host.endsWith("youtube.com") ||
                            host.endsWith("youtube-nocookie.com") ||
                            host.endsWith("googlevideo.com") ||
                            host.endsWith("google.com") ||
                            host.endsWith("ytimg.com"))
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (view != null && url?.contains("m.youtube.com/watch") == true) {
                            val activeVid = Regex("""[?&]v=([a-zA-Z0-9_-]{11})""")
                                .find(url)?.groupValues?.getOrNull(1) ?: videoId
                            injectMobileWatchTheatreBridge(
                                webView = view,
                                videoId = activeVid,
                                startSeconds = latestStartSeconds,
                                playbackSpeed = playbackSpeed
                            )
                        }
                    }
                }

                webViewRef = this
                loadedVideoId = videoId
                loadYouTubeIFrameStage(
                    webView = this,
                    videoId = videoId,
                    startSeconds = initialStartSeconds,
                    playbackSpeed = playbackSpeed,
                    preferredQuality = preferredQuality
                )
            }
        },
        update = { wv ->
            if (loadedVideoId != videoId) {
                loadedVideoId = videoId
                useMobileWatchFallback = false
                loadYouTubeIFrameStage(
                    webView = wv,
                    videoId = videoId,
                    startSeconds = initialStartSeconds,
                    playbackSpeed = playbackSpeed,
                    preferredQuality = preferredQuality
                )
            }
        },
        modifier = modifier
    )
}

private fun loadYouTubeIFrameStage(
    webView: WebView,
    videoId: String,
    startSeconds: Long,
    playbackSpeed: Float,
    preferredQuality: String = "hd720"
) {
    val safeVid = videoId.replace(Regex("""[^a-zA-Z0-9_-]"""), "")
    val safeQuality = preferredQuality.replace(Regex("""[^a-zA-Z0-9_]"""), "").ifBlank { "auto" }
    val html = """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width,initial-scale=1.0,maximum-scale=1.0,user-scalable=no" />
          <style>
            html, body {
              margin: 0; padding: 0; width: 100%; height: 100%;
              background: #000000; overflow: hidden;
            }
            #player {
              position: fixed; inset: 0; width: 100vw; height: 100vh;
              border: 0; background: #000000;
            }
          </style>
        </head>
        <body>
          <div id="player"></div>
          <script>
            var VID = "$safeVid";
            var START_SEC = $startSeconds;
            var pendingSeekSec = -1;
            var INIT_RATE = $playbackSpeed;
            var INIT_QUALITY = "$safeQuality";
            var ytPlayer = null;
            var playerReady = false;
            var hasStartedPlaying = false;
            var endedReported = false;
            var blockedTriggered = false;

            function triggerFallback() {
              if (blockedTriggered) return;
              blockedTriggered = true;
              if (window.SonoraVideoBridge) {
                window.SonoraVideoBridge.onEmbedBlocked(VID);
              }
            }

            // Watchdog: if IFrame never starts or stays unstarted for 5.5s, promote to direct m.youtube.com HTML5 stage
            setTimeout(function() {
              if (!hasStartedPlaying && !blockedTriggered) {
                try {
                  var st = ytPlayer && ytPlayer.getPlayerState ? ytPlayer.getPlayerState() : -1;
                  if (st !== 1 && st !== 3) {
                    triggerFallback();
                  }
                } catch (e) {
                  triggerFallback();
                }
              }
            }, 5500);

            window.__sonoraPlay = function() {
              try {
                if (ytPlayer && ytPlayer.playVideo) {
                  ytPlayer.unMute && ytPlayer.unMute();
                  ytPlayer.playVideo();
                }
              } catch (e) {}
            };
            window.__sonoraPause = function() {
              try { if (ytPlayer && ytPlayer.pauseVideo) ytPlayer.pauseVideo(); } catch (e) {}
            };
            window.__sonoraSeek = function(sec) {
              try {
                if (isFinite(sec) && sec >= 0) {
                  START_SEC = sec;
                  pendingSeekSec = sec;
                  if (playerReady && ytPlayer && ytPlayer.seekTo) {
                    ytPlayer.seekTo(sec, true);
                    if (ytPlayer.playVideo) ytPlayer.playVideo();
                  }
                }
              } catch (e) {}
            };
            window.__sonoraSetRate = function(rate) {
              try { if (ytPlayer && ytPlayer.setPlaybackRate) ytPlayer.setPlaybackRate(rate); } catch (e) {}
            };
            window.__sonoraSetQuality = function(q) {
              try {
                if (ytPlayer && ytPlayer.setPlaybackQuality && q && q !== 'auto') {
                  ytPlayer.setPlaybackQuality(q);
                }
              } catch (e) {}
            };

            function pushProgress() {
              try {
                if (!ytPlayer || !ytPlayer.getCurrentTime || !window.SonoraVideoBridge) return;
                var st = ytPlayer.getPlayerState ? ytPlayer.getPlayerState() : -1;
                var cur = ytPlayer.getCurrentTime() || 0;
                var dur = ytPlayer.getDuration ? (ytPlayer.getDuration() || 0) : 0;
                var playing = (st === 1);
                var buffering = (st === 3 || st === -1);
                if (playing) hasStartedPlaying = true;
                window.SonoraVideoBridge.onProgress(VID, cur, dur, playing, buffering);
              } catch (e) {}
            }

            function onYouTubeIframeAPIReady() {
              ytPlayer = new YT.Player('player', {
                videoId: VID,
                width: '100%',
                height: '100%',
                playerVars: {
                  autoplay: 1,
                  playsinline: 1,
                  controls: 0,
                  disablekb: 1,
                  fs: 0,
                  iv_load_policy: 3,
                  modestbranding: 1,
                  rel: 0,
                  enablejsapi: 1,
                  origin: 'https://www.youtube.com',
                  start: START_SEC
                },
                events: {
                  onReady: function(ev) {
                    playerReady = true;
                    try {
                      ev.target.setVolume(100);
                      ev.target.unMute();
                      if (INIT_QUALITY && INIT_QUALITY !== 'auto' && ev.target.setPlaybackQuality) {
                        ev.target.setPlaybackQuality(INIT_QUALITY);
                      }
                      if (INIT_RATE && INIT_RATE !== 1.0) ev.target.setPlaybackRate(INIT_RATE);
                      var targetSeek = (pendingSeekSec >= 0) ? pendingSeekSec : START_SEC;
                      pendingSeekSec = -1;
                      if (targetSeek > 0) ev.target.seekTo(targetSeek, true);
                      ev.target.playVideo();
                    } catch (e) {}
                    setInterval(pushProgress, 350);
                  },
                  onStateChange: function(ev) {
                    var st = ev.data;
                    if (st === 1) {
                      hasStartedPlaying = true;
                      endedReported = false;
                      if (pendingSeekSec > 1 && ytPlayer && ytPlayer.getCurrentTime) {
                        var nowCur = ytPlayer.getCurrentTime() || 0;
                        if (Math.abs(nowCur - pendingSeekSec) > 3) {
                          var s = pendingSeekSec;
                          pendingSeekSec = -1;
                          ytPlayer.seekTo(s, true);
                        } else {
                          pendingSeekSec = -1;
                        }
                      }
                    }
                    if (st === 0 && !endedReported) {
                      endedReported = true;
                      if (window.SonoraVideoBridge) window.SonoraVideoBridge.onEnded(VID);
                    }
                    pushProgress();
                  },
                  onError: function(ev) {
                    // Error 2, 5, 100, 101, 150, 152, 153 -> seamlessly switch to m.youtube.com HTML5 theatre
                    triggerFallback();
                  }
                }
              });
            }

            var tag = document.createElement('script');
            tag.src = 'https://www.youtube.com/iframe_api';
            tag.onerror = function() { triggerFallback(); };
            document.head.appendChild(tag);
          </script>
        </body>
        </html>
    """.trimIndent()

    webView.loadDataWithBaseURL(
        "https://www.youtube.com",
        html,
        "text/html",
        "UTF-8",
        null
    )
}

private fun loadMobileWatchFallback(
    webView: WebView,
    videoId: String,
    startSeconds: Long
) {
    val safeVid = videoId.replace(Regex("""[^a-zA-Z0-9_-]"""), "")
    val url = if (startSeconds > 0L) {
        "https://m.youtube.com/watch?v=$safeVid&t=${startSeconds}s"
    } else {
        "https://m.youtube.com/watch?v=$safeVid"
    }
    webView.loadUrl(url)
}

private fun injectMobileWatchTheatreBridge(
    webView: WebView,
    videoId: String,
    startSeconds: Long,
    playbackSpeed: Float
) {
    val safeVid = videoId.replace(Regex("""[^a-zA-Z0-9_-]"""), "")
    val js = """
        (function() {
          var VID = "$safeVid";
          var START_SEC = $startSeconds;
          var INIT_RATE = $playbackSpeed;
          var seekApplied = false;
          var pendingSeekSec = (START_SEC > 0) ? START_SEC : -1;
          var endedReported = false;
          window.__sonoraUserPaused = false;

          if (!document.getElementById('sonora-theatre-css')) {
            var style = document.createElement('style');
            style.id = 'sonora-theatre-css';
            style.textContent =
              'html, body { margin:0!important; padding:0!important; background:#000!important; overflow:hidden!important; }' +
              'ytm-mobile-topbar-renderer, ytm-item-section-renderer, ytm-single-column-watch-next-results-renderer, ' +
              '.player-controls-top, .player-controls-bottom, .ytp-chrome-top, .ytp-chrome-bottom, ' +
              'ytm-pivot-bar-renderer, .watch-below-the-player { display:none!important; opacity:0!important; pointer-events:none!important; }' +
              'video.html5-main-video, video { position:fixed!important; top:0!important; left:0!important; ' +
              'width:100vw!important; height:100vh!important; object-fit:contain!important; background:#000!important; z-index:2147483647!important; }';
            document.head.appendChild(style);
          }

          function findVideo() {
            return document.querySelector('video.html5-main-video') || document.querySelector('video');
          }

          window.__sonoraPlay = function() {
            window.__sonoraUserPaused = false;
            var v = findVideo();
            if (v) {
              v.muted = false;
              v.volume = 1.0;
              v.play().catch(function(){});
            }
            try {
              var playBtn = document.querySelector('.ytp-large-play-button, button[aria-label="Play"]');
              if (playBtn && (!v || v.paused)) playBtn.click();
            } catch (e) {}
          };
          window.__sonoraPause = function() {
            window.__sonoraUserPaused = true;
            var v = findVideo();
            if (v) v.pause();
          };
          window.__sonoraSeek = function(sec) {
            if (!isFinite(sec) || sec < 0) return;
            START_SEC = sec;
            seekApplied = true;
            pendingSeekSec = sec;
            var v = findVideo();
            if (v) {
              v.currentTime = sec;
              if (!window.__sonoraUserPaused) {
                v.play().catch(function(){});
              }
            }
          };
          window.__sonoraSetRate = function(rate) {
            var v = findVideo();
            if (v && rate > 0) v.playbackRate = rate;
          };

          function syncTick() {
            try {
              var consentBtn = document.querySelector('button[aria-label*="Accept"], button[aria-label*="Reject"], form[action*="consent"] button');
              if (consentBtn) consentBtn.click();
            } catch (e) {}
            var v = findVideo();
            if (!v) return;
            try {
              var unmuteBtn = document.querySelector('.ytp-unmute, button[aria-label*="Unmute"], button[aria-label*="unmute"]');
              if (unmuteBtn) unmuteBtn.click();
              if (v.muted) v.muted = false;
              if (pendingSeekSec >= 0 && v.readyState >= 1) {
                if (Math.abs(v.currentTime - pendingSeekSec) > 2.5) {
                  v.currentTime = pendingSeekSec;
                } else {
                  pendingSeekSec = -1;
                  seekApplied = true;
                }
              } else if (!seekApplied && START_SEC > 0 && v.readyState >= 1) {
                seekApplied = true;
                v.currentTime = START_SEC;
              }
              if (INIT_RATE && INIT_RATE !== 1.0 && Math.abs(v.playbackRate - INIT_RATE) > 0.05) {
                v.playbackRate = INIT_RATE;
              }
              if (!window.__sonoraUserPaused && v.paused && v.readyState >= 2) {
                if (v.currentTime < 0.5) {
                  var playBtn = document.querySelector('.ytp-large-play-button, button[aria-label="Play"]');
                  if (playBtn) playBtn.click();
                }
                v.play().catch(function(){});
              }
              if (v.videoWidth > 0 && v.videoHeight > 0 && window.SonoraVideoBridge) {
                window.SonoraVideoBridge.onAspectRatio(VID, v.videoWidth / v.videoHeight);
              }
              if (window.SonoraVideoBridge) {
                var cur = isFinite(v.currentTime) ? v.currentTime : 0;
                var dur = isFinite(v.duration) ? v.duration : 0;
                var playing = !v.paused && !v.ended && v.readyState >= 2;
                var buffering = !v.paused && v.readyState < 3;
                window.SonoraVideoBridge.onProgress(VID, cur, dur, playing, buffering);
                if (v.ended && !endedReported) {
                  endedReported = true;
                  window.SonoraVideoBridge.onEnded(VID);
                } else if (!v.ended) {
                  endedReported = false;
                }
              }
            } catch (e) {}
          }

          if (window.__sonoraTickInterval) clearInterval(window.__sonoraTickInterval);
          window.__sonoraTickInterval = setInterval(syncTick, 350);
          syncTick();
        })();
    """.trimIndent()
    webView.evaluateJavascript(js, null)
}
