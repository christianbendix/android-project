/// <reference path="../pb_data/types.d.ts" />

// Applies the edit records from 1795600000_group_changes_reminders_profiles.js.
//
// Each handler checks the request first, without changing anything, then lets PocketBase run
// the access rule and save the record (e.next()), and only then applies the edit. A refused
// request changes nothing, and a resend of a saved record fails on its id before it is applied
// twice. Handlers run in isolated contexts, so each one is self-contained.

onRecordCreateRequest((e) => {
  const change = e.record
  const kind = change.getString("kind")
  const member = change.getString("member")
  const text = change.getString("text").trim()

  let group
  try {
    group = e.app.findRecordById("groups", change.getString("group"))
  } catch (err) {
    throw new BadRequestError("No such group.")
  }
  if (kind === "name" && !text) {
    throw new BadRequestError("A group needs a name.")
  }
  if (kind === "name" && text.length > 100) {
    throw new BadRequestError("Group names are at most 100 characters.")
  }
  if ((kind === "add" || kind === "remove") && !member) {
    throw new BadRequestError("Say who to add or remove.")
  }
  if (kind === "remove" && member === group.getString("admin")) {
    throw new BadRequestError("The admin can't be removed from the group.")
  }

  e.next()

  const members = group.getStringSlice("members")
  if (kind === "name") {
    group.set("name", text)
  } else if (kind === "description") {
    group.set("description", text)
  } else if (kind === "add") {
    if (!members.includes(member)) group.set("members", [...members, member])
  } else if (kind === "remove") {
    group.set("members", members.filter((id) => id !== member))
  }
  e.app.save(group)
}, "group_changes")

onRecordCreateRequest((e) => {
  const reminder = e.record
  const to = reminder.getString("to")

  let group
  try {
    group = e.app.findRecordById("groups", reminder.getString("group"))
  } catch (err) {
    throw new BadRequestError("No such group.")
  }
  if (to === reminder.getString("from") || !group.getStringSlice("members").includes(to)) {
    throw new BadRequestError("You can only remind another member of the group.")
  }

  e.next()
}, "reminders")

onRecordCreateRequest((e) => {
  const change = e.record
  const userId = change.getString("user")
  const name = change.getString("name").trim()
  const phone = change.getString("phone").trim()

  if (!e.auth || e.auth.id !== userId) {
    throw new ForbiddenError("You can only change your own profile.")
  }
  if (!name) {
    throw new BadRequestError("Your name can't be empty.")
  }
  if (phone) {
    let taken = null
    try {
      taken = e.app.findFirstRecordByFilter(
        "users",
        "phone = {:phone} && id != {:id}",
        { phone: phone, id: userId },
      )
    } catch (err) {
      // Nobody else has it.
    }
    if (taken) {
      throw new BadRequestError("Someone else already uses that phone number.")
    }
  }

  e.next()

  const user = e.app.findRecordById("users", userId)
  user.set("name", name)
  if (phone) user.set("phone", phone)
  e.app.save(user)
}, "profile_changes")
