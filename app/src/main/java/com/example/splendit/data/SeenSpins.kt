package com.example.splendit.data

import android.content.Context

/**
 * FR-07: the spins this phone has played, so a drawn spin plays by itself the first time the
 * group is opened and only on request after that. Kept on the phone: it is not shared data.
 */
interface SeenSpins {
    fun seen(spinId: String): Boolean
    fun markSeen(spinIds: Collection<String>)
}

/** For unit tests and previews; also what a phone starts with until the first spin. */
class InMemorySeenSpins : SeenSpins {
    private val ids = mutableSetOf<String>()

    @Synchronized override fun seen(spinId: String) = spinId in ids

    @Synchronized override fun markSeen(spinIds: Collection<String>) {
        ids += spinIds
    }
}

class PreferencesSeenSpins(context: Context) : SeenSpins {
    private val prefs = context.getSharedPreferences("seen_spins", Context.MODE_PRIVATE)

    override fun seen(spinId: String) = prefs.contains(spinId)

    override fun markSeen(spinIds: Collection<String>) {
        val edit = prefs.edit()
        spinIds.forEach { edit.putBoolean(it, true) }
        edit.apply()
    }
}
