/// <reference path="../pb_data/types.d.ts" />

// A deleted group (1796100000_group_delete.js) takes no more writes: no bills, payments, chat,
// edits, reminders, spins or jackpot. The access rules check membership through the group
// relation, which still lists the members, so the check is here.
onRecordCreateRequest((e) => {
  let group = null
  try {
    group = e.app.findRecordById("groups", e.record.getString("group"))
  } catch (err) {
    // No such group: the access rule refuses it.
  }
  if (group && group.getBool("deleted")) {
    throw new BadRequestError("This group has been deleted.")
  }
  e.next()
}, "expenses", "payments", "messages", "group_changes", "reminders", "expense_changes",
  "spins", "spin_responses", "jackpot_ready")
