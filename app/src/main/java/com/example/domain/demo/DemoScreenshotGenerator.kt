package com.example.domain.demo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class GeneratedDemoScreenshot(
    val contentUri: String,
    val displayName: String,
    val capturedAtMillis: Long,
    val width: Int,
    val height: Int,
    val fallbackOcrText: String
)

class DemoScreenshotGenerator(private val context: Context) {

    suspend fun generateAll(): List<GeneratedDemoScreenshot> = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "demo_screenshots").apply { mkdirs() }
        val now = System.currentTimeMillis()

        listOf(
            createWifiCard(dir, now - 1L * 3600_000L),
            createParkingGarageCard(dir, now - 3L * 3600_000L),
            createStoreReceipt(dir, now - 6L * 3600_000L),
            createConcertTicket(dir, now - 14L * 3600_000L),
            createPastaRecipe(dir, now - 26L * 3600_000L),
            createTrackingConfirmation(dir, now - 38L * 3600_000L)
        )
    }

    fun clearDemoFiles() {
        val dir = File(context.filesDir, "demo_screenshots")
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    private fun createWifiCard(dir: File, capturedAt: Long): GeneratedDemoScreenshot {
        val w = 900
        val h = 1040
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        // Clean light card on subtle slate backdrop for crystal-clear OCR
        canvas.drawColor(Color.parseColor("#EEF4F8"))
        drawHeaderBanner(canvas, w, 210, "#0F766E", "#115E59", "GUEST WI-FI ACCESS", "Cedar Roast Coffeehouse")

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(RectF(56f, 250f, w - 56f, h - 72f), 36f, 36f, cardPaint)

        drawLabelAndValue(canvas, 108f, 350f, "NETWORK (SSID)", "CedarRoast_5G", "#0F172A")
        drawDivider(canvas, 108f, 445f, w - 108f)
        drawLabelAndValue(canvas, 108f, 520f, "PASSWORD", "VelvetEspresso#42", "#0F766E")
        drawDivider(canvas, 108f, 615f, w - 108f)
        drawLabelAndValue(canvas, 108f, 690f, "SECURITY", "WPA3-Personal", "#334155")
        drawDivider(canvas, 108f, 785f, w - 108f)
        drawLabelAndValue(canvas, 108f, 860f, "PORTAL URL", "https://cedarroast.local", "#2563EB")

        val file = savePng(dir, "demo_wifi_cedarroast.png", bitmap)
        val fallback = """
            GUEST WI-FI ACCESS
            Cedar Roast Coffeehouse
            Network: CedarRoast_5G
            Password: VelvetEspresso#42
            Security: WPA3-Personal
            Portal URL: https://cedarroast.local
        """.trimIndent()

        return GeneratedDemoScreenshot(
            contentUri = Uri.fromFile(file).toString(),
            displayName = "Screenshot_WiFi_CedarRoast.png",
            capturedAtMillis = capturedAt,
            width = w,
            height = h,
            fallbackOcrText = fallback
        )
    }

    private fun createParkingGarageCard(dir: File, capturedAt: Long): GeneratedDemoScreenshot {
        val w = 900
        val h = 920
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        canvas.drawColor(Color.parseColor("#E0F2FE"))
        drawHeaderBanner(canvas, w, 210, "#1D4ED8", "#1E3A8A", "METRO CENTER GARAGE", "Parking Reminder")

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2563EB") }
        canvas.drawRoundRect(RectF(64f, 255f, w - 64f, 470f), 32f, 32f, badgePaint)

        val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 92f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("P3 - BLUE", w / 2f, 385f, bigPaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DBEAFE")
            textSize = 36f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("LEVEL P3 • BLUE DECK", w / 2f, 440f, subPaint)

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(RectF(64f, 510f, w - 64f, h - 64f), 32f, 32f, cardPaint)

        drawLabelAndValue(canvas, 112f, 600f, "PARKING SPOT", "Row B • Spot 14", "#0F172A")
        drawDivider(canvas, 112f, 690f, w - 112f)
        drawLabelAndValue(canvas, 112f, 770f, "LANDMARK", "Near North Elevator • Entry 2:15 PM", "#334155")

        val file = savePng(dir, "demo_parking_p3_blue.png", bitmap)
        val fallback = """
            METRO CENTER GARAGE
            Parking Reminder
            Level P3 - Blue
            Row B Spot 14
            Near North Elevator Entry 2:15 PM
        """.trimIndent()

        return GeneratedDemoScreenshot(
            contentUri = Uri.fromFile(file).toString(),
            displayName = "Screenshot_Parking_P3_Blue.png",
            capturedAtMillis = capturedAt,
            width = w,
            height = h,
            fallbackOcrText = fallback
        )
    }

    private fun createStoreReceipt(dir: File, capturedAt: Long): GeneratedDemoScreenshot {
        val w = 900
        val h = 1360
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val returnDeadlineDate = formatFutureDate(daysFromNow = 4)
        canvas.drawColor(Color.parseColor("#F8FAFC"))

        val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(RectF(52f, 48f, w - 52f, h - 48f), 28f, 28f, paperPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("NORDCRAFT SUPPLY CO.", w / 2f, 150f, titlePaint)

        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334155")
            textSize = 32f
            typeface = Typeface.MONOSPACE
        }
        val boldMono = Paint(monoPaint).apply {
            color = Color.parseColor("#0F172A")
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }

        val centerMono = Paint(monoPaint).apply { textAlign = Paint.Align.CENTER }
        canvas.drawText("STORE RECEIPT • ORDER #NC-88412", w / 2f, 210f, centerMono)
        drawDivider(canvas, 100f, 255f, w - 100f)

        var y = 330f
        val items = listOf(
            "Trail Shell Jacket (M)" to "$119.00",
            "Merino Wool Beanie" to "$18.50",
            "Sales Tax (8.0%)" to "$11.00"
        )
        items.forEach { (item, price) ->
            canvas.drawText(item, 104f, y, monoPaint)
            val pricePaint = Paint(monoPaint).apply { textAlign = Paint.Align.RIGHT }
            canvas.drawText(price, w - 104f, y, pricePaint)
            y += 78f
        }

        drawDivider(canvas, 100f, y - 15f, w - 100f)
        y += 65f
        canvas.drawText("TOTAL PAID", 104f, y, boldMono)
        val totalRight = Paint(boldMono).apply {
            textAlign = Paint.Align.RIGHT
            textSize = 44f
        }
        canvas.drawText("$148.50", w - 104f, y, totalRight)

        // Highlighted 30-Day Return Policy box
        val alertPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FEF3C7") }
        canvas.drawRoundRect(RectF(96f, y + 70f, w - 96f, y + 320f), 24f, 24f, alertPaint)

        val alertTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#92400E")
            textSize = 38f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val alertBody = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#78350F")
            textSize = 33f
            typeface = Typeface.SANS_SERIF
        }
        canvas.drawText("30-DAY RETURN POLICY", 136f, y + 145f, alertTitle)
        canvas.drawText("Return by $returnDeadlineDate", 136f, y + 210f, alertTitle)
        canvas.drawText("Bring receipt for full refund", 136f, y + 270f, alertBody)

        drawBarcode(canvas, 180f, h - 220f, w - 360f, 110f)

        val file = savePng(dir, "demo_receipt_nordcraft.png", bitmap)
        val fallback = """
            NORDCRAFT SUPPLY CO.
            STORE RECEIPT ORDER #NC-88412
            Trail Shell Jacket $119.00
            Merino Wool Beanie $18.50
            TOTAL PAID $148.50
            30-DAY RETURN POLICY
            Return by $returnDeadlineDate
            Bring receipt for full refund
        """.trimIndent()

        return GeneratedDemoScreenshot(
            contentUri = Uri.fromFile(file).toString(),
            displayName = "Screenshot_Receipt_NordCraft.png",
            capturedAtMillis = capturedAt,
            width = w,
            height = h,
            fallbackOcrText = fallback
        )
    }

    private fun createConcertTicket(dir: File, capturedAt: Long): GeneratedDemoScreenshot {
        val w = 900
        val h = 1220
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val concertDate = formatFutureDate(daysFromNow = 8)
        canvas.drawColor(Color.parseColor("#F5F3FF"))
        drawHeaderBanner(canvas, w, 280, "#5B21B6", "#312E81", "CONCERT TICKET • ADMIT ONE", "THE MIDNIGHT — LIVE")

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(RectF(56f, 320f, w - 56f, h - 60f), 36f, 36f, cardPaint)

        drawLabelAndValue(canvas, 108f, 415f, "VENUE", "Fox Theater • Oakland", "#0F172A")
        drawDivider(canvas, 108f, 500f, w - 108f)
        drawLabelAndValue(canvas, 108f, 580f, "EVENT DATE", "$concertDate • Doors 7:00 PM", "#5B21B6")
        drawDivider(canvas, 108f, 665f, w - 108f)
        drawLabelAndValue(canvas, 108f, 745f, "SEATING", "Sec ORCH • Row G • Seat 12", "#0F172A")
        drawDivider(canvas, 108f, 830f, w - 108f)
        drawLabelAndValue(canvas, 108f, 910f, "CONFIRMATION CODE", "TKT-9042-FX", "#334155")

        drawBarcode(canvas, 150f, 980f, w - 300f, 125f)

        val file = savePng(dir, "demo_concert_ticket.png", bitmap)
        val fallback = """
            CONCERT TICKET ADMIT ONE
            THE MIDNIGHT LIVE
            Venue: Fox Theater Oakland
            Event Date: $concertDate Doors 7:00 PM
            Sec ORCH Row G Seat 12
            Confirmation Code: TKT-9042-FX
        """.trimIndent()

        return GeneratedDemoScreenshot(
            contentUri = Uri.fromFile(file).toString(),
            displayName = "Screenshot_Ticket_TheMidnight.png",
            capturedAtMillis = capturedAt,
            width = w,
            height = h,
            fallbackOcrText = fallback
        )
    }

    private fun createPastaRecipe(dir: File, capturedAt: Long): GeneratedDemoScreenshot {
        val w = 900
        val h = 1300
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        canvas.drawColor(Color.parseColor("#F0FDF4"))
        drawHeaderBanner(canvas, w, 240, "#15803D", "#166534", "WEEKNIIGHT RECIPE • 25 MIN", "Creamy Lemon Garlic Pasta")

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(RectF(56f, 280f, w - 56f, h - 60f), 36f, 36f, cardPaint)

        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#15803D")
            textSize = 36f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 34f
            typeface = Typeface.SANS_SERIF
        }

        canvas.drawText("INGREDIENTS (SERVES 4)", 104f, 365f, sectionPaint)
        val ingredients = listOf(
            "• 12 oz Spaghetti or Linguine",
            "• 2 Fresh Lemons (zest and juice)",
            "• 4 Cloves Garlic, finely minced",
            "• 1 cup Grated Parmesan Cheese",
            "• 3 tbsp Extra Virgin Olive Oil",
            "• Fresh Basil leaves & Black Pepper"
        )
        var y = 435f
        ingredients.forEach { line ->
            canvas.drawText(line, 104f, y, bodyPaint)
            y += 66f
        }

        drawDivider(canvas, 104f, y + 10f, w - 104f)
        y += 85f
        canvas.drawText("METHOD", 104f, y, sectionPaint)
        y += 65f
        val steps = listOf(
            "1. Boil pasta in salted water; save 1 cup.",
            "2. Saute garlic in olive oil for 60 sec.",
            "3. Toss pasta with lemon juice, zest,",
            "   parmesan, and pasta water until silky."
        )
        steps.forEach { line ->
            canvas.drawText(line, 104f, y, bodyPaint)
            y += 62f
        }

        val file = savePng(dir, "demo_recipe_lemon_pasta.png", bitmap)
        val fallback = """
            RECIPE 25 MIN
            Creamy Lemon Garlic Pasta
            Ingredients:
            12 oz Spaghetti
            2 Fresh Lemons zest and juice
            4 Cloves Garlic
            1 cup Parmesan Cheese
            3 tbsp Olive Oil
            Fresh Basil and Black Pepper
            Boil pasta, saute garlic, toss with lemon juice and parmesan.
        """.trimIndent()

        return GeneratedDemoScreenshot(
            contentUri = Uri.fromFile(file).toString(),
            displayName = "Screenshot_Recipe_LemonPasta.png",
            capturedAtMillis = capturedAt,
            width = w,
            height = h,
            fallbackOcrText = fallback
        )
    }

    private fun createTrackingConfirmation(dir: File, capturedAt: Long): GeneratedDemoScreenshot {
        val w = 900
        val h = 1080
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val deliveryDate = formatFutureDate(daysFromNow = 2)
        canvas.drawColor(Color.parseColor("#FFFBEB"))
        drawHeaderBanner(canvas, w, 220, "#B45309", "#92400E", "SWIFTPARCEL TRACKING", "Package On The Way")

        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(RectF(56f, 260f, w - 56f, h - 60f), 36f, 36f, cardPaint)

        drawLabelAndValue(canvas, 104f, 355f, "TRACKING NUMBER", "1Z999AA10123456784", "#0F172A")
        drawDivider(canvas, 104f, 445f, w - 104f)
        drawLabelAndValue(canvas, 104f, 530f, "EXPECTED DELIVERY", "$deliveryDate by 6:00 PM", "#B45309")
        drawDivider(canvas, 104f, 620f, w - 104f)
        drawLabelAndValue(canvas, 104f, 705f, "STATUS", "In Transit • Local Hub", "#15803D")
        drawDivider(canvas, 104f, 795f, w - 104f)
        drawLabelAndValue(canvas, 104f, 880f, "CARRIER SUPPORT", "(800) 555-0194", "#2563EB")

        val file = savePng(dir, "demo_tracking_package.png", bitmap)
        val fallback = """
            SWIFTPARCEL TRACKING
            Package On The Way
            Tracking Number: 1Z999AA10123456784
            Expected Delivery: $deliveryDate by 6:00 PM
            Status: In Transit Local Hub
            Carrier Support: (800) 555-0194
        """.trimIndent()

        return GeneratedDemoScreenshot(
            contentUri = Uri.fromFile(file).toString(),
            displayName = "Screenshot_Tracking_SwiftParcel.png",
            capturedAtMillis = capturedAt,
            width = w,
            height = h,
            fallbackOcrText = fallback
        )
    }

    private fun drawHeaderBanner(
        canvas: Canvas,
        width: Int,
        height: Int,
        startHex: String,
        endHex: String,
        kicker: String,
        title: String
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                Color.parseColor(startHex),
                Color.parseColor(endHex),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val kickerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            textSize = 30f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(kicker, 64f, height * 0.42f, kickerPaint)
        canvas.drawText(title, 64f, height * 0.78f, titlePaint)
    }

    private fun drawLabelAndValue(
        canvas: Canvas,
        x: Float,
        y: Float,
        label: String,
        value: String,
        valueHex: String
    ) {
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 27f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(valueHex)
            textSize = 42f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(label, x, y, labelPaint)
        canvas.drawText(value, x, y + 54f, valuePaint)
    }

    private fun drawDivider(canvas: Canvas, startX: Float, y: Float, endX: Float) {
        val paint = Paint().apply {
            color = Color.parseColor("#E2E8F0")
            strokeWidth = 3f
        }
        canvas.drawLine(startX, y, endX, y, paint)
    }

    private fun drawBarcode(canvas: Canvas, left: Float, top: Float, width: Float, height: Float) {
        val paint = Paint().apply { color = Color.parseColor("#0F172A") }
        val pattern = intArrayOf(3, 1, 2, 1, 4, 2, 1, 3, 2, 1, 1, 4, 2, 3, 1, 2, 3, 1, 4, 2, 1, 2, 3, 1)
        val unit = width / pattern.sum().toFloat()
        var x = left
        pattern.forEachIndexed { idx, wUnits ->
            val barW = wUnits * unit
            if (idx % 2 == 0) {
                canvas.drawRect(x, top, x + barW, top + height, paint)
            }
            x += barW
        }
    }

    private fun formatFutureDate(daysFromNow: Int): String {
        val cal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, daysFromNow)
        }
        return SimpleDateFormat("MMM d, yyyy", Locale.US).format(cal.time)
    }

    private fun savePng(dir: File, name: String, bitmap: Bitmap): File {
        val file = File(dir, name)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bitmap.recycle()
        return file
    }
}
