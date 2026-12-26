// Unit tests for backend/pb_hooks/rules.js, with plain Node (no PocketBase needed):
//
//     node backend/scripts/test_rules.mjs
import assert from "node:assert/strict"
import crypto from "node:crypto"
import { createRequire } from "node:module"
import test from "node:test"

const require = createRequire(import.meta.url)
const rules = require("../pb_hooks/rules.js")

test("group names: required, trimmed, at most 40 characters", () => {
  assert.equal(rules.GROUP_NAME_MAX, 40)
  assert.match(rules.groupNameProblem(""), /needs a name/)
  assert.match(rules.groupNameProblem("   "), /needs a name/)
  assert.match(rules.groupNameProblem(null), /needs a name/)
  assert.equal(rules.groupNameProblem("x".repeat(40)), null)
  assert.equal(rules.groupNameProblem("  " + "x".repeat(40) + "  "), null)
  assert.match(rules.groupNameProblem("x".repeat(41)), /at most 40/)
})

test("expense changes: only a split expense nobody has paid, and a valid edit", () => {
  const members = ["a", "b", "c"]
  const expense = { deleted: false, method: "even" }
  const edit = {
    kind: "edit", title: "Pizza", amountOre: 30000, payer: "a",
    participants: ["a", "b"], shares: null,
  }
  const problem = (overrides) => rules.expenseChangeProblem({
    expense, paidCount: 0, members, change: { ...edit, ...overrides }, ...overrides.$,
  })
  assert.equal(problem({}), null)
  assert.equal(problem({ kind: "delete" }), null)
  assert.equal(problem({ shares: { a: 10000, b: 20000 } }), null)

  assert.match(problem({ $: { expense: { ...expense, method: "wheel" } } }), /spin/)
  assert.match(problem({ $: { expense: { ...expense, deleted: true } } }), /deleted/)
  assert.match(problem({ $: { paidCount: 1 } }), /already paid/)
  assert.match(problem({ kind: "delete", $: { paidCount: 1 } }), /already paid/)
  assert.match(problem({ title: "  " }), /title/)
  assert.match(problem({ amountOre: 0 }), /more than 0/)
  assert.match(problem({ amountOre: 12.5 }), /more than 0/)
  assert.match(problem({ participants: ["a"] }), /at least two/)
  assert.match(problem({ participants: ["a", "z"] }), /in the group/)
  assert.match(problem({ payer: "z" }), /payer/)
  assert.match(problem({ shares: { a: 10000 } }), /everyone/)
  assert.match(problem({ shares: { a: 10000, b: 10000 } }), /add up/)
  assert.match(problem({ shares: { a: -1, b: 30001 } }), /0 or more/)
})

test("reminders: once per debtor every 24 hours", () => {
  const hour = 60 * 60 * 1000
  const sent = Date.UTC(2026, 11, 26, 9, 0)
  assert.equal(rules.REMINDER_WINDOW_MS, 24 * hour)
  assert.equal(rules.reminderProblem(null, sent), null)
  assert.match(rules.reminderProblem(sent, sent), /24 hours/)
  assert.match(rules.reminderProblem(sent, sent + 24 * hour - 1), /24 hours/)
  assert.equal(rules.reminderProblem(sent, sent + 24 * hour), null)
})

// The same group as LedgerTest.balanceOre_matchesTheServer in the app.
test("balances in øre, and removing only at exactly 0", () => {
  const expenses = [
    // Peter paid 100 kr for three: 33.33 each, rounding left to the balance.
    { id: "e1", payer: "peter", amountOre: 10000, participants: ["peter", "sofie", "mads"] },
    // Sofie paid 90 kr: Peter 30, Sofie 60, Mads not on it.
    {
      id: "e2", payer: "sofie", amountOre: 9000, participants: ["peter", "sofie"],
      shares: { peter: 3000, sofie: 6000 },
    },
    // Mads paid 50 kr for himself and Emil; Emil has paid.
    { id: "e3", payer: "mads", amountOre: 5000, participants: ["mads", "emil"], shares: {} },
  ]
  const payments = [{ expense: "e3", from: "emil" }]

  assert.equal(rules.balanceOre("peter", expenses, payments), 6667 - 3000)
  assert.equal(rules.balanceOre("sofie", expenses, payments), 3000 - 3333)
  assert.equal(rules.balanceOre("mads", expenses, payments), -3333)
  assert.equal(rules.balanceOre("emil", expenses, payments), 0)
  assert.equal(rules.removeMemberProblem("emil", expenses, payments), null)
  assert.match(rules.removeMemberProblem("mads", expenses, payments), /still owe/)
  assert.match(rules.removeMemberProblem("peter", expenses, payments), /still owed/)

  // Mads pays Peter: he is at 0 and can go.
  const settled = [...payments, { expense: "e1", from: "mads" }]
  assert.equal(rules.balanceOre("mads", expenses, settled), 0)
  assert.equal(rules.removeMemberProblem("mads", expenses, settled), null)
})

test("spins: a valid request, and what is refused", () => {
  const ok = {
    creator: "a", members: ["a", "b", "c"], participants: ["a", "b"], amountOre: 40000,
    shares: null, title: "Dinner",
  }
  const problem = (o) => rules.spinProblem({ ...ok, ...o })
  assert.equal(problem({}), null)
  assert.equal(problem({ shares: { a: 10000, b: 30000 } }), null)
  assert.match(problem({ title: " " }), /title/)
  assert.match(problem({ amountOre: 0 }), /more than 0/)
  assert.match(problem({ participants: ["a"] }), /two/)
  assert.match(problem({ participants: ["a", "z"] }), /in the group/)
  assert.match(problem({ participants: ["b", "c"] }), /your own/)
  assert.match(problem({ shares: { a: 10000, b: 10000 } }), /add up/)
  assert.match(problem({ shares: { a: 40000 } }), /everyone/)
})

test("the wheel: segments are the shares, and a share of 0 is never drawn", () => {
  assert.deepEqual(rules.spinWeights(["a", "b"], null), [1, 1])
  assert.deepEqual(rules.spinWeights(["a", "b"], {}), [1, 1])
  assert.deepEqual(rules.spinWeights(["a", "b"], { a: 100, b: 300 }), [100, 300])
  assert.equal(rules.pickIndex([0, 1, 1], 0), 1)
  assert.equal(rules.pickIndex([1, 0, 1], 0.5), 2)
  assert.equal(rules.pickIndex([1, 2, 1], 0.99), 2)
  assert.equal(rules.uniformFromDigits("500000000000000"), 0.5)
  assert.equal(rules.uniformFromDigits("000000000000000"), 0)
})

// NFR-06: the draw is fair. Same check as WheelTest in the app: 10,000 draws, each person's
// share of wins within 2 percentage points of their share of the bill.
for (const [name, weights] of [["equal", [1, 1, 1, 1]], ["uneven", [10000, 20000, 30000, 40000]]]) {
  test(`10,000 secure draws match the shares (${name})`, () => {
    const wins = weights.map(() => 0)
    const draws = 10000
    for (let i = 0; i < draws; i++) {
      // As the hook does: 15 crypto-random digits.
      let digits = ""
      for (let d = 0; d < 15; d++) digits += crypto.randomInt(10)
      wins[rules.pickIndex(weights, rules.uniformFromDigits(digits))]++
    }
    const total = weights.reduce((a, b) => a + b, 0)
    weights.forEach((w, i) => {
      const off = Math.abs(wins[i] / draws - w / total)
      assert.ok(off < 0.02, `segment ${i}: ${wins[i]} wins, ${(off * 100).toFixed(2)} pp off`)
    })
  })
}

test("jackpot contribution: 10% of a paid share, rounded, never past the max", () => {
  assert.equal(rules.JACKPOT_RATE_PERCENT, 10)
  assert.equal(rules.jackpotContribution(15000, 0, 50000), 1500)
  assert.equal(rules.jackpotContribution(15005, 0, 50000), 1501, "half an øre rounds up")
  assert.equal(rules.jackpotContribution(15004, 0, 50000), 1500)
  assert.equal(rules.jackpotContribution(15000, 49000, 50000), 1000, "only up to the max")
  assert.equal(rules.jackpotContribution(15000, 50000, 50000), 0, "a full pot takes nothing")
  assert.equal(rules.jackpotContribution(15000, 0, 0), 0, "no jackpot")
  assert.equal(rules.jackpotContribution(0, 0, 50000), 0)
})

test("jackpot max: 0 or more, at most 100,000 kr, never below the pot", () => {
  assert.equal(rules.jackpotChangeProblem(50000, 0), null)
  assert.equal(rules.jackpotChangeProblem(0, 0), null, "turned off while empty")
  assert.equal(rules.jackpotChangeProblem(30000, 30000), null, "fills the pot at once")
  assert.equal(rules.jackpotChangeProblem(rules.JACKPOT_MAX_ORE, 0), null)
  assert.match(rules.jackpotChangeProblem(rules.JACKPOT_MAX_ORE + 1, 0), /at most/)
  assert.match(rules.jackpotChangeProblem(-1, 0), /0 or more/)
  assert.match(rules.jackpotChangeProblem(12.5, 0), /0 or more/)
  assert.match(rules.jackpotChangeProblem(0, 100), /drawn/)
  assert.match(rules.jackpotChangeProblem(5000, 6000), /more than that/)
})

test("jackpot ready: a member, for the full pot that is there now, once", () => {
  const ok = {
    maxOre: 50000, potOre: 50000, members: ["a", "b"], user: "a",
    round: 2, currentRound: 2, alreadyReady: false,
  }
  const problem = (overrides) => rules.jackpotReadyProblem({ ...ok, ...overrides })
  assert.equal(problem({}), null)
  assert.match(problem({ maxOre: 0 }), /no jackpot/)
  assert.match(problem({ user: "z" }), /members/)
  assert.match(problem({ round: 1 }), /already been drawn/)
  assert.match(problem({ potOre: 49999 }), /isn't full/)
  assert.match(problem({ alreadyReady: true }), /already ready/)
})

test("jackpot draw: an equal chance for every member (FR-07-E)", () => {
  const members = ["a", "b", "c", "d"]
  const wins = new Array(members.length).fill(0)
  const n = 10000
  for (let i = 0; i < n; i++) {
    const digits = Array.from(crypto.randomBytes(15), (b) => b % 10).join("")
    wins[rules.pickIndex(members.map(() => 1), rules.uniformFromDigits(digits))]++
  }
  for (const w of wins) assert.ok(Math.abs(w / n - 0.25) < 0.02, `share ${w / n}`)
})

test("delete group: only when everyone is at 0, the pot is empty and no spin waits", () => {
  const bill = { id: "e1", payer: "a", amountOre: 1000, participants: ["a", "b"], shares: null }
  const ok = { members: ["a", "b"], expenses: [bill], payments: [{ expense: "e1", from: "b" }],
    potOre: 0, pendingSpins: 0 }
  const problem = (overrides) => rules.deleteGroupProblem({ ...ok, ...overrides })
  assert.equal(problem({}), null)
  assert.equal(problem({ expenses: [], payments: [] }), null, "a group with no bills")
  assert.match(problem({ payments: [] }), /settled up/)
  assert.match(problem({ potOre: 1 }), /jackpot/)
  assert.match(problem({ pendingSpins: 1 }), /spin/)
})
