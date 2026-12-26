// Unit tests for backend/pb_hooks/rules.js, with plain Node (no PocketBase needed):
//
//     node backend/scripts/test_rules.mjs
import assert from "node:assert/strict"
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
