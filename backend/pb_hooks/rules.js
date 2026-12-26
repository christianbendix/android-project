// Rules shared by the hooks, kept free of PocketBase APIs so they can be tested with plain Node
// (backend/scripts/test_rules.mjs). Load with require(`${__hooks}/rules.js`) inside a handler:
// handlers run in isolated contexts and can't see top-level variables of the hook file.

/** FR-02. Same rule and limit as GroupName in the app; JS and Kotlin both count UTF-16 units. */
const GROUP_NAME_MAX = 40

function groupNameProblem(name) {
  const trimmed = String(name || "").trim()
  if (!trimmed) return "A group needs a name."
  if (trimmed.length > GROUP_NAME_MAX) {
    return `Group names are at most ${GROUP_NAME_MAX} characters.`
  }
  return null
}

/**
 * Why an expense_changes record can't be applied, or null. [expense] is the expense as stored,
 * [paidCount] how many payments it has, [members] the group's members. Shares are øre per
 * participant; none (null or {}) means an equal split.
 */
function expenseChangeProblem({ expense, paidCount, members, change }) {
  if (expense.deleted) return "That expense was deleted."
  if (expense.method !== "even") return "A spin's result can't be changed."
  if (paidCount > 0) return "Someone already paid their share, so it can't be changed."
  if (change.kind === "delete") return null
  if (change.kind !== "edit") return "Say whether to edit or delete it."

  if (!String(change.title || "").trim()) return "An expense needs a title."
  const amount = change.amountOre
  if (!Number.isInteger(amount) || amount <= 0) return "The amount must be more than 0."
  const participants = change.participants || []
  if (participants.length < 2) return "An expense is split between at least two people."
  if (new Set(participants).size !== participants.length) return "Someone is on it twice."
  if (!participants.every((id) => members.includes(id))) {
    return "Everyone on an expense must be in the group."
  }
  if (!members.includes(change.payer)) return "The payer must be in the group."
  const shares = change.shares
  if (shares && Object.keys(shares).length > 0) {
    const keys = Object.keys(shares)
    if (keys.length !== participants.length || !participants.every((id) => id in shares)) {
      return "Give a share for everyone on the expense."
    }
    const values = keys.map((k) => shares[k])
    if (!values.every((v) => Number.isInteger(v) && v >= 0)) {
      return "Shares are whole øre, 0 or more."
    }
    if (values.reduce((a, b) => a + b, 0) !== amount) return "The shares must add up to the amount."
  }
  return null
}

/** FR-05-B. Same window as ReminderLimit in the app. */
const REMINDER_WINDOW_MS = 24 * 60 * 60 * 1000

/**
 * Why a reminder can't be sent now, or null. [lastMs] is when the same member last reminded the
 * same debtor in the same group (epoch millis), or null if never.
 */
function reminderProblem(lastMs, nowMs) {
  if (lastMs === null || lastMs === undefined) return null
  if (nowMs - lastMs >= REMINDER_WINDOW_MS) return null
  return "You already reminded them in the last 24 hours."
}

module.exports = {
  GROUP_NAME_MAX,
  groupNameProblem,
  expenseChangeProblem,
  REMINDER_WINDOW_MS,
  reminderProblem,
}
