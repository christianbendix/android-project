/// <reference path="../pb_data/types.d.ts" />

// You can see yourself and the people you share a group with. Finding someone new goes
// through /api/splendit/lookup (pb_hooks/lookup.pb.js), which needs an exact phone or email.
//
// Both ids must be in the same group's member list, so the rule compares against the whole
// list (?~). With `members.id ?=` on both sides, one single member had to equal both ids, so
// everyone only saw themselves and the app showed the others as "Someone".
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const sharesAGroup =
    "id = @request.auth.id || " +
    "(@collection.groups.members ?~ id && @collection.groups.members ?~ @request.auth.id)"
  users.listRule = sharesAGroup
  users.viewRule = sharesAGroup
  app.save(users)
}, (app) => {
  const users = app.findCollectionByNameOrId("users")
  users.listRule = "id = @request.auth.id"
  users.viewRule = "id = @request.auth.id"
  app.save(users)
})
