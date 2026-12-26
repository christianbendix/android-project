/// <reference path="../pb_data/types.d.ts" />

// The admin deletes a group once everyone is settled up.
//
// Like every other edit it is a create-only record: a group_changes record of kind "delete".
// pb_hooks/changes.pb.js checks the group can go (every member at exactly 0 øre, an empty
// jackpot, no spin waiting for answers) and then marks it [deleted]. Nothing is thrown away: a
// deleted group is only hidden, so its history stays, and nobody can write to it any more
// (pb_hooks/deleted_groups.pb.js). The old hard delete is closed, since it skipped those checks.
migrate((app) => {
  const groups = app.findCollectionByNameOrId("groups")
  groups.fields.add(new BoolField({ name: "deleted" }))
  groups.listRule = "members.id ?= @request.auth.id && deleted = false"
  groups.viewRule = "members.id ?= @request.auth.id && deleted = false"
  groups.updateRule =
    "admin = @request.auth.id && deleted = false && " +
    "(@request.body.admin:isset = false || @request.body.admin = @request.auth.id) && " +
    "@request.body.jackpot_max:isset = false && @request.body.jackpot_pot:isset = false && " +
    "@request.body.jackpot_shares:isset = false && @request.body.jackpot_round:isset = false && " +
    "@request.body.deleted:isset = false"
  groups.deleteRule = null
  app.save(groups)

  const changes = app.findCollectionByNameOrId("group_changes")
  changes.fields.getByName("kind").values =
    ["name", "description", "add", "remove", "jackpot", "delete"]
  app.save(changes)
}, (app) => {
  const changes = app.findCollectionByNameOrId("group_changes")
  changes.fields.getByName("kind").values = ["name", "description", "add", "remove", "jackpot"]
  app.save(changes)

  const groups = app.findCollectionByNameOrId("groups")
  groups.fields.removeByName("deleted")
  groups.listRule = "members.id ?= @request.auth.id"
  groups.viewRule = "members.id ?= @request.auth.id"
  groups.updateRule =
    "admin = @request.auth.id && " +
    "(@request.body.admin:isset = false || @request.body.admin = @request.auth.id) && " +
    "@request.body.jackpot_max:isset = false && @request.body.jackpot_pot:isset = false && " +
    "@request.body.jackpot_shares:isset = false && @request.body.jackpot_round:isset = false"
  groups.deleteRule = "admin = @request.auth.id"
  app.save(groups)
})
