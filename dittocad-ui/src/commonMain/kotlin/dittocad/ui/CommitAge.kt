package dittocad.ui

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** When a commit was made, on the clock of the place it was made in, and how long before the time it was asked. */
internal class CommitAge(private val since: Duration, private val daysBack: Int, private val date: String, private val time: String) {
    /** How long ago it was, or its day once that is more than a week. */
    fun told(): String = when {
        daysBack > DAYS_IN_WEEK -> date
        daysBack > 1 -> Language.spoken.gitDaysAgo(daysBack)
        daysBack == 1 -> Language.spoken.gitYesterday()
        since < 1.minutes -> Language.spoken.gitJustNow()
        since < 1.hours -> Language.spoken.gitMinutesAgo(since.inWholeMinutes.toInt())
        else -> Language.spoken.gitHoursAgo(since.inWholeHours.toInt())
    }

    /** Its day and the time of it. */
    fun toldWithTime(): String = Language.spoken.gitDayAndTime(
        when (daysBack) {
            0 -> Language.spoken.gitToday()
            1 -> Language.spoken.gitYesterday()
            else -> date
        },
        time,
    )

    companion object {
        /** The age at [now] of a commit made at [iso], an ISO 8601 time with its offset. */
        fun of(iso: String, now: Instant): CommitAge {
            val (date, clock) = iso.substringBefore('T') to iso.substringAfter('T', "").take(CLOCK_LENGTH)
            val made = Instant.parseOrNull(iso) ?: return CommitAge(Duration.INFINITE, Int.MAX_VALUE, date, clock)
            val offset = Instant.parse("${iso.take(LOCAL_LENGTH)}Z") - made
            val back = dayOf(now + offset) - dayOf(made + offset)
            return CommitAge(now - made, back.coerceAtLeast(0).toInt(), date, clock)
        }

        private fun dayOf(local: Instant): Long = local.epochSeconds.floorDiv(1.days.inWholeSeconds)

        private const val CLOCK_LENGTH = "18:52".length
        private const val LOCAL_LENGTH = "2026-12-28T18:52:00".length
        private const val DAYS_IN_WEEK = 7
    }
}
