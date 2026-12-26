/// <reference path="../pb_data/types.d.ts" />

// FR-01-B: a profile photo. Like every write from the app it is a create-only record, so it goes
// through the outbox and is retried the same way: each new photo is a new record, and a user's
// photo is their latest one. Only the user creates theirs; the people who can see the user (they
// share a group, as 1795500000 has it) can see their photos.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const canSeeUser =
    "user = @request.auth.id || " +
    "(@collection.groups.members ?~ user && @collection.groups.members ?~ @request.auth.id)"
  const photos = new Collection({
    type: "base",
    name: "profile_photos",
    listRule: canSeeUser,
    viewRule: canSeeUser,
    createRule: "user = @request.auth.id",
    updateRule: null,
    deleteRule: null,
    fields: [
      {
        type: "relation", name: "user", required: true, maxSelect: 1,
        collectionId: users.id, cascadeDelete: true,
      },
      {
        type: "file", name: "photo", required: true, maxSelect: 1, maxSize: 5 * 1024 * 1024,
        mimeTypes: ["image/jpeg", "image/png", "image/webp"], thumbs: ["200x200"],
      },
      { type: "autodate", name: "created", onCreate: true, onUpdate: false },
    ],
  })
  app.save(photos)
}, (app) => {
  app.delete(app.findCollectionByNameOrId("profile_photos"))
})
