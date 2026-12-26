# Demo: three phones, one group

Three emulators sit side by side. Emulator 1 signs up live, makes a group with the two others,
adds a bill, and the other two get notified and pay. No real money moves: paying marks your
share as settled (FR-04-B).

## Before the demo

1. **Server.** Deploy `backend/` to the PocketBase server (see [`backend/README.md`](backend/README.md)).
2. **Seed.** Create users 2 and 3 and their history:

   ```bash
   export PB_URL=https://pb-demo.cbendix.dk
   export PB_ADMIN_EMAIL=...  PB_ADMIN_PASSWORD=...  DEMO_PASSWORD=...
   python3 backend/scripts/seed_demo.py
   ```

   | | Name | Phone | Email |
   | --- | --- | --- | --- |
   | User 2 | Sofie Lund | +45 20 00 00 02 | sofie@example.com |
   | User 3 | Mads Holm | +45 20 00 00 03 | mads@example.com |

   Both use `DEMO_PASSWORD`. Sofie and Mads already share *Lisbon in May*, and each is in two
   more groups with other people, so their home screens and balances look lived-in.

3. **Emulators.** Three AVDs on **Android 13 or newer** (API 33+, for the notification
   permission prompt). Install the debug build on each:

   ```bash
   ./gradlew assembleDebug
   for s in $(adb devices | awk 'NR>1 && $2=="device" {print $1}'); do
     adb -s "$s" install -r app/build/outputs/apk/debug/app-debug.apk
   done
   ```

4. Log in as Sofie on emulator 2 and Mads on emulator 3. Allow notifications when asked.
   Leave the app open or in the background; notifications come over the realtime connection,
   so the app process must be alive (no Firebase push yet).

### Rehearsing again

Reset the demo groups and delete the account emulator 1 made, then seed again:

```bash
python3 backend/scripts/seed_demo.py --reset --delete-user <user 1's email>
```

`--reset` deletes every group Sofie or Mads is in (including the seeded ones, which are then
recreated) with all their expenses, payments and messages.

## The run-through

| # | Where | Do | You should see |
| --- | --- | --- | --- |
| 1 | Emulator 1 | **Create account**: name, email, phone (🇩🇰 +45 is the default; 8 digits), password. | Signed straight in; empty home screen. |
| 2 | Emulator 1 | **+** next to *Your groups* → name *"Friday dinner"*, a description. *Phone or email* tab: add `20000002` and `20000003`. **Create group**. | Sofie and Mads appear as found and selected; the group opens on *Your balance* (0 kr) and "No expenses yet". |
| 3 | Emulators 2, 3 | — | Notification "*‹you› added you to the group*". Tap it: the app opens in *Friday dinner*. |
| 4 | Emulator 1 | **Expense** → *Dinner*, 450, *When was it?* stays **Today** (tap it to pick yesterday if you like; later days can't be picked), everyone in, **Already paid — split it** (you are picked as the payer) → **Send requests** → **Confirm & send requests**. | The bill appears for everyone at once. |
| 4b | Emulator 1 | **Edit** on the bill → amount 480 → **Save changes**. | The bill shows 480 kr. Emulators 2 and 3 are notified "*‹you› changed Dinner*", and their share is 160 kr. |
| 5 | Emulators 2, 3 | — | Notification "*‹you› added Dinner. Your share is 150 kr.*" The group says "You owe ‹you› 150 kr". (After step 4b: 160 kr; once someone has paid, **Edit** is gone: a paid bill can't change.) |
| 6 | Emulators 2, 3 | **Pay 160 kr** on the bill. | On emulator 1 both payments are listed above the bill (newest first) and the balance drops to 0 ("Everyone is settled up"). Payments are not notified (FR-05). |
| 7 | Emulator 1 | **Expense** → *Firewood*, 300, everyone in, **Spin the wheel** → **Ask everyone to spin**. | A *Spin request* card: "Waiting for Sofie and Mads". No wheel yet, and nobody's balance changes. Emulators 2 and 3 are notified "*‹you› wants to spin for Firewood (300 kr). Are you in?*" |
| 8 | Emulators 2, 3 | Open *Friday dinner* → **I'm in** on the card. | "You said yes". When the second yes arrives the server draws, once: the wheel plays by itself on every phone and lands on the same person. Everyone is notified "*‹name› pays for Firewood (300 kr): the wheel decided*". The bill has **Watch the spin** to see it again; there is no re-spin. |
| 8b (optional) | Emulator 1, then 2 | Ask to spin again (*Taxi*, 120); on emulator 2 tap **No, split it**. | It becomes a normal split paid by ‹you› at once, with "Sofie said no to the spin, so it's split as usual". Emulators 1 and 3 are notified. A spin nobody fully agrees to within 24 hours does the same. |
| 8c (optional) | Emulator 1, then all | Tap the group's name (group info) → switch **Jackpot** on (or switch it on when creating the group) → *Max for the pot (kr)* 20 → **Save**. Only the admin has the switch. Then pay or settle a few shares. | A *Jackpot* card under the balance fills by 10% of every paid share ("You put in …"). When it is full everyone taps **I'm ready**; after the last one the server draws a winner, the wheel plays on every phone, everyone is notified "*‹name› won the 20 kr jackpot*", and the win is a bill each member pays back what they put in. A new pot starts at 0. |
| 8d (optional) | Emulator 1 | Once everyone in a group is settled up: group info → **Delete group** → **Delete**. (In a group where someone still owes, the button is greyed out and says why.) | The group disappears from Home on every phone; emulators 2 and 3 are notified "*‹you› deleted the group*". |
| 9 (optional) | Emulator 2 | **Profile** → tap the round photo → pick an image (drag one onto the emulator first if its gallery is empty). | It shows at once (Pending until uploaded). Emulators 1 and 3 see it on Sofie in *Friday dinner*: group info, balances, the bill she pays. |

### If something goes wrong

- **No notification**: check the permission was allowed (Settings → Apps → Splitwheel →
  Notifications) and the app wasn't swiped away. The data still syncs when the app is opened.
- **"Nobody with that phone number"** in step 2: the seed script didn't run against this server,
  or the number was typed with a different country code.
- **Too many attempts** at sign-up: PocketBase rate-limits per IP, and all three emulators share
  the host's IP. Wait a minute.

## What is real and what isn't yet

- Real: accounts, groups, members, expenses and payments are stored in
  PocketBase, only members can read them, and changes reach the other phones in realtime.
- A write that fails because of the network shows at once and is retried in the background
  until it goes through, without duplicates. It is kept in the outbox on the phone, so it
  survives the app being killed.
- A group opens as a chat: your balance on top, then messages, bills and payments, newest at
  the bottom. Type in the field at the bottom to write to the group.
- The wheel draw happens on the server (`spins.pb.js`), once everyone on the bill has agreed,
  with a cryptographically secure random number weighted by the shares. It is stored, so every
  phone plays the same result.
- The jackpot is kept and drawn on the server (`jackpot.pb.js`) too, with an equal chance for
  every member. Ratings and covering a friend's share (FR-07-B to D, Shoulds) are not built,
  and high card was dropped.
