// How a spin ends (FR-07), shared by the hooks in spins.pb.js. Load with
// require(`${__hooks}/spin_outcome.js`) inside a handler. Uses PocketBase's API, unlike rules.js.

/** The spin's bill as an expense with the spin's id, paid by [payer]; once only. */
function expenseFrom(app, spin, method, payer) {
  try {
    app.findRecordById("expenses", spin.id)
    return
  } catch (err) {
    // Not there yet: create it.
  }
  const shares = JSON.parse(spin.getString("shares") || "null")
  const expense = new Record(app.findCollectionByNameOrId("expenses"))
  expense.set("id", spin.id)
  expense.set("group", spin.getString("group"))
  expense.set("creator", spin.getString("creator"))
  expense.set("title", spin.getString("title"))
  expense.set("amount_ore", spin.getInt("amount_ore"))
  expense.set("payer", payer)
  expense.set("method", method)
  expense.set("date", spin.getString("date"))
  expense.set("participants", spin.getStringSlice("participants"))
  expense.set("shares", shares && Object.keys(shares).length > 0 ? shares : null)
  app.save(expense)
}

/** Everyone agreed: the one draw, crypto-secure and weighted by the shares, stored for good. */
function draw(app, spin) {
  if (spin.getString("status") !== "pending") return
  const rules = require(`${__hooks}/rules.js`)
  const participants = spin.getStringSlice("participants")
  const shares = JSON.parse(spin.getString("shares") || "null")
  const u = rules.uniformFromDigits($security.randomStringWithAlphabet(15, "0123456789"))
  const winner = participants[rules.pickIndex(rules.spinWeights(participants, shares), u)]
  expenseFrom(app, spin, "wheel", winner)
  spin.set("status", "drawn")
  spin.set("winner", winner)
  spin.set("expense", spin.id)
  app.save(spin)
}

/** No spin after all: the normal split, paid by the spin's creator. */
function fallBack(app, spin, reason, decliner) {
  if (spin.getString("status") !== "pending") return
  expenseFrom(app, spin, "even", spin.getString("creator"))
  spin.set("status", "fallback")
  spin.set("reason", reason)
  spin.set("decliner", decliner || "")
  spin.set("expense", spin.id)
  app.save(spin)
}

/** Falls back every spin still pending 24 hours after it was asked for; how many it did. */
function expirePending(app, nowMs) {
  const rules = require(`${__hooks}/rules.js`)
  const cutoff = new Date(nowMs - rules.SPIN_CONSENT_MS).toISOString().replace("T", " ")
  const due = app.findRecordsByFilter(
    "spins", "status = 'pending' && created <= {:cutoff}", "created", 0, 0, { cutoff: cutoff },
  )
  due.forEach((spin) => fallBack(app, spin, "timeout", ""))
  return due.length
}

module.exports = { draw, fallBack, expirePending }
