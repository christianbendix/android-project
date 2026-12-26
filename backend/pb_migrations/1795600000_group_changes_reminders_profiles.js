/// <reference path="../pb_data/types.d.ts" />

// Editing a group, reminders, and editing your profile.
//
// The app only ever creates records (its outbox resends a create until the server has it, and a
// repeated id is a no-op), so edits are records too. pb_hooks/changes.pb.js applies them:
//
// - group_changes: one edit by the admin (rename, new description, add or remove a member).
//   The hook changes the group. Members see the edits in the group's history; someone who is
//   removed can still read the change that removed them, so their phone drops the group.
// - reminders: a member asks another member to pay. Only the two of them can read it.
// - profile_changes: you change your own name or phone. The hook changes your user record.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const groups = app.findCollectionByNameOrId("groups")

  const created = { type: "autodate", name: "created", onCreate: true, onUpdate: false }
  const group = {
    type: "relation", name: "group", required: true, maxSelect: 1,
    collectionId: groups.id, cascadeDelete: true,
  }

  const groupChanges = new Collection({
    type: "base",
    name: "group_changes",
    listRule: "group.members.id ?= @request.auth.id || member = @request.auth.id",
    viewRule: "group.members.id ?= @request.auth.id || member = @request.auth.id",
    createRule: "by = @request.auth.id && group.admin = @request.auth.id",
    updateRule: null,
    deleteRule: null,
    fields: [
      group,
      { type: "relation", name: "by", required: true, maxSelect: 1, collectionId: users.id },
      {
        type: "select", name: "kind", required: true, maxSelect: 1,
        values: ["name", "description", "add", "remove"],
      },
      // The new name or description.
      { type: "text", name: "text", max: 500 },
      // Who is added or removed.
      { type: "relation", name: "member", maxSelect: 1, collectionId: users.id },
      created,
    ],
  })
  app.save(groupChanges)

  // That the recipient is another member of the group is checked by the hook: a rule with two
  // `group.members.id ?=` conditions would need one member to match both.
  const reminders = new Collection({
    type: "base",
    name: "reminders",
    listRule: "from = @request.auth.id || to = @request.auth.id",
    viewRule: "from = @request.auth.id || to = @request.auth.id",
    createRule: "from = @request.auth.id && group.members.id ?= @request.auth.id",
    updateRule: null,
    deleteRule: null,
    fields: [
      group,
      { type: "relation", name: "from", required: true, maxSelect: 1, collectionId: users.id },
      { type: "relation", name: "to", required: true, maxSelect: 1, collectionId: users.id },
      { type: "number", name: "amount_ore", required: true, onlyInt: true, min: 1 },
      created,
    ],
  })
  app.save(reminders)

  const profileChanges = new Collection({
    type: "base",
    name: "profile_changes",
    listRule: "user = @request.auth.id",
    viewRule: "user = @request.auth.id",
    createRule: "user = @request.auth.id",
    updateRule: null,
    deleteRule: null,
    fields: [
      {
        type: "relation", name: "user", required: true, maxSelect: 1,
        collectionId: users.id, cascadeDelete: true,
      },
      { type: "text", name: "name", required: true, max: 255 },
      { type: "text", name: "phone", pattern: "^\\+[1-9][0-9]{6,14}$" },
      created,
    ],
  })
  app.save(profileChanges)
}, (app) => {
  for (const name of ["profile_changes", "reminders", "group_changes"]) {
    app.delete(app.findCollectionByNameOrId(name))
  }
})
