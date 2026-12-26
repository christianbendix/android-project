package com.example.splendit.data

/** Something another member did that the signed-in user should hear about. */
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

    data class PaymentReceived(
        override val groupId: String,
        override val groupName: String,
        val from: String,
        val amount: String
    ) : GroupEvent

    /** The admin renamed the group, changed its description, or added or removed someone. */
    data class GroupChanged(
        override val groupId: String,
        override val groupName: String,
        /** e.g. "Sofie added Mads". */
        val text: String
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

    /** Someone asked me to pay what I owe them. */
    data class Reminder(
        override val groupId: String,
        override val groupName: String,
        val from: String,
        val amount: String
    ) : GroupEvent
}
