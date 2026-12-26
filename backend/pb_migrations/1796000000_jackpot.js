/// <reference path="../pb_data/types.d.ts" />

// FR-07 jackpot: a group's shared pot.
//
// - groups get the pot. Only the server sets these fields (pb_hooks/jackpot.pb.js): the admin
//   turns the jackpot on through a group_changes record of kind "jackpot" with the max in øre
//   (0 turns it off), each paid share adds 10% to [jackpot_pot] until it reaches the max, and
//   [jackpot_shares] keeps what each member put in. [jackpot_round] counts the draws.
// - jackpot_ready: a member says they are ready for the draw of round [round]. Once the pot is
//   full and every member is ready, the server draws a winner, crypto-secure with an equal
//   chance, and adds an expense with method "jackpot" paid by the winner: each member owes what
//   they put in. The pot then starts again from 0.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const groups = app.findCollectionByNameOrId("groups")
  groups.fields.add(new NumberField({ name: "jackpot_max", onlyInt: true, min: 0 }))
  groups.fields.add(new NumberField({ name: "jackpot_pot", onlyInt: true, min: 0 }))
  groups.fields.add(new JSONField({ name: "jackpot_shares", maxSize: 20000 }))
  groups.fields.add(new NumberField({ name: "jackpot_round", onlyInt: true, min: 0 }))
  groups.updateRule =
    "admin = @request.auth.id && " +
    "(@request.body.admin:isset = false || @request.body.admin = @request.auth.id) && " +
    "@request.body.jackpot_max:isset = false && @request.body.jackpot_pot:isset = false && " +
    "@request.body.jackpot_shares:isset = false && @request.body.jackpot_round:isset = false"
  app.save(groups)

  const changes = app.findCollectionByNameOrId("group_changes")
  changes.fields.getByName("kind").values = ["name", "description", "add", "remove", "jackpot"]
  // The jackpot's new max, in øre.
  changes.fields.add(new NumberField({ name: "amount_ore", onlyInt: true, min: 0 }))
  app.save(changes)

  const expenses = app.findCollectionByNameOrId("expenses")
  expenses.fields.getByName("method").values = ["even", "wheel", "card", "jackpot"]
  app.save(expenses)

  const member = "group.members.id ?= @request.auth.id"
  const ready = new Collection({
    type: "base",
    name: "jackpot_ready",
    listRule: member,
    viewRule: member,
    createRule: `user = @request.auth.id && ${member}`,
    updateRule: null,
    deleteRule: null,
    fields: [
      {
        type: "relation", name: "group", required: true, maxSelect: 1,
        collectionId: groups.id, cascadeDelete: true,
      },
      { type: "relation", name: "user", required: true, maxSelect: 1, collectionId: users.id },
      { type: "number", name: "round", onlyInt: true, min: 0 },
      { type: "autodate", name: "created", onCreate: true, onUpdate: false },
    ],
    indexes: [
      "CREATE UNIQUE INDEX `idx_jackpot_ready_once` ON `jackpot_ready` (`group`, `user`, `round`)",
    ],
  })
  app.save(ready)
}, (app) => {
  app.delete(app.findCollectionByNameOrId("jackpot_ready"))

  const expenses = app.findCollectionByNameOrId("expenses")
  expenses.fields.getByName("method").values = ["even", "wheel", "card"]
  app.save(expenses)

  const changes = app.findCollectionByNameOrId("group_changes")
  changes.fields.getByName("kind").values = ["name", "description", "add", "remove"]
  changes.fields.removeByName("amount_ore")
  app.save(changes)

  const groups = app.findCollectionByNameOrId("groups")
  for (const name of ["jackpot_max", "jackpot_pot", "jackpot_shares", "jackpot_round"]) {
    groups.fields.removeByName(name)
  }
  groups.updateRule =
    "admin = @request.auth.id && " +
    "(@request.body.admin:isset = false || @request.body.admin = @request.auth.id)"
  app.save(groups)
})
