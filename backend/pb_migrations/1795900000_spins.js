/// <reference path="../pb_data/types.d.ts" />

// FR-07: the server-backed wheel.
//
// - spins: a member asks to let the wheel pick who pays a bill. Create-only from the app; the
//   server (pb_hooks/spins.pb.js) sets status, winner and the resulting expense. Its creator
//   counts as having agreed.
// - spin_responses: each other participant accepts or declines, through the outbox like any
//   write. A decline, or no full consent within 24 hours, falls back to the normal split with
//   the creator as payer. When everyone has agreed, the server draws once (crypto-secure,
//   weighted by the shares) and stores it: the same for everyone, no re-spin.
// - The expense the spin turns into has the spin's id, so the app can tell they belong together.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const groups = app.findCollectionByNameOrId("groups")
  const expenses = app.findCollectionByNameOrId("expenses")
  const member = "group.members.id ?= @request.auth.id"

  const spins = new Collection({
    type: "base",
    name: "spins",
    listRule: member,
    viewRule: member,
    createRule: `creator = @request.auth.id && ${member} && status = "pending" && winner = "" && expense = ""`,
    updateRule: null,
    deleteRule: null,
    fields: [
      {
        type: "relation", name: "group", required: true, maxSelect: 1,
        collectionId: groups.id, cascadeDelete: true,
      },
      { type: "relation", name: "creator", required: true, maxSelect: 1, collectionId: users.id },
      { type: "text", name: "title", required: true, max: 200 },
      { type: "number", name: "amount_ore", required: true, onlyInt: true },
      { type: "date", name: "date" },
      { type: "relation", name: "participants", maxSelect: 100, collectionId: users.id },
      { type: "json", name: "shares", maxSize: 20000 },
      {
        type: "select", name: "status", required: true, maxSelect: 1,
        values: ["pending", "drawn", "fallback"],
      },
      { type: "relation", name: "winner", maxSelect: 1, collectionId: users.id },
      { type: "relation", name: "expense", maxSelect: 1, collectionId: expenses.id },
      // Why it fell back: "declined" or "timeout"; who declined is in [decliner].
      { type: "text", name: "reason", max: 20 },
      { type: "relation", name: "decliner", maxSelect: 1, collectionId: users.id },
      { type: "autodate", name: "created", onCreate: true, onUpdate: false },
    ],
  })
  app.save(spins)

  const responses = new Collection({
    type: "base",
    name: "spin_responses",
    listRule: member,
    viewRule: member,
    createRule: `user = @request.auth.id && ${member} && spin.group = group`,
    updateRule: null,
    deleteRule: null,
    fields: [
      {
        type: "relation", name: "group", required: true, maxSelect: 1,
        collectionId: groups.id, cascadeDelete: true,
      },
      {
        type: "relation", name: "spin", required: true, maxSelect: 1,
        collectionId: spins.id, cascadeDelete: true,
      },
      { type: "relation", name: "user", required: true, maxSelect: 1, collectionId: users.id },
      { type: "bool", name: "accept" },
      { type: "autodate", name: "created", onCreate: true, onUpdate: false },
    ],
  })
  app.save(responses)
}, (app) => {
  app.delete(app.findCollectionByNameOrId("spin_responses"))
  app.delete(app.findCollectionByNameOrId("spins"))
})
