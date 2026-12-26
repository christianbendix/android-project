package com.example.splendit.domain

/**
 * FR-05-B: I can remind a member to pay me at most once per group every 24 hours. Counted from
 * my last reminder to them that the server has or is still to get (not one it refused). The
 * server checks the same (`reminderProblem` in `backend/pb_hooks/rules.js`).
 */
object ReminderLimit {
    const val WINDOW_MILLIS = 24 * 60 * 60 * 1_000L

    fun allows(lastReminder: Long?, now: Long): Boolean =
        lastReminder == null || now - lastReminder >= WINDOW_MILLIS

    /** When the next reminder is allowed, or null if it is allowed now. */
    fun nextAllowedAt(lastReminder: Long?, now: Long): Long? =
        lastReminder?.plus(WINDOW_MILLIS)?.takeIf { !allows(lastReminder, now) }
}
