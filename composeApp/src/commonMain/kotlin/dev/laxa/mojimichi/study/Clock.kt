package dev.laxa.mojimichi.study

import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock as KClock
import kotlin.time.Instant

interface AppClock {
    fun now(): Long

    /** Start of the study day containing [at]: days roll over at 04:00 local time. */
    fun dayStart(at: Long = now()): Long

    /** Offset that makes `(millis - offset) / DAY` count study days. */
    fun dayOffset(): Long
}

class SystemClock(private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() }) : AppClock {
    override fun now(): Long = KClock.System.now().toEpochMilliseconds()

    override fun dayStart(at: Long): Long {
        val tz = zone()
        val shifted = Instant.fromEpochMilliseconds(at - ROLLOVER_MS)
        val date = shifted.toLocalDateTime(tz).date
        return date.atTime(LocalTime(ROLLOVER_HOUR, 0)).toInstant(tz).toEpochMilliseconds()
    }

    override fun dayOffset(): Long {
        val start = dayStart()
        return ((start % DAY) + DAY) % DAY
    }

    private companion object {
        const val ROLLOVER_HOUR = 4
        const val ROLLOVER_MS = ROLLOVER_HOUR * 3_600_000L
        const val DAY = 86_400_000L
    }
}
