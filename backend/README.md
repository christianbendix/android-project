# Backend (PocketBase)

The app talks to a PocketBase server (`PB_BASE_URL` in `app/build.gradle.kts`). Everything the
server needs beyond a stock PocketBase lives here, so it can be rebuilt from the repo.

| Path | What it is |
| --- | --- |
| `pb_migrations/` | Schema and access rules: `phone` on `users`, plus `groups`, `expenses`, `payments`, `messages`, and the edit records `group_changes`, `reminders`, `profile_changes`, `expense_changes`, `profile_photos`, plus `spins` and `spin_responses`. Amounts are whole øre. |
| `pb_hooks/lookup.pb.js` | `GET /api/splendit/lookup?q=` finds one user by exact phone or email, for adding members. |
| `pb_hooks/changes.pb.js` | Applies the edit records: a group change edits the group, a profile change edits your user. |
| `pb_hooks/spins.pb.js`, `spin_outcome.js` | The wheel: checks a spin request, takes the answers, draws once on the server, falls back after a no or 24 hours. See [The wheel](#the-wheel-fr-07). |
| `pb_hooks/rules.js` | Rules shared by the hooks, free of PocketBase APIs (e.g. group names: required, at most 40 characters). `node backend/scripts/test_rules.mjs` tests them. |
| `scripts/seed_demo.py` | Demo users 2 and 3, five more people, and four groups with history. See [`DEMO.md`](../DEMO.md). |

Needs PocketBase **v0.23 or newer** (the JS migration and hook APIs changed in v0.23).

## Deploying

Copy both folders next to the `pocketbase` binary (or point at them) and restart:

```bash
./pocketbase serve --migrationsDir ./pb_migrations --hooksDir ./pb_hooks
```

Migrations run on start-up; the new collections then show in the admin UI. Run the seed
script after that.

### Behind nginx

Realtime is a long-lived server-sent-events stream on `/api/realtime`. With nginx's defaults
the stream is buffered and cut after 60 s. The app reconnects and reloads when that happens, so
nothing is lost, but notifications arrive late. Give that path its own block:

```nginx
location /api/realtime {
    proxy_pass http://127.0.0.1:8090;
    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_buffering off;
    proxy_cache off;
    proxy_read_timeout 1h;
}
```

## Checking a fresh server

`node backend/scripts/test_rules.mjs` tests the hooks' rules without a server.
`python3 backend/scripts/check_fresh_server.py` builds a throwaway server from this folder, seeds
it, and checks who can see whom, and that group edits, reminders and profile edits are applied
and refused as they should be. Run it after changing a migration or a hook.

## Edits are records

The app only ever creates records: its outbox resends a create until the server has it, and a
repeated id is a no-op. So an edit is a record too, and `changes.pb.js` applies it after the
access rule has passed and the record is saved:

- `group_changes`: one admin edit (`name`, `description`, `add` or `remove` a member). It also
  serves as the group's history. Someone removed can still read the change that removed them,
  and nothing else of the group. A member can be removed only at exactly 0 øre: the hook works
  their balance out from the group's expenses and payments (`balanceOre` in `rules.js`).
- `reminders`: a member asks another member to pay. Only the two of them can read it. The same
  member can remind the same debtor in a group once every 24 hours (`reminderProblem`).
- `profile_changes`: you change your own name and phone; a phone someone else has is refused.
- `profile_photos`: a user's photo is their latest record (a file field with a 200x200 thumb).
  Only the user creates theirs; whoever can see the user (shares a group) can see it. The
  file URLs are not protected by a token: record ids are random and only listed to those
  people.
- `expense_changes`: the creator edits (`edit`, carrying the whole expense as it should be) or
  deletes (`delete`) a split expense, only while nobody has paid a share; a spin can't change.
  A delete sets `expenses.deleted`: the record stays for its history, and it can't be paid.
  The checks are `expenseChangeProblem` in `rules.js`.

A resend of a saved edit fails on its id before it is applied, so nothing is applied twice.

## The wheel (FR-07)

`spins.pb.js`, with the outcome in `spin_outcome.js` and the checks in `rules.js`:

- `spins`: a member asks to let the wheel pick who pays a bill (`spinProblem`: the same checks
  as an expense, and the asker is on it). It is created `pending`. Only the server sets
  `status`, `winner` and `expense`, and a spin is never updated through the API.
- `spin_responses`: each of the others answers once. The first **no** makes it a normal split
  at once (`fallback`, `reason` `declined`), paid by the asker. The last **yes** draws: 15
  digits from `$security.randomStringWithAlphabet` give a uniform number. `pickIndex` weights it
  by the shares, so a share of 0 is never picked. The spin is then `drawn`, and the bill is an
  expense with the spin's id. It is drawn once only: a late answer is kept and changes nothing.
- A cron job every five minutes falls back every spin still pending 24 hours after it was asked
  for (`timeout`). `POST /api/splendit/spins/expire?now=<ms>` (superusers) runs the same sweep,
  so the check can run it as if a day had passed.
- A pending spin is no expense, so it counts in no balance. Someone on a pending spin can't be
  removed from the group until it is decided.

`test_rules.mjs` draws 10,000 times with Node's `crypto` for equal and uneven shares, and each
person's wins are within 2 percentage points of their share.

## Access rules in short

- A user sees themselves and the people they share a group with. Anyone else is found only by
  exact phone or email through the lookup route, which never lists users.
- Only members read a group and its expenses, payments and messages.
- Only the admin edits or deletes a group, and can't hand the admin role away or be removed.
- A group's name is required and at most 40 characters, when it is created and when it is
  renamed (FR-02; the app's `GroupName` has the same rule).
- Expenses and messages are posted as yourself, by a member.
- A payment is from yourself, to the expense's payer, once per expense.
- A reminder is from yourself, to another member of the group.
- You edit only your own profile.

Not yet enforced on the server: that an expense's payer and participants are group members,
and that the shares add up to the amount. The app guarantees both.

## Checking the rules by hand

After seeding, as Sofie (`sofie@example.com`):

- `GET /api/collections/groups/records` lists Roskilde 2026, Kitchen K4 and Lisbon in May, not
  Friday padel.
- `GET /api/collections/users/records` lists only people in those groups.
- `POST /api/collections/payments/records` with `from` set to Mads's id is refused.
