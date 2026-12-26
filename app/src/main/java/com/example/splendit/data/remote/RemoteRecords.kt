package com.example.splendit.data.remote

import java.security.SecureRandom
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Server records, one class per PocketBase collection (see `pb_migrations/`). Amounts are whole
 * øre so the server never stores floating point money. Times are epoch millis.
 */
sealed interface RemoteRecord {
    val id: String
    val collection: String
    val created: Long

    /** `collection/id`: unique across collections, used by the cache and the outbox. */
    val key: String get() = "$collection/$id"
}

data class UserRecord(val id: String, val name: String, val phone: String, val email: String = "")

/**
 * FR-07: a request to let the wheel pick who pays. The app creates it pending; the server sets
 * [status] ("pending", "drawn", "fallback"), [winner], [expense] (the spin's own id) and, for a
 * fallback, [reason] ("declined" or "timeout") and [decliner]. Shares are øre, null for equal.
 */
data class SpinRecord(
    override val id: String,
    val group: String,
    val creator: String,
    val title: String,
    val amountOre: Long,
    val date: Long,
    val participants: List<String>,
    val shares: Map<String, Long>?,
    val status: String = STATUS_PENDING,
    val winner: String = "",
    val expense: String = "",
    val reason: String = "",
    val decliner: String = "",
    override val created: Long
) : RemoteRecord {
    override val collection get() = SPINS

    companion object {
        const val STATUS_PENDING = "pending"
        const val STATUS_DRAWN = "drawn"
        const val STATUS_FALLBACK = "fallback"
        const val REASON_DECLINED = "declined"
    }
}

/** FR-07: a participant's yes or no to a spin. */
data class SpinResponseRecord(
    override val id: String,
    val group: String,
    val spin: String,
    val user: String,
    val accept: Boolean,
    override val created: Long
) : RemoteRecord {
    override val collection get() = SPIN_RESPONSES
}

/**
 * FR-01-B: a profile photo. Create-only like every write: a user's photo is their latest record.
 * [file] is the server's file name (empty until it has it); [localPath] is the copy in the app's
 * storage that the outbox uploads, kept so a queued photo survives the app being killed.
 */
data class ProfilePhotoRecord(
    override val id: String,
    val user: String,
    val file: String = "",
    val localPath: String = "",
    override val created: Long
) : RemoteRecord {
    override val collection get() = PROFILE_PHOTOS
}

/**
 * A group. The jackpot fields (FR-07) are set only by the server: [jackpotMaxOre] (0 = off),
 * the [jackpotPotOre] so far, what each member put in ([jackpotShares]), and which draw it is on
 * ([jackpotRound]).
 */
data class GroupRecord(
    override val id: String,
    val name: String,
    val description: String,
    val admin: String,
    val members: List<String>,
    override val created: Long,
    val jackpotMaxOre: Long = 0,
    val jackpotPotOre: Long = 0,
    val jackpotShares: Map<String, Long> = emptyMap(),
    val jackpotRound: Int = 0
) : RemoteRecord {
    override val collection get() = GROUPS
}

data class ExpenseRecord(
    override val id: String,
    val group: String,
    val creator: String,
    val title: String,
    val amountOre: Long,
    val payer: String,
    /** `even`, `wheel`, `card`, or `jackpot` (made only by the server's draw). */
    val method: String,
    val date: Long,
    val participants: List<String>,
    /** Øre per participant; null means an equal split. */
    val shares: Map<String, Long>?,
    override val created: Long,
    /** Deleted by its creator: kept for its history, left out of everything else. */
    val deleted: Boolean = false
) : RemoteRecord {
    override val collection get() = EXPENSES

    companion object {
        const val METHOD_JACKPOT = "jackpot"
    }
}

/**
 * The creator edits or deletes a split expense nobody has paid yet. The server applies it to
 * the expense (`pb_hooks/changes.pb.js`). An edit carries the whole expense as it should be.
 */
data class ExpenseChangeRecord(
    override val id: String,
    val group: String,
    val expense: String,
    val by: String,
    val kind: String,
    val title: String = "",
    val amountOre: Long = 0,
    val date: Long = 0,
    val payer: String = "",
    val participants: List<String> = emptyList(),
    val shares: Map<String, Long>? = null,
    override val created: Long
) : RemoteRecord {
    override val collection get() = EXPENSE_CHANGES

    companion object {
        const val KIND_EDIT = "edit"
        const val KIND_DELETE = "delete"
    }
}

data class PaymentRecord(
    override val id: String,
    val group: String,
    val expense: String,
    val from: String,
    val to: String,
    val amountOre: Long,
    override val created: Long
) : RemoteRecord {
    override val collection get() = PAYMENTS
}

data class MessageRecord(
    override val id: String,
    val group: String,
    val from: String,
    val text: String,
    override val created: Long
) : RemoteRecord {
    override val collection get() = MESSAGES
}

/**
 * One edit of a group by its admin. The server applies it to the group (`pb_hooks/changes.pb.js`)
 * and keeps it as the group's history. [kind] is one of the `KIND_` constants; [text] is the new
 * name or description, or the name of the [member] added or removed. [amountOre] is the new
 * jackpot max (0: off).
 */
data class GroupChangeRecord(
    override val id: String,
    val group: String,
    val by: String,
    val kind: String,
    val text: String = "",
    val member: String = "",
    override val created: Long,
    val amountOre: Long = 0
) : RemoteRecord {
    override val collection get() = GROUP_CHANGES

    companion object {
        const val KIND_NAME = "name"
        const val KIND_DESCRIPTION = "description"
        const val KIND_ADD = "add"
        const val KIND_REMOVE = "remove"
        const val KIND_JACKPOT = "jackpot"

        /** The admin deletes the group; the server checks everyone is settled up. */
        const val KIND_DELETE = "delete"
    }
}

/** FR-07-E: [user] is ready for the draw of [group]'s jackpot, round [round]. */
data class JackpotReadyRecord(
    override val id: String,
    val group: String,
    val user: String,
    val round: Int,
    override val created: Long
) : RemoteRecord {
    override val collection get() = JACKPOT_READY
}

/** [from] asks [to] to pay what they owe them in [group]. Only the two of them can read it. */
data class ReminderRecord(
    override val id: String,
    val group: String,
    val from: String,
    val to: String,
    val amountOre: Long,
    override val created: Long
) : RemoteRecord {
    override val collection get() = REMINDERS
}

/** The signed-in user's new name and phone. The server applies it to their user record. */
data class ProfileChangeRecord(
    override val id: String,
    val user: String,
    val name: String,
    val phone: String,
    override val created: Long
) : RemoteRecord {
    override val collection get() = PROFILE_CHANGES
}

const val USERS = "users"
const val GROUPS = "groups"
const val EXPENSES = "expenses"
const val PAYMENTS = "payments"
const val MESSAGES = "messages"
const val GROUP_CHANGES = "group_changes"
const val REMINDERS = "reminders"
const val PROFILE_CHANGES = "profile_changes"
const val EXPENSE_CHANGES = "expense_changes"
const val PROFILE_PHOTOS = "profile_photos"
const val SPINS = "spins"
const val SPIN_RESPONSES = "spin_responses"
const val JACKPOT_READY = "jackpot_ready"

/** Everything the signed-in user can read, as returned by a full reload. */
data class Snapshot(
    val groups: List<GroupRecord> = emptyList(),
    val expenses: List<ExpenseRecord> = emptyList(),
    val payments: List<PaymentRecord> = emptyList(),
    val messages: List<MessageRecord> = emptyList(),
    val users: List<UserRecord> = emptyList(),
    val groupChanges: List<GroupChangeRecord> = emptyList(),
    val reminders: List<ReminderRecord> = emptyList(),
    val profileChanges: List<ProfileChangeRecord> = emptyList(),
    val expenseChanges: List<ExpenseChangeRecord> = emptyList(),
    val profilePhotos: List<ProfilePhotoRecord> = emptyList(),
    val spins: List<SpinRecord> = emptyList(),
    val spinResponses: List<SpinResponseRecord> = emptyList(),
    val jackpotReady: List<JackpotReadyRecord> = emptyList()
) {
    val records: List<RemoteRecord>
        get() = groups + expenses + payments + messages + groupChanges + reminders +
            profileChanges + expenseChanges + profilePhotos + spins + spinResponses +
            jackpotReady
}

/** Converts between [RemoteRecord]s and PocketBase's JSON. */
object RecordJson {
    private val random = SecureRandom()
    private const val ID_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"

    /**
     * PocketBase ids are 15 characters of `[a-z0-9]`. The client picks the id before the first
     * attempt, so a retried create can't make a duplicate.
     */
    fun newId(): String = (1..15).map { ID_CHARS[random.nextInt(ID_CHARS.length)] }
        .joinToString("")

    fun user(json: JSONObject) = UserRecord(
        id = json.getString("id"),
        name = json.optString("name"),
        phone = json.optString("phone"),
        email = json.optString("email")
    )

    /** Parses a record from any of the group collections; null for anything else. */
    fun record(json: JSONObject): RemoteRecord? = when (json.optString("collectionName")) {
        GROUPS -> GroupRecord(
            id = json.getString("id"),
            name = json.optString("name"),
            description = json.optString("description"),
            admin = json.optString("admin"),
            members = json.optJSONArray("members").strings(),
            created = time(json.optString("created")),
            jackpotMaxOre = json.optLong("jackpot_max"),
            jackpotPotOre = json.optLong("jackpot_pot"),
            jackpotShares = json.optJSONObject("jackpot_shares")
                ?.let { o -> o.keys().asSequence().associateWith { o.optLong(it) } }
                .orEmpty(),
            jackpotRound = json.optInt("jackpot_round")
        )

        EXPENSES -> ExpenseRecord(
            id = json.getString("id"),
            group = json.optString("group"),
            creator = json.optString("creator"),
            title = json.optString("title"),
            amountOre = json.optLong("amount_ore"),
            payer = json.optString("payer"),
            method = json.optString("method"),
            date = time(json.optString("date")),
            participants = json.optJSONArray("participants").strings(),
            shares = shares(json),
            created = time(json.optString("created")),
            deleted = json.optBoolean("deleted")
        )

        EXPENSE_CHANGES -> ExpenseChangeRecord(
            id = json.getString("id"),
            group = json.optString("group"),
            expense = json.optString("expense"),
            by = json.optString("by"),
            kind = json.optString("kind"),
            title = json.optString("title"),
            amountOre = json.optLong("amount_ore"),
            date = time(json.optString("date")),
            payer = json.optString("payer"),
            participants = json.optJSONArray("participants").strings(),
            shares = shares(json),
            created = time(json.optString("created"))
        )

        PAYMENTS -> PaymentRecord(
            id = json.getString("id"),
            group = json.optString("group"),
            expense = json.optString("expense"),
            from = json.optString("from"),
            to = json.optString("to"),
            amountOre = json.optLong("amount_ore"),
            created = time(json.optString("created"))
        )

        MESSAGES -> MessageRecord(
            id = json.getString("id"),
            group = json.optString("group"),
            from = json.optString("from"),
            text = json.optString("text"),
            created = time(json.optString("created"))
        )

        GROUP_CHANGES -> GroupChangeRecord(
            id = json.getString("id"),
            group = json.optString("group"),
            by = json.optString("by"),
            kind = json.optString("kind"),
            text = json.optString("text"),
            member = json.optString("member"),
            created = time(json.optString("created")),
            amountOre = json.optLong("amount_ore")
        )

        JACKPOT_READY -> JackpotReadyRecord(
            id = json.getString("id"),
            group = json.optString("group"),
            user = json.optString("user"),
            round = json.optInt("round"),
            created = time(json.optString("created"))
        )

        REMINDERS -> ReminderRecord(
            id = json.getString("id"),
            group = json.optString("group"),
            from = json.optString("from"),
            to = json.optString("to"),
            amountOre = json.optLong("amount_ore"),
            created = time(json.optString("created"))
        )

        PROFILE_CHANGES -> ProfileChangeRecord(
            id = json.getString("id"),
            user = json.optString("user"),
            name = json.optString("name"),
            phone = json.optString("phone"),
            created = time(json.optString("created"))
        )

        SPINS -> SpinRecord(
            id = json.getString("id"),
            group = json.optString("group"),
            creator = json.optString("creator"),
            title = json.optString("title"),
            amountOre = json.optLong("amount_ore"),
            date = time(json.optString("date")),
            participants = json.optJSONArray("participants").strings(),
            shares = shares(json),
            status = json.optString("status").ifEmpty { SpinRecord.STATUS_PENDING },
            winner = json.optString("winner"),
            expense = json.optString("expense"),
            reason = json.optString("reason"),
            decliner = json.optString("decliner"),
            created = time(json.optString("created"))
        )

        SPIN_RESPONSES -> SpinResponseRecord(
            id = json.getString("id"),
            group = json.optString("group"),
            spin = json.optString("spin"),
            user = json.optString("user"),
            accept = json.optBoolean("accept"),
            created = time(json.optString("created"))
        )

        PROFILE_PHOTOS -> ProfilePhotoRecord(
            id = json.getString("id"),
            user = json.optString("user"),
            file = json.optString("photo"),
            localPath = json.optString("local_path"),
            created = time(json.optString("created"))
        )

        else -> null
    }

    /** The body for a create request. Server-set fields (`created`) are left out. */
    fun body(record: RemoteRecord): JSONObject = when (record) {
        is GroupRecord -> JSONObject()
            .put("id", record.id)
            .put("name", record.name)
            .put("description", record.description)
            .put("admin", record.admin)
            .put("members", JSONArray(record.members))
            // The server sets these (a new group starts with no jackpot); kept for the cache.
            .put("jackpot_max", record.jackpotMaxOre)
            .put("jackpot_pot", record.jackpotPotOre)
            .put("jackpot_shares", JSONObject(record.jackpotShares))
            .put("jackpot_round", record.jackpotRound)

        is ExpenseRecord -> JSONObject()
            .put("id", record.id)
            .put("group", record.group)
            .put("creator", record.creator)
            .put("title", record.title)
            .put("amount_ore", record.amountOre)
            .put("payer", record.payer)
            .put("method", record.method)
            .put("date", format(record.date))
            .put("participants", JSONArray(record.participants))
            .put("shares", record.shares?.let { JSONObject(it) } ?: JSONObject.NULL)
            .put("deleted", record.deleted)

        is ExpenseChangeRecord -> JSONObject()
            .put("id", record.id)
            .put("group", record.group)
            .put("expense", record.expense)
            .put("by", record.by)
            .put("kind", record.kind)
            .put("title", record.title)
            .put("amount_ore", record.amountOre)
            .put("date", if (record.date > 0) format(record.date) else "")
            .put("payer", record.payer)
            .put("participants", JSONArray(record.participants))
            .put("shares", record.shares?.let { JSONObject(it) } ?: JSONObject.NULL)

        is PaymentRecord -> JSONObject()
            .put("id", record.id)
            .put("group", record.group)
            .put("expense", record.expense)
            .put("from", record.from)
            .put("to", record.to)
            .put("amount_ore", record.amountOre)

        is MessageRecord -> JSONObject()
            .put("id", record.id)
            .put("group", record.group)
            .put("from", record.from)
            .put("text", record.text)

        is GroupChangeRecord -> JSONObject()
            .put("id", record.id)
            .put("group", record.group)
            .put("by", record.by)
            .put("kind", record.kind)
            .put("text", record.text)
            .put("member", record.member)
            .put("amount_ore", record.amountOre)

        is JackpotReadyRecord -> JSONObject()
            .put("id", record.id)
            .put("group", record.group)
            .put("user", record.user)
            .put("round", record.round)

        is ReminderRecord -> JSONObject()
            .put("id", record.id)
            .put("group", record.group)
            .put("from", record.from)
            .put("to", record.to)
            .put("amount_ore", record.amountOre)

        is ProfileChangeRecord -> JSONObject()
            .put("id", record.id)
            .put("user", record.user)
            .put("name", record.name)
            .put("phone", record.phone)

        is SpinRecord -> JSONObject()
            .put("id", record.id)
            .put("group", record.group)
            .put("creator", record.creator)
            .put("title", record.title)
            .put("amount_ore", record.amountOre)
            .put("date", if (record.date > 0) format(record.date) else "")
            .put("participants", JSONArray(record.participants))
            .put("shares", record.shares?.let { JSONObject(it) } ?: JSONObject.NULL)
            .put("status", record.status)
            .put("winner", record.winner)
            .put("expense", record.expense)
            .put("reason", record.reason)
            .put("decliner", record.decliner)

        is SpinResponseRecord -> JSONObject()
            .put("id", record.id)
            .put("group", record.group)
            .put("spin", record.spin)
            .put("user", record.user)
            .put("accept", record.accept)

        // Sent as multipart with the file (GroupRemote.create); this is the outbox's copy.
        is ProfilePhotoRecord -> JSONObject()
            .put("id", record.id)
            .put("user", record.user)
            .put("photo", record.file)
            .put("local_path", record.localPath)
    }

    /** Øre per participant; null (or `{}`) is an equal split. */
    private fun shares(json: JSONObject): Map<String, Long>? = json.optJSONObject("shares")
        ?.takeIf { it.length() > 0 }
        ?.let { s -> s.keys().asSequence().associateWith { s.optLong(it) } }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { getString(it) }

    // PocketBase writes dates as "2026-11-23 14:15:46.123Z", always UTC.
    private fun dateFormat(pattern: String) = SimpleDateFormat(pattern, Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    fun time(text: String): Long {
        if (text.isBlank()) return 0
        for (pattern in listOf("yyyy-MM-dd HH:mm:ss.SSS'Z'", "yyyy-MM-dd HH:mm:ss'Z'")) {
            try {
                return dateFormat(pattern).parse(text)?.time ?: continue
            } catch (e: ParseException) {
                continue
            }
        }
        return 0
    }

    fun format(millis: Long): String = dateFormat("yyyy-MM-dd HH:mm:ss.SSS'Z'").format(Date(millis))

    /**
     * The record as PocketBase would return it, for the phone's own copy (cache and outbox).
     * [record] reads it back unchanged.
     */
    fun stored(record: RemoteRecord): String = body(record)
        .put("collectionName", record.collection)
        .put("created", format(record.created))
        .toString()

    /** Reads back what [stored] wrote; null if it is not a group record (or is corrupt). */
    fun stored(text: String): RemoteRecord? = try {
        record(JSONObject(text))
    } catch (e: JSONException) {
        null
    }
}
