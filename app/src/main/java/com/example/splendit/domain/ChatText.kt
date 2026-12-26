package com.example.splendit.domain

/** A chat message's text, as the server takes it (`messages.text`: required, at most 2000). */
object ChatText {
    const val MAX_LENGTH = 2000

    /** [text] trimmed, or null when there is nothing to send or it is too long. */
    fun clean(text: String): String? = text.trim().takeIf {
        it.isNotEmpty() &&
            it.length <= MAX_LENGTH
    }
}
