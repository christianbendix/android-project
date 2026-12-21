package com.example.splendit.ui

import com.example.splendit.data.SyncState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The offline banner's text, or null when online (no banner). */
fun offlineBanner(state: SyncState): String? {
    if (state.online) return null
    val synced = state.lastSyncedAt ?: return "Offline · showing saved data"
    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(synced))
    return "Offline · last synced $time"
}
