/// <reference path="../pb_data/types.d.ts" />

// Applies the edit records from 1795600000_group_changes_reminders_profiles.js.
//
// Each handler checks the request first, without changing anything, then lets PocketBase run
// the access rule and save the record (e.next()), and only then applies the edit. A refused
// request changes nothing, and a resend of a saved record fails on its id before it is applied
// twice. Handlers run in isolated contexts, so each one is self-contained.

// FR-02: a new group needs a name of at most 40 characters, the same rule as the app's GroupName.
onRecordCreateRequest((e) => {
  const problem = require(`${__hooks}/rules.js`).groupNameProblem(e.record.getString("name"))
  if (problem) throw new BadRequestError(problem)
  e.record.set("name", e.record.getString("name").trim())
  e.next()
}, "groups")

onRecordCreateRequest((e) => {
  const change = e.record
  const kind = change.getString("kind")
  const member = change.getString("member")
  const text = change.getString("text").trim()

  let group
  try {
    group = e.app.findRecordById("groups", change.getString("group"))
  } catch (err) {
    throw new BadRequestError("No such group.")
  }
  if (kind === "name") {
    const problem = require(`${__hooks}/rules.js`).groupNameProblem(text)
    if (problem) throw new BadRequestError(problem)
  }
  if (kind === "jackpot") {
    const problem = require(`${__hooks}/rules.js`).jackpotChangeProblem(
      change.getInt("amount_ore"), group.getInt("jackpot_pot"),
    )
    if (problem) throw new BadRequestError(problem)
  }
  if ((kind === "add" || kind === "remove") && !member) {
    throw new BadRequestError("Say who to add or remove.")
  }
  if (kind === "remove" && member === group.getString("admin")) {
    throw new BadRequestError("The admin can't be removed from the group.")
  }
  if (kind === "delete") {
    const rules = require(`${__hooks}/rules.js`)
    const expenses = e.app.findRecordsByFilter(
      "expenses", "group = {:group} && deleted = false", "", 0, 0, { group: group.id },
    ).map((r) => ({
      id: r.id,
      payer: r.getString("payer"),
      amountOre: r.getInt("amount_ore"),
      participants: r.getStringSlice("participants"),
      shares: JSON.parse(r.getString("shares") || "null"),
    }))
    const payments = e.app.findRecordsByFilter(
      "payments", "group = {:group}", "", 0, 0, { group: group.id },
    ).map((r) => ({ expense: r.getString("expense"), from: r.getString("from") }))
    const pendingSpins = e.app.findRecordsByFilter(
      "spins", "group = {:group} && status = 'pending'", "", 0, 0, { group: group.id },
    ).length
    const problem = rules.deleteGroupProblem({
      members: group.getStringSlice("members"),
      expenses: expenses,
      payments: payments,
      potOre: group.getInt("jackpot_pot"),
      pendingSpins: pendingSpins,
    })
    if (problem) throw new BadRequestError(problem)
  }
  if (kind === "remove") {
    // FR-02-C: only at exactly 0 øre, worked out here from what the server has.
    const rules = require(`${__hooks}/rules.js`)
    const expenses = e.app.findRecordsByFilter(
      "expenses", "group = {:group} && deleted = false", "", 0, 0, { group: group.id },
    ).map((r) => ({
      id: r.id,
      payer: r.getString("payer"),
      amountOre: r.getInt("amount_ore"),
      participants: r.getStringSlice("participants"),
      shares: JSON.parse(r.getString("shares") || "null"),
    }))
    const payments = e.app.findRecordsByFilter(
      "payments", "group = {:group}", "", 0, 0, { group: group.id },
    ).map((r) => ({ expense: r.getString("expense"), from: r.getString("from") }))
    const problem = rules.removeMemberProblem(member, expenses, payments)
    if (problem) throw new BadRequestError(problem)
    // FR-07: an undecided spin could still make them pay, so it must be decided first.
    const spins = e.app.findRecordsByFilter(
      "spins", "group = {:group} && status = 'pending'", "", 0, 0, { group: group.id },
    )
    if (spins.some((sp) => sp.getStringSlice("participants").includes(member))) {
      throw new BadRequestError("They are on a spin that isn't decided yet.")
    }
    // FR-07: what they put in the jackpot is owed back when it is drawn.
    const pot = JSON.parse(group.getString("jackpot_shares") || "null") || {}
    if ((pot[member] || 0) > 0) {
      throw new BadRequestError("They have money in the jackpot. Draw it before removing them.")
    }
  }

  e.next()

  const members = group.getStringSlice("members")
  if (kind === "name") {
    group.set("name", text)
  } else if (kind === "description") {
    group.set("description", text)
  } else if (kind === "add") {
    if (!members.includes(member)) group.set("members", [...members, member])
  } else if (kind === "remove") {
    group.set("members", members.filter((id) => id !== member))
  } else if (kind === "jackpot") {
    group.set("jackpot_max", change.getInt("amount_ore"))
  } else if (kind === "delete") {
    group.set("deleted", true)
  }
  e.app.save(group)
  // FR-07-E: everyone left may already be ready for a full pot.
  if (kind === "remove" || kind === "jackpot") {
    require(`${__hooks}/jackpot.js`).drawIfReady(e.app, group.id)
  }
}, "group_changes")

onRecordCreateRequest((e) => {
  const reminder = e.record
  const to = reminder.getString("to")

  let group
  try {
    group = e.app.findRecordById("groups", reminder.getString("group"))
  } catch (err) {
    throw new BadRequestError("No such group.")
  }
  if (to === reminder.getString("from") || !group.getStringSlice("members").includes(to)) {
    throw new BadRequestError("You can only remind another member of the group.")
  }
  // FR-05-B: one reminder per debtor per group every 24 hours, from the same member.
  const rules = require(`${__hooks}/rules.js`)
  const last = e.app.findRecordsByFilter(
    "reminders",
    "group = {:group} && from = {:from} && to = {:to}",
    "-created",
    1,
    0,
    { group: group.id, from: reminder.getString("from"), to: to },
  )
  const lastMs = last.length > 0
    ? new Date(last[0].getString("created").replace(" ", "T")).getTime()
    : null
  const problem = rules.reminderProblem(lastMs, Date.now())
  if (problem) throw new BadRequestError(problem)

  e.next()
}, "reminders")

onRecordCreateRequest((e) => {
  const change = e.record
  const userId = change.getString("user")
  const name = change.getString("name").trim()
  const phone = change.getString("phone").trim()

  if (!e.auth || e.auth.id !== userId) {
    throw new ForbiddenError("You can only change your own profile.")
  }
  if (!name) {
    throw new BadRequestError("Your name can't be empty.")
  }
  if (phone) {
    let taken = null
    try {
      taken = e.app.findFirstRecordByFilter(
        "users",
        "phone = {:phone} && id != {:id}",
        { phone: phone, id: userId },
      )
    } catch (err) {
      // Nobody else has it.
    }
    if (taken) {
      throw new BadRequestError("Someone else already uses that phone number.")
    }
  }

  e.next()

  const user = e.app.findRecordById("users", userId)
  user.set("name", name)
  if (phone) user.set("phone", phone)
  e.app.save(user)
}, "profile_changes")

// expense_changes (1795700000): the creator edits or deletes a split expense nobody has paid.
onRecordCreateRequest((e) => {
  const rules = require(`${__hooks}/rules.js`)
  const change = e.record

  let expense
  try {
    expense = e.app.findRecordById("expenses", change.getString("expense"))
  } catch (err) {
    throw new BadRequestError("No such expense.")
  }
  if (expense.getString("group") !== change.getString("group")) {
    throw new BadRequestError("That expense is in another group.")
  }
  const group = e.app.findRecordById("groups", expense.getString("group"))
  const paid = e.app.findRecordsByFilter(
    "payments", "expense = {:id}", "", 1, 0, { id: expense.id },
  )
  // A JSON field reads back as its raw text.
  const shares = JSON.parse(change.getString("shares") || "null")
  const problem = rules.expenseChangeProblem({
    expense: { deleted: expense.getBool("deleted"), method: expense.getString("method") },
    paidCount: paid.length,
    members: group.getStringSlice("members"),
    change: {
      kind: change.getString("kind"),
      title: change.getString("title"),
      amountOre: change.getInt("amount_ore"),
      payer: change.getString("payer"),
      participants: change.getStringSlice("participants"),
      shares: shares,
    },
  })
  if (problem) throw new BadRequestError(problem)

  e.next()

  if (change.getString("kind") === "delete") {
    expense.set("deleted", true)
  } else {
    expense.set("title", change.getString("title").trim())
    expense.set("amount_ore", change.getInt("amount_ore"))
    expense.set("date", change.getString("date"))
    expense.set("payer", change.getString("payer"))
    expense.set("participants", change.getStringSlice("participants"))
    expense.set("shares", shares && Object.keys(shares).length > 0 ? shares : null)
  }
  e.app.save(expense)
}, "expense_changes")
