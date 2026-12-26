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
