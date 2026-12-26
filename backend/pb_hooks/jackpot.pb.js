/// <reference path="../pb_data/types.d.ts" />

// FR-07 jackpot (collections and fields from 1796000000_jackpot.js). The app only creates
// records; the pot, who put what in and the draw are all worked out here.

// A new group starts with no jackpot, whatever the request says.
onRecordCreateRequest((e) => {
  e.record.set("jackpot_max", 0)
  e.record.set("jackpot_pot", 0)
  e.record.set("jackpot_shares", {})
  e.record.set("jackpot_round", 0)
  e.next()
}, "groups")

// Only the draw makes a jackpot bill.
onRecordCreateRequest((e) => {
  if (e.record.getString("method") === "jackpot") {
    throw new BadRequestError("Only the jackpot draw makes a jackpot bill.")
  }
  e.next()
}, "expenses")

// FR-07-A: each paid share adds 10% to the pot until it is full. Paying back a jackpot win
// adds nothing.
onRecordCreateRequest((e) => {
  e.next()

  const rules = require(`${__hooks}/rules.js`)
  const payment = e.record
  const expense = e.app.findRecordById("expenses", payment.getString("expense"))
  if (expense.getString("method") === "jackpot") return
  const group = e.app.findRecordById("groups", payment.getString("group"))
  const potOre = group.getInt("jackpot_pot")
  const add = rules.jackpotContribution(
    payment.getInt("amount_ore"), potOre, group.getInt("jackpot_max"),
  )
  if (add <= 0) return
  const from = payment.getString("from")
  const shares = JSON.parse(group.getString("jackpot_shares") || "null") || {}
  shares[from] = (shares[from] || 0) + add
  group.set("jackpot_pot", potOre + add)
  group.set("jackpot_shares", shares)
  e.app.save(group)
}, "payments")

// FR-07-E: a member is ready for the draw; the last one makes it happen.
onRecordCreateRequest((e) => {
  const rules = require(`${__hooks}/rules.js`)
  const ready = e.record
  let group
  try {
    group = e.app.findRecordById("groups", ready.getString("group"))
  } catch (err) {
    throw new BadRequestError("No such group.")
  }
  const user = ready.getString("user")
  const round = ready.getInt("round")
  const earlier = e.app.findRecordsByFilter(
    "jackpot_ready", "group = {:group} && user = {:user} && round = {:round}", "", 1, 0,
    { group: group.id, user: user, round: round },
  )
  const problem = rules.jackpotReadyProblem({
    maxOre: group.getInt("jackpot_max"),
    potOre: group.getInt("jackpot_pot"),
    members: group.getStringSlice("members"),
    user: user,
    round: round,
    currentRound: group.getInt("jackpot_round"),
    alreadyReady: earlier.length > 0,
  })
  if (problem) throw new BadRequestError(problem)

  e.next()

  require(`${__hooks}/jackpot.js`).drawIfReady(e.app, group.id)
}, "jackpot_ready")
