/// <reference path="../pb_data/types.d.ts" />

// FR-07: the server-backed wheel (collections from 1795900000_spins.js). The app only creates
// records; everything that decides a spin happens here, once, the same for everyone.

// A spin request: checked like an expense, and always starts pending.
onRecordCreateRequest((e) => {
  const rules = require(`${__hooks}/rules.js`)
  const spin = e.record
  let group
  try {
    group = e.app.findRecordById("groups", spin.getString("group"))
  } catch (err) {
    throw new BadRequestError("No such group.")
  }
  const problem = rules.spinProblem({
    creator: spin.getString("creator"),
    members: group.getStringSlice("members"),
    participants: spin.getStringSlice("participants"),
    amountOre: spin.getInt("amount_ore"),
    shares: JSON.parse(spin.getString("shares") || "null"),
    title: spin.getString("title"),
  })
  if (problem) throw new BadRequestError(problem)
  spin.set("title", spin.getString("title").trim())
  spin.set("status", "pending")
  e.next()
}, "spins")

// An answer: a decline falls back at once; the last accept draws.
onRecordCreateRequest((e) => {
  const answer = e.record
  const user = answer.getString("user")
  let spin
  try {
    spin = e.app.findRecordById("spins", answer.getString("spin"))
  } catch (err) {
    throw new BadRequestError("No such spin.")
  }
  if (!spin.getStringSlice("participants").includes(user) || user === spin.getString("creator")) {
    throw new BadRequestError("Only the others on a spin answer it.")
  }
  const earlier = e.app.findRecordsByFilter(
    "spin_responses", "spin = {:spin} && user = {:user}", "", 1, 0, { spin: spin.id, user: user },
  )
  if (earlier.length > 0) throw new BadRequestError("You already answered this spin.")

  e.next()

  // A late answer to a spin that is already decided is kept, and changes nothing.
  const outcome = require(`${__hooks}/spin_outcome.js`)
  spin = e.app.findRecordById("spins", spin.id)
  if (spin.getString("status") !== "pending") return
  if (!answer.getBool("accept")) {
    outcome.fallBack(e.app, spin, "declined", user)
    return
  }
  const agreed = e.app.findRecordsByFilter(
    "spin_responses", "spin = {:spin} && accept = true", "", 0, 0, { spin: spin.id },
  ).map((r) => r.getString("user"))
  agreed.push(spin.getString("creator"))
  if (spin.getStringSlice("participants").every((id) => agreed.includes(id))) {
    outcome.draw(e.app, spin)
  }
}, "spin_responses")

// No full consent within 24 hours: the normal split (FR-07). Checked every five minutes.
cronAdd("spin_timeouts", "*/5 * * * *", () => {
  require(`${__hooks}/spin_outcome.js`).expirePending($app, Date.now())
})

// The same sweep on demand, for superusers: `now` (epoch ms) lets a check run it as if later.
routerAdd("POST", "/api/splendit/spins/expire", (e) => {
  const now = Number(e.request.url.query().get("now")) || Date.now()
  const expired = require(`${__hooks}/spin_outcome.js`).expirePending(e.app, now)
  return e.json(200, { expired: expired })
}, $apis.requireSuperuserAuth())
