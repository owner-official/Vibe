package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Owner's Vibe", appName)
  }

  @Test
  fun `audio resolver normalizes titles and preserves capped 160kbps saavn urls`() {
    assertEquals("GOAT", com.example.data.remote.BotBypassAudioResolver.cleanMusicTitle("G.O.A.T. (Official Video)"))
    assertEquals("Zara Zara Lofi", com.example.data.remote.BotBypassAudioResolver.cleanMusicTitle("Zara Zara - Lofi"))
    assertEquals("Arijit Singh", com.example.data.remote.BotBypassAudioResolver.cleanArtistName("Arijit Singh - Topic"))

    val (preserved160Url, kbps160) = com.example.data.remote.SaavnApiClient.adjustBitrateUrl(
      url = "https://aac.saavncdn.com/123/sample_track_160.mp4",
      quality = com.example.model.AudioQualityPreference.HIGH,
      fallbackStep = 0
    )
    assertEquals("https://aac.saavncdn.com/123/sample_track_160.mp4", preserved160Url)
    assertEquals(160, kbps160)

    val (full320Url, kbps320) = com.example.data.remote.SaavnApiClient.adjustBitrateUrl(
      url = "https://aac.saavncdn.com/123/sample_track_320.mp4",
      quality = com.example.model.AudioQualityPreference.HIGH,
      fallbackStep = 0
    )
    assertEquals("https://aac.saavncdn.com/123/sample_track_320.mp4", full320Url)
    assertEquals(320, kbps320)
  }

  @Test
  fun `artwork helper preserves offline downloaded cover art file uris`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val coverFile = java.io.File(context.cacheDir, "offline_test_cover.jpg").apply {
      writeBytes(ByteArray(1024) { 1 })
    }
    try {
      val fileUri = "file://${coverFile.absolutePath}"
      assertEquals(fileUri, com.example.util.ArtworkUrlHelper.upgrade(fileUri))
      assertEquals(coverFile, com.example.util.ArtworkUrlHelper.toCoilModel(fileUri))
    } finally {
      coverFile.delete()
    }
  }
}
