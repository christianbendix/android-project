package com.example.splendit.data.sync

/**
 * Tells the user that writes which had failed have now reached the server. Writes that get
 * through on the first attempt are not announced: their Pending chip just turns Synced.
 */
fun interface SyncNotifier {
    /** [labels] are the writes that got through in one run, e.g. "Groceries · 840 kr". */
    fun syncedAfterRetry(labels: List<String>)
}
