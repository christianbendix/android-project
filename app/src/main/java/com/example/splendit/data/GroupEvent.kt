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

    /** FR-05-A: the admin changed a group I'm in: "Sofie renamed the group to “Lisbon”". */
    data class GroupChanged(
        override val groupId: String,
        override val groupName: String,
        val text: String
    ) : GroupEvent

    /** The admin deleted a group I was in; it is gone from the app. */
    data class GroupDeleted(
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

    /** FR-07: someone asks me to let the wheel pick who pays a bill I'm on. */
    data class SpinRequested(
        override val groupId: String,
        override val groupName: String,
        val by: String,
        val title: String,
        val amount: String
    ) : GroupEvent

    /**
     * FR-07: a spin I'm on became a normal split: [decliner] said no (null: not everyone agreed
     * within 24 hours). [payer] is its creator, "You" or a first name.
     */
    data class SpinFellBack(
        override val groupId: String,
        override val groupName: String,
        val title: String,
        val decliner: String?,
        val payer: String
    ) : GroupEvent

    /**
     * FR-07-E: the server drew the group's jackpot. Everyone in the group hears it, the winner
     * too; under the wheel switch, since the draw is a wheel.
     */
    data class JackpotWon(
        override val groupId: String,
        override val groupName: String,
        /** "You", or the winner's first name. */
        val winner: String,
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
