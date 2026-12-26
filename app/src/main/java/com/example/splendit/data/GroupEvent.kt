package com.example.splendit.data

/**
 * Something another member did that the signed-in user should hear about (FR-05). Payments and
 * group edits are not news: they show in the group and on Activity, not as a notification.
 */
sealed interface GroupEvent {
    val groupId: String
    val groupName: String

    data class AddedToGroup(
        override val groupId: String,
        override val groupName: String,
        val by: String
    ) : GroupEvent

    data class NewExpense(
        override val groupId: String,
        override val groupName: String,
        val by: String,
        val title: String,
        /** My share, formatted, e.g. "150 kr". */
        val myShare: String
    ) : GroupEvent

    data class RemovedFromGroup(
        override val groupId: String,
        override val groupName: String,
        val by: String
    ) : GroupEvent

    /** An expense I'm on was edited, or deleted ([deleted]) by its creator. */
    data class ExpenseChanged(
        override val groupId: String,
        override val groupName: String,
        val by: String,
        val title: String,
        val deleted: Boolean
    ) : GroupEvent

    /** FR-07: the wheel picked who pays a spin I'm on. */
    data class WheelResult(
        override val groupId: String,
        override val groupName: String,
        /** "You", or the payer's first name. */
        val payer: String,
        val title: String,
        val amount: String
    ) : GroupEvent

    /** Someone asked me to pay what I owe them. */
    data class Reminder(
        override val groupId: String,
        override val groupName: String,
        val from: String,
        val amount: String
    ) : GroupEvent
}
