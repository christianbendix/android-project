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

/**
 * FR-02-C. [member]'s balance in a group in whole øre, as Ledger.balanceOre works it out in the
 * app: what others still owe them on expenses they paid, minus what they still owe. A share is
 * settled once its participant has paid that expense. [expenses]: { id, payer, amountOre,
 * participants, shares (øre per participant, or null/{} for an equal split) }, deleted ones left
 * out. [payments]: { expense, from }.
 */
function balanceOre(member, expenses, payments) {
  const paid = new Set(payments.map((p) => `${p.expense}/${p.from}`))
  const share = (e, id) => {
    const s = e.shares && Object.keys(e.shares).length > 0 ? e.shares : null
    return s ? s[id] || 0 : e.amountOre / e.participants.length
  }
  let total = 0
  for (const e of expenses) {
    const unpaid = (id) => !paid.has(`${e.id}/${id}`)
    if (e.payer === member) {
      for (const p of e.participants) if (p !== member && unpaid(p)) total += share(e, p)
    } else if (e.participants.includes(member) && unpaid(member)) {
      total -= share(e, member)
    }
  }
  return Math.round(total)
}

function removeMemberProblem(member, expenses, payments) {
  const ore = balanceOre(member, expenses, payments)
  if (ore === 0) return null
  return ore < 0
    ? "They still owe money in this group. Settle up before removing them."
    : "They are still owed money in this group. Settle up before removing them."
}

/**
 * FR-07. Why a spin request can't be made, or null. Shares are øre per participant (null or {}
 * for an equal split), as on an expense.
 */
function spinProblem({ creator, members, participants, amountOre, shares, title }) {
  if (!String(title || "").trim()) return "A spin needs a title."
  if (!Number.isInteger(amountOre) || amountOre <= 0) return "The amount must be more than 0."
  if (!participants || participants.length < 2) return "A spin needs at least two people."
  if (new Set(participants).size !== participants.length) return "Someone is on it twice."
  if (!participants.every((id) => members.includes(id))) {
    return "Everyone on a spin must be in the group."
  }
  if (!participants.includes(creator)) return "You must be on your own spin."
  const s = shares && Object.keys(shares).length > 0 ? shares : null
  if (s) {
    if (!participants.every((id) => Number.isInteger(s[id]) && s[id] >= 0)) {
      return "Give a share for everyone on the spin."
    }
    if (participants.reduce((a, id) => a + s[id], 0) !== amountOre) {
      return "The shares must add up to the amount."
    }
    if (participants.every((id) => s[id] === 0)) return "Someone must have a share."
  }
  return null
}

/** The wheel's segments: each participant's share under the chosen split (FR-07). */
function spinWeights(participants, shares) {
  const s = shares && Object.keys(shares).length > 0 ? shares : null
  return participants.map((id) => (s ? s[id] : 1))
}

/**
 * Weighted draw, the same as Wheel.pickIndex in the app. [u] is uniform in [0, 1). The first
 * index whose running total is above u * total wins, so a share of 0 can never be picked.
 */
function pickIndex(weights, u) {
  const total = weights.reduce((a, b) => a + b, 0)
  const r = u * total
  let acc = 0
  for (let i = 0; i < weights.length; i++) {
    acc += weights[i]
    if (r < acc) return i
  }
  for (let i = weights.length - 1; i >= 0; i--) if (weights[i] > 0) return i
  return 0
}

/** [digits] is a string of random decimal digits (crypto-secure, from the hook): u in [0, 1). */
function uniformFromDigits(digits) {
  return Number(digits) / Math.pow(10, digits.length)
}

/** A spin nobody fully agreed to within this long falls back to a normal split (FR-07). */
const SPIN_CONSENT_MS = 24 * 60 * 60 * 1000

/** FR-07-A: each paid share adds this much of itself to the jackpot. Same as JackpotRules. */
const JACKPOT_RATE_PERCENT = 10

/** The highest jackpot max, in øre (100,000 kr). */
const JACKPOT_MAX_ORE = 10000000

/**
 * FR-07-A. What a paid share of [paidOre] adds to a pot holding [potOre] of [maxOre]: 10% of
 * it, rounded to whole øre, never past the max. 0 when the jackpot is off.
 */
function jackpotContribution(paidOre, potOre, maxOre) {
  if (!(maxOre > 0) || !(paidOre > 0)) return 0
  const tenth = Math.round((paidOre * JACKPOT_RATE_PERCENT) / 100)
  return Math.max(0, Math.min(tenth, maxOre - potOre))
}

/** FR-07. Why the admin can't set the jackpot max to [maxOre] (0: off), or null. */
function jackpotChangeProblem(maxOre, potOre) {
  if (!Number.isInteger(maxOre) || maxOre < 0) return "The jackpot max must be 0 or more."
  if (maxOre > JACKPOT_MAX_ORE) return "The jackpot max is at most 100,000 kr."
  if (maxOre < potOre) {
    return maxOre === 0
      ? "The pot has money in it, so it can't be turned off until it is drawn."
      : "The pot already holds more than that."
  }
  return null
}

/**
 * FR-07-E. Why [user] can't say they are ready for the draw of [round], or null. The pot must
 * be full, and it must be the pot that is there now.
 */
function jackpotReadyProblem({ maxOre, potOre, members, user, round, currentRound, alreadyReady }) {
  if (!(maxOre > 0)) return "This group has no jackpot."
  if (!members.includes(user)) return "Only members of the group take part."
  if (round !== currentRound) return "That jackpot has already been drawn."
  if (potOre < maxOre) return "The jackpot isn't full yet."
  if (alreadyReady) return "You are already ready."
  return null
}

/**
 * Why the admin can't delete the group, or null. Every member must be at exactly 0 øre
 * ([balanceOre], from what the server has), the jackpot pot empty, and no spin waiting for
 * answers, since it could still make someone pay.
 */
function deleteGroupProblem({ members, expenses, payments, potOre, pendingSpins }) {
  if (members.some((m) => balanceOre(m, expenses, payments) !== 0)) {
    return "Everyone must be settled up before the group can be deleted."
  }
  if (potOre > 0) return "The jackpot has money in it. Draw it before deleting the group."
  if (pendingSpins > 0) return "A spin is waiting for answers. Let it finish first."
  return null
}

module.exports = {
  deleteGroupProblem,
  JACKPOT_RATE_PERCENT,
  JACKPOT_MAX_ORE,
  jackpotContribution,
  jackpotChangeProblem,
  jackpotReadyProblem,
  spinProblem,
  spinWeights,
  pickIndex,
  uniformFromDigits,
  SPIN_CONSENT_MS,
  balanceOre,
  removeMemberProblem,
  GROUP_NAME_MAX,
  groupNameProblem,
  expenseChangeProblem,
  REMINDER_WINDOW_MS,
  reminderProblem,
}
