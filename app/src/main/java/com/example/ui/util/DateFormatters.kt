package com.example.ui.util

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.SafeExpiryColor
import com.example.ui.theme.SoonExpiryColor
import com.example.ui.theme.UrgentExpiryColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

enum class ExpiryUrgency {
    EXPIRED,
    URGENT,   // <= 3 days
    SOON,     // 4..10 days
    UPCOMING  // > 10 days
}

data class CountdownBadge(
    val shortText: String,
    val detailedText: String,
    val urgency: ExpiryUrgency,
    val color: Color
)

object DateFormatters {

    private const val DAY_MS = 24L * 60 * 60 * 1000

    fun formatFullDate(millis: Long): String {
        return SimpleDateFormat("EEE, MMM d, yyyy", Locale.US).format(Date(millis))
    }

    fun formatShortDate(millis: Long): String {
        return SimpleDateFormat("MMM d, yyyy", Locale.US).format(Date(millis))
    }

    fun formatTimestamp(millis: Long): String {
        if (millis <= 0L) return "Never"
        return SimpleDateFormat("MMM d • h:mm a", Locale.US).format(Date(millis))
    }

    fun buildCountdown(expirationMillis: Long, nowMillis: Long = System.currentTimeMillis()): CountdownBadge {
        val diff = expirationMillis - nowMillis
        val days = ceil(diff.toDouble() / DAY_MS.toDouble()).toInt()

        return when {
            diff < 0L -> {
                val agoDays = maxOf(1, (abs(diff) / DAY_MS).toInt())
                CountdownBadge(
                    shortText = "Expired",
                    detailedText = if (agoDays == 1) "Expired yesterday" else "Expired ${agoDays}d ago",
                    urgency = ExpiryUrgency.EXPIRED,
                    color = UrgentExpiryColor
                )
            }
            days <= 0 -> {
                CountdownBadge(
                    shortText = "Today",
                    detailedText = "Due today",
                    urgency = ExpiryUrgency.URGENT,
                    color = UrgentExpiryColor
                )
            }
            days == 1 -> {
                CountdownBadge(
                    shortText = "Tomorrow",
                    detailedText = "Expires tomorrow",
                    urgency = ExpiryUrgency.URGENT,
                    color = UrgentExpiryColor
                )
            }
            days <= 3 -> {
                CountdownBadge(
                    shortText = "Expires in ${days}d",
                    detailedText = "Due in $days days",
                    urgency = ExpiryUrgency.URGENT,
                    color = UrgentExpiryColor
                )
            }
            days <= 10 -> {
                CountdownBadge(
                    shortText = "Expires in ${days}d",
                    detailedText = "Due in $days days",
                    urgency = ExpiryUrgency.SOON,
                    color = SoonExpiryColor
                )
            }
            else -> {
                CountdownBadge(
                    shortText = "In ${days}d",
                    detailedText = "Due in $days days",
                    urgency = ExpiryUrgency.UPCOMING,
                    color = SafeExpiryColor
                )
            }
        }
    }

    fun isExpiringSoon(expirationMillis: Long?, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (expirationMillis == null) return false
        val thirtyDaysMs = 30L * DAY_MS
        return expirationMillis <= nowMillis + thirtyDaysMs
    }

    fun formatDuration(durationMillis: Long): String {
        val totalSeconds = (durationMillis.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }
}
