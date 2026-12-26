// The jackpot draw (FR-07-E), shared by jackpot.pb.js and changes.pb.js. Load with
// require(`${__hooks}/jackpot.js`) inside a handler. Uses PocketBase's API, unlike rules.js.

/**
 * Draws group [groupId]'s jackpot if it is full and every member is ready: one winner,
 * crypto-secure, everyone with the same chance. The win is an expense paid by the winner in
 * which each member owes what they put in; the pot then starts again. Runs in a transaction,
 * so two last answers at once can't draw twice. Returns the winner, or null.
 */
function drawIfReady(app, groupId) {
  const rules = require(`${__hooks}/rules.js`)
  let winner = null
  app.runInTransaction((tx) => {
    const group = tx.findRecordById("groups", groupId)
    const maxOre = group.getInt("jackpot_max")
    const potOre = group.getInt("jackpot_pot")
    if (maxOre <= 0 || potOre < maxOre) return
    const round = group.getInt("jackpot_round")
    const members = group.getStringSlice("members")
    const ready = tx.findRecordsByFilter(
      "jackpot_ready", "group = {:group} && round = {:round}", "", 0, 0,
      { group: groupId, round: round },
    ).map((r) => r.getString("user"))
    if (!members.every((id) => ready.includes(id))) return

    const shares = JSON.parse(group.getString("jackpot_shares") || "null") || {}
    const u = rules.uniformFromDigits($security.randomStringWithAlphabet(15, "0123456789"))
    winner = members[rules.pickIndex(members.map(() => 1), u)]
    const participants = members.concat(Object.keys(shares).filter((id) => !members.includes(id)))
    const owed = {}
    participants.forEach((id) => { owed[id] = shares[id] || 0 })

    const bill = new Record(tx.findCollectionByNameOrId("expenses"))
    bill.set("group", groupId)
    bill.set("creator", winner)
    bill.set("title", "Jackpot")
    bill.set("amount_ore", potOre)
    bill.set("payer", winner)
    bill.set("method", "jackpot")
    bill.set("date", new Date().toISOString().replace("T", " "))
    bill.set("participants", participants)
    bill.set("shares", owed)
    tx.save(bill)

    group.set("jackpot_pot", 0)
    group.set("jackpot_shares", {})
    group.set("jackpot_round", round + 1)
    tx.save(group)
  })
  return winner
}

module.exports = { drawIfReady }
