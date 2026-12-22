/// <reference path="../pb_data/types.d.ts" />

// You can see yourself and the people you share a group with. Finding someone new goes
// through /api/splendit/lookup (pb_hooks/lookup.pb.js), which needs an exact phone or email.
//
// Both ids must be in the same group's member list, so the rule compares against the whole
// list (?~). With `members.id ?=` on both sides, one single member had to equal both ids, so
// everyone only saw themselves and the app showed the others as "Someone".
//
// Servers that already exist (pb-demo) get the new rule only if their rules are still one of
// the two we shipped: PocketBase's default, or the rule 1795400000 used to set. Rules changed
// by hand are left alone and logged, so deploying never overwrites someone's manual fix.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const sharesAGroup =
    "id = @request.auth.id || " +
    "(@collection.groups.members ?~ id && @collection.groups.members ?~ @request.auth.id)"
  const shipped = [
    "id = @request.auth.id",
    "id = @request.auth.id || " +
      "(@collection.groups.members.id ?= id && @collection.groups.members.id ?= @request.auth.id)",
  ]
  // The rules come back as Go string pointers, so turn them into JS strings first.
  const asText = (rule) => (rule === null || rule === undefined ? null : String(rule))
  if (!shipped.includes(asText(users.listRule)) || !shipped.includes(asText(users.viewRule))) {
    console.log(
      "1795500000: the users list/view rules were changed by hand, so they were left as they are."
    )
    return
  }
  users.listRule = sharesAGroup
  users.viewRule = sharesAGroup
  app.save(users)
}, (app) => {
  const users = app.findCollectionByNameOrId("users")
  users.listRule = "id = @request.auth.id"
  users.viewRule = "id = @request.auth.id"
  app.save(users)
})
