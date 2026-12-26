package com.example.splendit.domain

/**
 * FR-02: a group needs a name of at most [MAX_LENGTH] characters, after trimming. The server
 * checks the same rule (`backend/pb_hooks/changes.pb.js`), counting characters the same way.
 */
object GroupName {
    const val MAX_LENGTH = 40

    enum class Problem { MISSING, TOO_LONG }

    fun problem(name: String): Problem? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> Problem.MISSING
            trimmed.length > MAX_LENGTH -> Problem.TOO_LONG
            else -> null
        }
    }

    /** "12/40", for the counter under the field. */
    fun counter(name: String): String = "${name.trim().length}/$MAX_LENGTH"
}
