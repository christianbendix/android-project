# Agent rules — Shared Expenses App

Rules for any AI agent (Claude Code, Copilot agent mode, Cursor, Gemini CLI)
and for humans working in this repository. Required by the course AI policy in
`README.md`; CI fails if this file is missing.

## Project

Native Android app (Kotlin, Gradle) for tracking shared expenses in groups.
See `README.md` for the functional requirements.

The graded quality attribute is **Reliability**, which means three things must
hold in the code and be covered by tests:

1. **Offline availability** — previously retrieved data stays readable with no
   network.
2. **Background retry** — a request that fails on a transient network error is
   retried in the background, and never blocks the user from continuing.
3. **Request status feedback** — the UI shows pending / succeeded / failed, and
   the user is notified when a previously failed request later succeeds.

Treat these as load-bearing. Do not weaken them to make a test or a build pass.

## Architecture (MVVM)

The app is the "Splitwheel" design (`resources/Splitwheel App v3.html`) ported to
Jetpack Compose, following the course's MVVM lectures (Android 2 & 3).

- **Model** — `data/` and `domain/`. `GroupRepository` is the single source of
  truth and the only place group data changes; it exposes `StateFlow`s.
  The signed-in app uses `OfflineGroupRepository`: it follows the session,
  reads everything from Room (`data/local/`, `SpentItDatabase`), loads from
  PocketBase through `GroupRemote` (`data/remote/`) into that cache, applies
  realtime (SSE) changes, and clears the cache on logout. Writes go into the
  outbox table with a client-chosen id; it never sends them itself (see
  **Sync**). The outbox only creates records, so an edit is a record too:
  group edits (`group_changes`), expense edits and deletes (`expense_changes`;
  a deleted expense stays, marked `deleted`), reminders, profile edits,
  profile photos (`profile_photos`: the outbox keeps the photo's copy in app
  storage, `PhotoStore`, and uploads it as multipart), spin requests and
  answers (`spins`, `spin_responses`) are created like
  any write and the server hook applies them (`backend/pb_hooks/changes.pb.js`).
  Don't add update or delete requests to the outbox; add an edit record and
  apply it in the hook. A rule the app and the server share (e.g. `GroupName`:
  required, at most 40 characters; `ReminderLimit`: one reminder per debtor
  per group every 24 h, counting my pending ones; `Ledger.balanceOre`: a member
  is removed only at exactly 0 øre, which the hook works out from what the server
  has) lives in `domain/` and in
  `backend/pb_hooks/rules.js`, with a test on each side. Until the server has
  it, `OfflineGroupRepository` applies a pending edit itself (not a failed one). `InMemoryGroupRepository`
  with `SeedData` is only for unit tests, UI tests and previews. `domain/`
  (`Ledger`, `ExpenseDraft`, `Wheel`, `Phone`) is pure Kotlin with no Android
  types, so debt and split rules are unit tested on the JVM.
- **The wheel** (FR-07) is decided on the server, never on the phone. "Spin
  the wheel" creates a `spins` request (`requestSpin`); the others answer it
  once (`answerSpin`, `spin_responses`). `backend/pb_hooks/spins.pb.js` falls
  back to a normal split, paid by the asker, on the first no or after 24 h
  (`Wheel.CONSENT_MILLIS`, `SPIN_CONSENT_MS`). On the last yes it draws once,
  with a crypto-secure number weighted by the shares (`Wheel.pickIndex` and
  `pickIndex` in `rules.js` are the same, and a share of 0 never wins). Then
  it creates the bill with the spin's id. A pending spin is `Message.Spin`
  and counts in no balance. A decided one is the bill's `Message.Expense.spin`.
  The group screen plays the stored result: by itself the first time
  (`SeenSpins`, on the phone), on request after that. It never spins again.
  The stop comes from `Wheel.jitterFor(id)`, so it is the same on every phone.
  The outcome is announced when the spin's status changes. Compare it with
  the database copy, not `state`, which can lag between the two start-up
  reloads. Any draw in the app (only `InMemoryGroupRepository`, standing in
  for the server) uses `SecureRandom().asKotlinRandom()`, injected.
- **The jackpot** (FR-07, FR-07-A, FR-07-E; the Shoulds, ratings and covering,
  are not built) is the server's too. The admin turns it on with a max (a
  `group_changes` record of kind `jackpot`, `amount_ore`; 0 turns it off, never
  below what the pot holds). Each paid share adds 10% to the pot, up to the max
  (`JackpotRules.contributionOre`, `jackpotContribution`); paying back a win adds
  nothing. Only `pb_hooks/jackpot.pb.js` sets the group's `jackpot_*` fields.
  When the pot is full, members say they are ready (`readyForJackpot`,
  `jackpot_ready`, once per `jackpot_round`); the last one makes the server draw
  (`jackpot.js`, in a transaction): every member has the same chance, and the
  win is an expense with method `jackpot`, paid by the winner, in which each
  member owes what they put in. Then the pot starts again from 0. The bill
  carries a `jackpotSpin`, so the group screen plays it like a spin, and its
  arrival is `GroupEvent.JackpotWon` for everyone, the winner too (the wheel
  switch). Someone with money in the pot can't be removed (`Ledger.canRemove`).
  The admin can also turn it on when creating the group (`createGroup(jackpotMax)`
  queues the `jackpot` change right behind the group).
- **Deleting a group** is a `group_changes` record of kind `delete`, admin only,
  once every member is at exactly 0 øre, the pot is empty and no spin waits
  (`Ledger.deleteProblem`, `deleteGroupProblem` in `rules.js`). The hook marks
  the group `deleted`: it is hidden from its members (the list rule), keeps its
  history, and `pb_hooks/deleted_groups.pb.js` refuses any more writes to it.
  While my delete is Pending the group is `Group.deleting`: hidden from Home
  and Add expense, but its note (and status) stays on Activity; a refused one
  brings the group back. Others drop it when the record arrives
  (`GroupEvent.GroupDeleted`, no switch, like being removed).
- **The signed-in user** is `GroupRepository.me` (the session's user id).
  There is no global "me" constant: pass `me` into `Ledger` and `ExpenseDraft`.
  `SeedData.ME` exists only for the seeded test data.
- **Money** is `Double` kroner in the UI and domain, and whole øre (`Long`) on
  the server; convert only in `OfflineGroupRepository`/`RecordJson`.
- **Sync** — `data/sync/`. `OutboxSyncer` sends the outbox oldest first;
  `SyncWorker` (WorkManager, unique work `outbox-sync`, network constraint)
  runs it and schedules its own next run from `Backoff` (5 s doubling to
  5 min; failed after 24 h). WorkManager's own backoff starts at 10 s, so don't
  switch to `Result.retry()`. `ConnectivityObserver` drives the offline banner
  and makes queued writes due at once when the phone comes back online.
  `AndroidSyncNotifier` tells the user when a write that had failed gets
  through. `SyncStatus` (Pending / Synced / Failed) is on `Message` and `Group`;
  only show Pending once the outbox row is committed, so Pending always means
  "survives the app being killed". Every write of mine shows its status on
  screen: transactions on their row, spin requests and my answers on the
  spin's card; group edits, expense edits and deletes
  (the deleted bill is gone) and reminders as centred notes in the chat;
  chat messages under their bubble. A new write type needs
  the same, or the status is hidden.
- **Group screen** — my balance pinned on top, then the group as a chat:
  oldest at the top, newest at the bottom (a `reverseLayout` list), in the
  order things were posted. Chat messages (`Message.Text`, sent as
  `MessageRecord` through the outbox), bills (with their own date,
  `ExpenseDate`), payments and spin requests are on the right when mine and on
  the left when not. The group's history (created, edits, reminders) is
  centred. The message field and **+ Expense** are at the bottom. Chat
  messages count as unread but are not notifications (FR-05). The user chose
  this over FR-04-B's newest-first list of transactions.
- **Room** — the schema is exported to `app/schemas/` and checked in. A schema
  change bumps the `@Database` version and adds a migration with a test; never
  `fallbackToDestructiveMigration`, it would drop unsent writes.
- **ViewModel** — one per screen under `ui/<screen>/`. Private
  `MutableStateFlow`, public read-only `StateFlow<…UiState>`, state changed only
  through public functions. Timed game logic (the wheel spin) runs in
  `viewModelScope` so it is testable with virtual time.
- **View** — `@Composable` screens collect state with
  `collectAsStateWithLifecycle()` and forward events; no business logic.
  Previews use stateless `…Content` composables with sample data, not VMs.
- **DI** — manual: `SplenditApplication` owns an `AppContainer`; each VM's
  `Factory` reads the repository from `CreationExtras`. Never construct a
  repository inside a VM or screen.
- **Navigation** — one `NavHost` in `ui/navigation/SplitwheelNavHost.kt`,
  routes defined centrally in `Routes`. Screens receive navigation callbacks,
  never the `NavController`. The bottom bar (FR-06) has the tabs in
  `Routes.TABS` (Groups, Activity, Add expense, Profile) and shows on exactly
  those screens; the active tab is `selected` in semantics. Activity is built
  from `GroupRepository.groups` (so from Room, offline too) and shows my unsent
  writes' status; Add expense picks a group, then opens it with the form open.
  Creating a group is the **+** next to *Your groups* on Home. A message id is
  only unique within its group: key a list that mixes groups by group and id.
- **Theme** — `ui/theme/`. Take colours from `MaterialTheme.colorScheme` or
  `Sw.colors` (the full Splitwheel ramp) so light and dark mode both work.
  Dynamic colour is off.
- **Auth** — PocketBase email/password login in `auth/` (`PocketBaseApi`,
  `AuthRepository`, encrypted `SessionStore`). `AuthGate` in `MainActivity`
  wraps `SplitwheelApp`: it shows login / sign-up until there is a session,
  then the nav graph. Routing follows `AuthRepository.session`, so logging out
  anywhere (Profile does it) returns to login; don't add login routes to the
  `NavHost`. Read the signed-in user from `session`, not from `SeedData`.
- **UI tests** — the app starts at login on a fresh device. Every UI test
  declares `FakeAuthRule` with `@get:Rule(order = 0)` before the activity rule:
  it swaps in a fake auth repository and an `InMemoryGroupRepository` with the
  seeded groups, so `connectedDebugAndroidTest` never hits the real backend.
  `AppContainer.groupRepository` is created on first read, so never read it in
  a test before swapping it — the real one connects to the server.
  CI's emulator has a much smaller screen than a dev phone: scroll a list item
  into view (`performScrollTo` / `performScrollToNode`) before asserting or
  clicking it — also items at the top of a list you come back to, since Home
  keeps its scroll position. After a tap that changes screen, `waitUntil` the
  next screen's content before using it. On CI (API 34) the first tap after
  the activity starts was once lost; where the tap itself isn't under test,
  use `performSemanticsAction(SemanticsActions.OnClick)`. Find buttons by test
  tag when their label is short: the seeded people's initials (OK = Oliver
  Krogh) also match `onNodeWithText("OK")`, and a tap on the avatar behind a
  dialog fails with "Failed to inject touch input". Check locally with `adb shell wm size 480x800` and
  `adb shell wm density 240` (`reset` both afterwards).
- **Backend** — `backend/`: PocketBase migrations (schema and access rules),
  the `lookup` and `changes` hooks, `rules.js` (shared by the hooks; test with
  `node backend/scripts/test_rules.mjs`), and the demo seed script. After a
  hook or migration change, run `backend/scripts/check_fresh_server.py`
  (needs `pocketbase` on the PATH or `PB_BIN`). A schema change is a new file in
  `backend/pb_migrations/`, never an edit to one that has run. `DEMO.md` is the
  three-emulator run-through.
- **Notifications** — `GroupNotifier` turns `GroupRepository.events` (changes
  by other members) into local notifications; tapping one opens the group via
  `MainActivity` → `SplitwheelApp(openGroupId)`. `GroupEvent` holds only what
  FR-05 notifies: a new expense that includes me, an expense I'm on changed or
  deleted, a reminder, the wheel (a spin asking me, its result, or its
  fallback to a split; not for the one who said no; a jackpot draw), me added to or removed from a
  group, and (FR-05-A) any other change the admin makes to a group I'm in
  (`GroupChanged`, in the words of its chat note). Payments are not events;
  they show in the group and on Activity. Profile has exactly the five FR-01-C
  switches (new expense, expense changed, reminder, wheel, group changes;
  `NotificationSettings`, stored on the phone), and `AppContainer` drops the events switched off. Added/removed have no
  switch. A new event type needs a switch or a reason it has none. Sync notices use their own "Sync" channel (`AndroidSyncNotifier`) and can't
  be switched off: they are request status feedback.
- **Reliability tests** — JVM: `OfflineGroupRepositoryTest`,
  `OutboxSyncerTest`, `BackoffTest` and `SyncStatusViewModelTest` run on virtual
  time with `FakeDatabase` and `TestSyncScheduler`. Device:
  `androidTest/.../reliability/` holds the report's scenarios T1–T4 on the real
  stack (Room on disk, WorkManager, notification) through `ReliabilityRig`;
  only the server (`ScriptedRemote`) is scripted. They log measured times with
  `Timings.report`, which CI puts in the job summary — the report quotes those
  numbers, so change a scenario and the report together.

Reliability QA status: offline reads (Room cache), persistent outbox with
background retry and backoff (WorkManager), client ids, Pending / Synced /
Failed chips with manual retry, offline banner, and the "sent after retrying"
notice are built and covered by T1–T4. Group edits, expense edits and
deletes, reminders, profile edits and photos, and spin requests and answers go
through the same outbox (JVM tests in
`OfflineGroupRepositoryTest`).
Not built: conflict handling (#46).

## Conventions

- Kotlin only. Formatting is enforced by ktlint 1.5.0 against `.editorconfig`;
  `ktlint_code_style = android_studio`, 4-space indent, LF endings.
- `@Composable` functions are PascalCase (already exempted in `.editorconfig`).
- The app package is `com.example.splendit`. Package names must not contain
  underscores — ktlint's `standard:package-name` rejects them and cannot
  auto-fix it. Android Studio derives the package from the project name
  ("splend-it"), so new modules need the name corrected by hand.
- No wildcard imports (`standard:no-wildcard-imports`); ktlint cannot auto-fix
  these either, so the generated test templates need them expanded.
- Keep the agent rules file current. When an agent gets something wrong in a
  way that will recur, add the rule here rather than fixing it case by case.

## CI / Definition of done

CI is `.github/workflows/ci.yml`. It runs on every pull request and on pushes
to `main`. Two cheap gates run first — agent-rules and the gitleaks secret scan
— and the four expensive jobs (static checks, unit tests, instrumented tests,
debug build) then run in parallel.

**Build JDK is 21**, pinned in three places that must stay in agreement:
`gradle/gradle-daemon-jvm.properties` (`toolchainVersion=21`), the `JAVA_VERSION`
env in `ci.yml`, and your local `JAVA_HOME`. If they diverge, Gradle silently
downloads its own JDK on every CI run. Android Studio's bundled JBR is already
21; a newer system JDK is not a substitute.

**Before opening a pull request, run locally from the folder containing
`gradlew`:**

```bash
ktlint "**/*.kt" "**/*.kts" "!**/build/**"   # add -F to auto-fix
./gradlew lintDebug
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew connectedDebugAndroidTest          # needs an emulator or device
```

**A pull request is done only when all three of these are true:**

1. **CI is green.** Every job passes. Fix the cause, not the check — do not add
   lint baselines, `@Suppress`, or `-PskipTests`-style escapes, and do not
   delete or disable a failing test to get a green tick.
2. **It includes tests.** New behaviour ships with tests. Anything touching
   offline caching, retry, or request-status feedback needs a test that
   exercises the failure path, not just the happy path.
3. **A teammate who did not generate the code has reviewed it.** If an AI wrote
   it, the reviewer must be a human other than the person who prompted it.
   "The model wrote it and it ran" is not verification.

Nothing is pushed directly to `main`; `main` is reached only through a reviewed
pull request.

Every significant AI interaction goes in the AI dossier (Appendix A of the
design document): tool, mode, task, prompt or link, verification, decision.
Wrong or off-spec AI output goes in the failure log with how it was caught.
