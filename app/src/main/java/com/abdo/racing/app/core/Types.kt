package com.abdo.racing.app.core

import java.util.Locale

/** UI language. Arabic is the default and the reference layout. */
enum class Language { AR, EN }

/** Speed unit shown in the HUD and car stats. Physics stays in m/s. */
enum class SpeedUnit {
    KPH, MPH;

    /** Convert meters/second to this unit's number. */
    fun fromMetersPerSecond(mps: Float): Float =
        if (this == KPH) mps * 3.6f else mps * 2.23694f

    fun label(): String = if (this == KPH) "كم/س" else "ميل/س"

    fun shortLabel(): String = if (this == KPH) "كم/س" else "mph"
}

/** Formatting helpers. Numbers are Latin digits in both languages on purpose:
 *  Arabic drivers read lap times and speeds as digits, and it keeps columns
 *  aligned in the HUD and the result table. */
object Fmt {
    /** Always a real time, including 0:00.00: a clock that has not started yet
     *  reads as zero, not as a placeholder that looks like a broken glyph. */
    fun time(ms: Long): String {
        if (ms < 0L) return "--:--.--"
        val totalCentis = ms / 10
        val minutes = totalCentis / 6000
        val seconds = (totalCentis / 100) % 60
        val centis = totalCentis % 100
        return String.format(Locale.US, "%d:%02d.%02d", minutes, seconds, centis)
    }

    fun shortTime(ms: Long): String {
        if (ms < 0L) return "--.--"
        val totalCentis = ms / 10
        val minutes = totalCentis / 6000
        val seconds = (totalCentis / 100) % 60
        val centis = totalCentis % 100
        return if (minutes > 0) String.format(Locale.US, "%d:%02d.%02d", minutes, seconds, centis)
        else String.format(Locale.US, "%d.%02d", seconds, centis)
    }

    fun int(value: Int): String = String.format(Locale.US, "%d", value)

    fun coins(value: Int): String = String.format(Locale.US, "%,d", value)

    fun oneDecimal(value: Float): String = String.format(Locale.US, "%.1f", value)

    fun percent(fraction: Float): String =
        String.format(Locale.US, "%d%%", (fraction.coerceIn(0f, 1f) * 100f).toInt())

    /** Left-to-right isolate: keeps a numeric string from being reordered
     *  inside an RTL line (times like 1:04.22). */
    fun ltr(text: String): String = "\u2066$text\u2069"
}
