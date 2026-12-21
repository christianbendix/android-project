package com.example.splendit.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * Every row carries the [owner] (the signed-in user's id), so one account never sees another
 * account's cache or sends another account's writes.
 */

/** A record the server has confirmed, as JSON from `RecordJson.stored`. */
@Entity(tableName = "cached_records", primaryKeys = ["owner", "key"])
data class CachedRecord(
    val owner: String,
    /** `collection/id`. */
    val key: String,
    val json: String
)

@Entity(tableName = "cached_users", primaryKeys = ["owner", "id"])
data class CachedUser(
    val owner: String,
    val id: String,
    val name: String,
    val phone: String,
    val email: String
)

/** When the last full load from the server finished, for the offline banner. */
@Entity(tableName = "sync_meta")
data class SyncMeta(@PrimaryKey val owner: String, val lastSyncedAt: Long)

enum class OutboxStatus { PENDING, FAILED }

/**
 * A write that is saved on the phone but not yet confirmed by the server. [id] is the record's
 * client-chosen id, so the same write can never be queued twice and a resend can never create
 * a second copy on the server.
 */
@Entity(tableName = "outbox", indices = [Index("owner", "seq")])
data class OutboxEntry(
    @PrimaryKey val id: String,
    val owner: String,
    /** Send order: a payment must reach the server after its expense. */
    val seq: Long,
    val json: String,
    /** What the user is told when it gets through after failing, e.g. "Groceries · 840 kr". */
    val label: String,
    val status: OutboxStatus = OutboxStatus.PENDING,
    val attempts: Int = 0,
    /** Start of the 24 hours after which it is marked failed. */
    val firstAttemptAt: Long,
    val nextAttemptAt: Long,
    val lastError: String? = null
)
