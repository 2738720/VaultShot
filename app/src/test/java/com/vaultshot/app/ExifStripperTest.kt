package com.vaultshot.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import com.vaultshot.app.data.local.ScreenshotEntity
import com.vaultshot.app.data.preferences.VaultSettingsState
import com.vaultshot.app.domain.share.ExifStripper
import com.vaultshot.app.domain.share.MediaUploadSource
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class ExifStripperTest {

    private fun createJpegWithSensitiveExif(file: File) {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
        }
        bmp.recycle()

        val exif = ExifInterface(file.absolutePath)
        exif.setAttribute(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_ROTATE_90.toString()
        )
        exif.setAttribute(ExifInterface.TAG_MAKE, "Google")
        exif.setAttribute(ExifInterface.TAG_MODEL, "Pixel 9 Pro")
        exif.setAttribute(ExifInterface.TAG_SOFTWARE, "HDR+ 1.0")
        exif.setAttribute(ExifInterface.TAG_ARTIST, "Alice Photographer")
        exif.setAttribute(ExifInterface.TAG_COPYRIGHT, "Copyright 2026 Alice")
        exif.setAttribute(ExifInterface.TAG_USER_COMMENT, "Private secret comment")
        exif.setAttribute(ExifInterface.TAG_IMAGE_UNIQUE_ID, "UID-987654321")
        exif.setAttribute(ExifInterface.TAG_BODY_SERIAL_NUMBER, "BODY-SN-112233")
        exif.setAttribute(ExifInterface.TAG_LENS_SERIAL_NUMBER, "LENS-SN-445566")
        exif.setLatLong(37.7749, -122.4194)
        exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, "42/1")
        exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, "0")
        exif.setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, "12:34:56")
        exif.setAttribute(ExifInterface.TAG_GPS_DATESTAMP, "2026:12:04")
        exif.saveAttributes()
    }

    @Test
    fun `stripExifOnShare setting defaults to true`() {
        assertTrue(VaultSettingsState().stripExifOnShare)
    }

    @Test
    fun `stripFile removes sensitive EXIF tags, preserves orientation, and keeps original untouched`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "orig_exif_${System.nanoTime()}.jpg")
        var clean: File? = null
        try {
            createJpegWithSensitiveExif(source)

            clean = ExifStripper.stripFile(context, source)
            assertNotEquals(source.absolutePath, clean.absolutePath)
            assertTrue(clean.exists())
            assertEquals(
                ExifStripper.cleanCacheDir(context).absolutePath,
                clean.parentFile?.absolutePath
            )

            val cleanExif = ExifInterface(clean.absolutePath)
            assertEquals(
                ExifInterface.ORIENTATION_ROTATE_90.toString(),
                cleanExif.getAttribute(ExifInterface.TAG_ORIENTATION)
            )
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_MAKE))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_MODEL))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_SOFTWARE))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_ARTIST))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_COPYRIGHT))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_USER_COMMENT))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_IMAGE_UNIQUE_ID))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_BODY_SERIAL_NUMBER))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_LENS_SERIAL_NUMBER))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_GPS_LONGITUDE))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_GPS_ALTITUDE))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_GPS_TIMESTAMP))
            assertNull(cleanExif.getAttribute(ExifInterface.TAG_GPS_DATESTAMP))
            assertNull(cleanExif.latLong)

            // Verify original file still has all original tags untouched
            val origExif = ExifInterface(source.absolutePath)
            assertEquals("Google", origExif.getAttribute(ExifInterface.TAG_MAKE))
            assertEquals("Pixel 9 Pro", origExif.getAttribute(ExifInterface.TAG_MODEL))
            assertNotNull(origExif.latLong)
        } finally {
            source.delete()
            if (clean != null && clean != source) clean.delete()
        }
    }

    @Test
    fun `stripFile safely passes through videos and unsupported formats without crashing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val videoFile = File(context.cacheDir, "clip_${System.nanoTime()}.mp4").apply {
            writeBytes(byteArrayOf(0x00, 0x00, 0x00, 0x18))
        }
        val gifFile = File(context.cacheDir, "anim_${System.nanoTime()}.gif").apply {
            writeBytes("GIF89a".toByteArray())
        }
        val corruptJpg = File(context.cacheDir, "bad_${System.nanoTime()}.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        }
        try {
            assertEquals(videoFile.absolutePath, ExifStripper.stripFile(context, videoFile, "video/mp4").absolutePath)
            assertEquals(gifFile.absolutePath, ExifStripper.stripFile(context, gifFile, "image/gif").absolutePath)
            assertEquals(corruptJpg.absolutePath, ExifStripper.stripFile(context, corruptJpg, "image/jpeg").absolutePath)
        } finally {
            videoFile.delete()
            gifFile.delete()
            corruptJpg.delete()
        }
    }

    @Test
    fun `MediaUploadSource resolveFile strips EXIF when enabled and cleans up temp copy`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val source = File(context.cacheDir, "upload_src_${System.nanoTime()}.jpg")
        try {
            createJpegWithSensitiveExif(source)
            val entity = ScreenshotEntity(
                id = 77L,
                contentUri = Uri.fromFile(source).toString(),
                displayName = "vacation.jpg",
                capturedAtMillis = 1_700_000_000_000L,
                ocrText = "",
                aiSummary = "",
                category = "Photos",
                tags = ""
            )

            val resolved = MediaUploadSource.resolveFile(context, entity, stripExif = true)
            val uploadedBytes = resolved.openInputStream().use { it.readBytes() }
            val verifyCopy = File(context.cacheDir, "verify_upload_${System.nanoTime()}.jpg")
            try {
                verifyCopy.writeBytes(uploadedBytes)
                val uploadedExif = ExifInterface(verifyCopy.absolutePath)
                assertEquals(
                    ExifInterface.ORIENTATION_ROTATE_90.toString(),
                    uploadedExif.getAttribute(ExifInterface.TAG_ORIENTATION)
                )
                assertNull(uploadedExif.getAttribute(ExifInterface.TAG_MAKE))
                assertNull(uploadedExif.getAttribute(ExifInterface.TAG_MODEL))
                assertNull(uploadedExif.latLong)
            } finally {
                verifyCopy.delete()
            }

            resolved.cleanup()
            assertEquals(0, ExifStripper.cleanCacheDir(context).listFiles()?.size ?: 0)
        } finally {
            source.delete()
        }
    }

    @Test
    fun `prepareShareableMedia returns sanitized FileProvider URI when enabled and raw URI when disabled`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val lockboxDir = File(context.filesDir, "lockbox").apply { mkdirs() }
        val source = File(lockboxDir, "share_src_${System.nanoTime()}.jpg")
        try {
            createJpegWithSensitiveExif(source)
            val entity = ScreenshotEntity(
                id = 88L,
                contentUri = "content://media/external/images/media/88",
                displayName = "lockbox_photo.jpg",
                capturedAtMillis = 1_700_000_000_000L,
                ocrText = "",
                aiSummary = "",
                category = "Photos",
                tags = "",
                isLocked = true,
                lockboxPath = source.absolutePath
            )

            val cleanItem = ExifStripper.prepareShareableMedia(context, entity, stripExif = true)
            assertNotNull(cleanItem)
            assertTrue(cleanItem!!.isSanitized)
            assertEquals("content", cleanItem.uri.scheme)
            assertTrue(cleanItem.uri.toString().contains("shared_clean"))

            val rawItem = ExifStripper.prepareShareableMedia(context, entity, stripExif = false)
            assertNotNull(rawItem)
            assertFalse(rawItem!!.isSanitized)
            assertEquals("content", rawItem.uri.scheme)
            assertTrue(rawItem.uri.toString().contains("lockbox"))
        } finally {
            source.delete()
            ExifStripper.cleanupOldFiles(context, maxAgeMillis = 0L)
        }
    }

    @Test
    fun `cleanupOldFiles removes expired files in shared_clean directory`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cleanDir = ExifStripper.cleanCacheDir(context)
        val oldFile = File(cleanDir, "old_clean.jpg").apply {
            writeText("old")
            setLastModified(System.currentTimeMillis() - 2L * ExifStripper.DEFAULT_MAX_AGE_MILLIS)
        }
        val freshFile = File(cleanDir, "fresh_clean.jpg").apply {
            writeText("fresh")
            setLastModified(System.currentTimeMillis())
        }
        try {
            ExifStripper.cleanupOldFiles(context)
            assertFalse(oldFile.exists())
            assertTrue(freshFile.exists())
        } finally {
            oldFile.delete()
            freshFile.delete()
        }
    }
}
