package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ScreenshotEntity
import com.example.data.local.VaultShotDatabase
import com.example.domain.search.SemanticSearchRanker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("VaultShot", appName)
  }

  @Test
  fun `room fts indexes hidden searchKeywords and prioritizes exact ocr phrase`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, VaultShotDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    try {
      val dao = db.screenshotDao()
      val now = System.currentTimeMillis()
      val keywordOnlyId = dao.upsert(
        ScreenshotEntity(
          contentUri = "file:///fts_keywords.png",
          displayName = "IMG_1.png",
          capturedAtMillis = now + 1000,
          ocrText = "",
          aiSummary = "Night city street scene.",
          category = "Travel",
          tags = "city, street",
          searchKeywords = "neon lighting, dark mode, outdoor, night, cyberpunk, rain, wet pavement, photo"
        )
      )
      val exactOcrId = dao.upsert(
        ScreenshotEntity(
          contentUri = "file:///fts_ocr.png",
          displayName = "IMG_2.png",
          capturedAtMillis = now,
          ocrText = "Theme Settings: Dark Mode Enabled",
          aiSummary = "Settings page.",
          category = "Screenshots",
          tags = "settings",
          searchKeywords = "ui, mobile, screenshot"
        )
      )

      val ftsQuery = SemanticSearchRanker.buildFtsQuery("dark mode")
      val ftsResults = dao.searchFtsOnce(ftsQuery, "dark mode")
      assertEquals(listOf(exactOcrId, keywordOnlyId), ftsResults.map { it.id })

      val neonQuery = SemanticSearchRanker.buildFtsQuery("neon lighting")
      val neonResults = dao.searchFtsOnce(neonQuery, "neon lighting")
      assertEquals(listOf(keywordOnlyId), neonResults.map { it.id })

      // Verify explicit FTS rebuild executes cleanly and keeps search_keywords searchable
      val updatedEntity = dao.getById(keywordOnlyId)!!.copy(
        searchKeywords = "flexing, biceps, muscles, gym, mirror selfie, workout, physique"
      )
      dao.update(updatedEntity)
      dao.rebuildFts()

      val gymResults = dao.searchFtsOnce(SemanticSearchRanker.buildFtsQuery("biceps"), "biceps")
      assertEquals(listOf(keywordOnlyId), gymResults.map { it.id })
    } finally {
      db.close()
    }
  }
}
