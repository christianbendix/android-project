/// <reference path="../pb_data/types.d.ts" />

// Editing and deleting an expense (FR-05 notifies the members on it).
//
// Like every edit, it is a record the app creates and pb_hooks/changes.pb.js applies:
//
// - expense_changes: the creator edits a split expense (title, amount, date, payer, who is on
//   it and their shares) or deletes it. The hook checks it and changes the expense. Allowed
//   only while nobody has paid a share, so a payment never points at an amount that changed.
// - expenses.deleted: a deleted expense is kept, marked deleted, so its history and the change
//   that deleted it still make sense. The app hides it and leaves it out of every balance.
// - payments: a deleted expense can't be paid.
migrate((app) => {
  const users = app.findCollectionByNameOrId("users")
  const groups = app.findCollectionByNameOrId("groups")
  const expenses = app.findCollectionByNameOrId("expenses")

  expenses.fields.add(new BoolField({ name: "deleted" }))
  app.save(expenses)

  const payments = app.findCollectionByNameOrId("payments")
  payments.createRule =
    "from = @request.auth.id && group.members.id ?= @request.auth.id && " +
    "expense.group = group && to = expense.payer && expense.deleted = false"
  app.save(payments)

  const member = "group.members.id ?= @request.auth.id"
  const expenseChanges = new Collection({
    type: "base",
    name: "expense_changes",
    listRule: member,
    viewRule: member,
    createRule: `by = @request.auth.id && expense.creator = @request.auth.id && ${member}`,
    updateRule: null,
    deleteRule: null,
    fields: [
      {
        type: "relation", name: "group", required: true, maxSelect: 1,
        collectionId: groups.id, cascadeDelete: true,
      },
      {
        type: "relation", name: "expense", required: true, maxSelect: 1,
        collectionId: expenses.id, cascadeDelete: true,
      },
      { type: "relation", name: "by", required: true, maxSelect: 1, collectionId: users.id },
      {
        type: "select", name: "kind", required: true, maxSelect: 1,
        values: ["edit", "delete"],
      },
      // The expense as it should be after an edit; empty for a delete.
      { type: "text", name: "title", max: 200 },
      { type: "number", name: "amount_ore", onlyInt: true },
      { type: "date", name: "date" },
      { type: "relation", name: "payer", maxSelect: 1, collectionId: users.id },
      { type: "relation", name: "participants", maxSelect: 100, collectionId: users.id },
      { type: "json", name: "shares", maxSize: 20000 },
      { type: "autodate", name: "created", onCreate: true, onUpdate: false },
    ],
  })
  app.save(expenseChanges)
}, (app) => {
  app.delete(app.findCollectionByNameOrId("expense_changes"))
  const payments = app.findCollectionByNameOrId("payments")
  payments.createRule =
    "from = @request.auth.id && group.members.id ?= @request.auth.id && " +
    "expense.group = group && to = expense.payer"
  app.save(payments)
  const expenses = app.findCollectionByNameOrId("expenses")
  expenses.fields.removeByName("deleted")
  app.save(expenses)
})
