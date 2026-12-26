#!/usr/bin/env python3
"""Check that a brand-new server can be built from this repo and shows the right people.

Starts PocketBase with an empty data folder, seeds it, and checks who each user can see.
Then checks editing a group, reminders and editing a profile (1795600000 and
pb_hooks/changes.pb.js). Then checks what 1795500000 does on a server that already exists: it
upgrades the rule we shipped, and leaves a rule that was changed by hand alone.
Needs `pocketbase` on the PATH (or in PB_BIN). Never touches a real server.

    python3 backend/scripts/check_fresh_server.py
"""

import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
from seed_demo import PocketBase, pid, seed  # noqa: E402

BACKEND = Path(__file__).resolve().parent.parent
PB = os.environ.get("PB_BIN", "pocketbase")
ADDRESS = "127.0.0.1:8099"
PASSWORD = "local-check-only"


def login(email):
    pb = PocketBase(f"http://{ADDRESS}")
    status, body = pb.request(
        "POST",
        "/api/collections/users/auth-with-password",
        {"identity": email, "password": PASSWORD},
    )
    assert status == 200, body
    pb.token = body["token"]
    return pb


def names_seen_by(email):
    pb = login(email)
    status, body = pb.request("GET", "/api/collections/users/records")
    assert status == 200, body
    return {user["name"].split()[0] for user in body["items"]}


def start(data, migrations):
    dirs = ["--dir", data, "--migrationsDir", str(migrations)]
    subprocess.run(
        [PB, "superuser", "upsert", "admin@example.com", PASSWORD, *dirs],
        check=True,
        stdout=subprocess.DEVNULL,
    )
    server = subprocess.Popen(
        # No hook watching: an edit during a run would restart the server under the checks.
        [PB, "serve", "--http", ADDRESS, "--hooksDir", str(BACKEND / "pb_hooks"),
         "--hooksWatch=false", *dirs]
    )
    for _ in range(50):
        assert server.poll() is None, "PocketBase stopped: see the error above."
        try:
            urllib.request.urlopen(f"http://{ADDRESS}/api/health", timeout=1)
            return server
        except OSError:
            time.sleep(0.2)
    raise AssertionError("PocketBase did not start")


def post(pb, collection, record):
    return pb.request("POST", f"/api/collections/{collection}/records", record)[0]


def edits_and_reminders(admin_pb):
    """Group edits, reminders and profile edits on the seeded Roskilde group (admin: Mads)."""
    roskilde = pid("groskilde")
    mads, sofie, emil, freja, clara = (pid(k) for k in ("mads", "sofie", "emil", "freja", "clara"))

    def group():
        status, body = admin_pb.request("GET", f"/api/collections/groups/records/{roskilde}")
        assert status == 200, body
        return body

    def change(pb, by, key, kind, text="", member=""):
        return post(pb, "group_changes", {
            "id": pid(key), "group": roskilde, "by": by,
            "kind": kind, "text": text, "member": member,
        })

    m = login("mads@example.com")
    s = login("sofie@example.com")

    assert change(m, mads, "cname1", "name", "Roskilde 2027") == 200
    assert group()["name"] == "Roskilde 2027"
    assert change(m, mads, "cadd1", "add", "Clara Juul", clara) == 200
    assert clara in group()["members"]
    assert "Roskilde 2027" in group_names(login("clara@example.com"))
    # FR-02-C: Freja still owes Emil 290 kr for the bus, so she can't be removed yet.
    assert change(m, mads, "cremove0", "remove", "Freja Dahl", freja) == 400
    assert freja in group()["members"]
    f = login("freja@example.com")
    assert post(f, "payments", {
        "id": pid("pbusfreja"), "group": roskilde, "expense": pid("eroskilde2"),
        "from": freja, "to": pid("emil"), "amount_ore": 29000,
    }) == 200
    assert change(m, mads, "cremove1", "remove", "Freja Dahl", freja) == 200
    assert freja not in group()["members"]
    assert "Roskilde 2027" not in group_names(f)
    status, body = f.request(
        "GET", f"/api/collections/expenses/records?filter=group%3D%27{roskilde}%27"
    )
    assert status == 200 and body["totalItems"] == 0, "a removed member loses access"
    status, _ = f.request("GET", f"/api/collections/group_changes/records/{pid('cremove1')}")
    assert status == 200, "the person removed can read the change that removed them"
    print("OK: the admin renames the group and adds and removes members, only at 0 øre.")

    # A resend of a saved change fails on its id and is not applied again.
    assert change(m, mads, "cadd1", "add", "Clara Juul", clara) == 400
    assert group()["members"].count(clara) == 1
    assert change(m, mads, "cremove2", "remove", "Mads Holm", mads) == 400
    assert mads in group()["members"]
    assert change(m, mads, "cname2", "name", "  ") == 400
    assert change(s, sofie, "cname3", "name", "Sofie's now") in (400, 403)
    assert group()["name"] == "Roskilde 2027"
    assert not admin_pb.exists("group_changes", pid("cname3"))
    print("OK: a resend, removing the admin, an empty name and a non-admin's edit are refused.")

    forty = "x" * 40
    assert change(m, mads, "cname4", "name", forty + "y") == 400
    assert change(m, mads, "cname5", "name", "  " + forty + "  ") == 200
    assert group()["name"] == forty, "the name is trimmed, and 40 characters is allowed"
    assert change(m, mads, "cname6", "name", "Roskilde 2027") == 200
    new_group = {"admin": mads, "members": [mads], "description": ""}
    assert post(m, "groups", {"id": pid("gtoolong"), "name": forty + "y", **new_group}) == 400
    assert post(m, "groups", {"id": pid("gblank"), "name": "   ", **new_group}) == 400
    assert post(m, "groups", {"id": pid("gforty"), "name": forty, **new_group}) == 200
    print("OK: group names are required and at most 40 characters, for new groups and renames.")

    reminder = {"group": roskilde, "from": sofie, "to": emil, "amount_ore": 15000}
    assert post(s, "reminders", {"id": pid("rem1"), **reminder}) == 200
    assert login("emil@example.com").exists("reminders", pid("rem1"))
    assert not m.exists("reminders", pid("rem1")), "only the two people see a reminder"
    assert post(s, "reminders", {"id": pid("rem2"), **reminder, "to": pid("oliver")}) == 400
    assert post(s, "reminders", {"id": pid("rem3"), **reminder, "to": sofie}) == 400
    assert post(s, "reminders", {"id": pid("rem4"), **reminder, "from": mads}) in (400, 403)
    print("OK: members remind other members; nobody else and nobody outside the group.")

    # FR-05-B: once per debtor per group every 24 hours, from the same member.
    assert post(s, "reminders", {"id": pid("rem5"), **reminder}) == 400, "Sofie again, at once"
    assert post(m, "reminders", {"id": pid("rem6"), **reminder, "from": mads}) == 200, "Mads may"
    assert post(s, "reminders", {"id": pid("rem7"), **reminder, "to": mads}) == 200, "another debtor"
    assert post(s, "reminders", {"id": pid("rem1"), **reminder}) == 400, "a resend is refused"
    print("OK: one reminder per debtor per group every 24 hours, counted per member.")

    e = login("emil@example.com")
    profile = {"user": emil, "name": "Emil B. Berg", "phone": "+4520000044"}
    assert post(e, "profile_changes", {"id": pid("pc1"), **profile}) == 200
    status, me = e.request("GET", f"/api/collections/users/records/{emil}")
    assert (me["name"], me["phone"]) == ("Emil B. Berg", "+4520000044"), me
    assert post(e, "profile_changes", {"id": pid("pc2"), **profile, "phone": "+4520000002"}) == 400
    assert post(e, "profile_changes", {"id": pid("pc3"), **profile, "user": sofie}) in (400, 403)
    status, me = e.request("GET", f"/api/collections/users/records/{emil}")
    assert me["phone"] == "+4520000044", "a refused change changes nothing"
    print("OK: you change your own name and phone, not someone else's, and not to a taken one.")


def expense_changes(admin_pb):
    """Editing and deleting an expense (1795700000), on a fresh expense in Roskilde."""
    roskilde = pid("groskilde")
    mads, sofie, emil = (pid(k) for k in ("mads", "sofie", "emil"))
    m, s = login("mads@example.com"), login("sofie@example.com")

    def expense(key):
        status, body = admin_pb.request("GET", f"/api/collections/expenses/records/{pid(key)}")
        assert status == 200, body
        return body

    def new_expense(key, method="even"):
        assert post(m, "expenses", {
            "id": pid(key), "group": roskilde, "creator": mads, "title": "Firewood",
            "amount_ore": 30000, "payer": mads, "method": method,
            "date": "2026-12-20 00:00:00.000Z", "participants": [mads, sofie, emil],
        }) == 200

    def change(pb, by, key, target, kind, **edit):
        return post(pb, "expense_changes", {
            "id": pid(key), "group": roskilde, "expense": pid(target), "by": by,
            "kind": kind, **edit,
        })

    new_expense("efire")
    edit = {
        "title": "Firewood and coal", "amount_ore": 36000, "payer": sofie,
        "date": "2026-12-21 00:00:00.000Z", "participants": [mads, sofie],
        "shares": {mads: 12000, sofie: 24000},
    }
    assert change(m, mads, "xedit1", "efire", "edit", **edit) == 200
    e = expense("efire")
    assert (e["title"], e["amount_ore"], e["payer"]) == ("Firewood and coal", 36000, sofie), e
    assert e["participants"] == [mads, sofie] and e["shares"] == {mads: 12000, sofie: 24000}, e
    assert e["date"].startswith("2026-12-21"), e
    print("OK: the creator edits an expense; the server applies it.")

    assert change(s, sofie, "xedit2", "efire", "edit", **edit) in (400, 403), "only the creator"
    assert change(m, mads, "xedit3", "efire", "edit", **{**edit, "amount_ore": 0}) == 400
    bad_shares = {**edit, "shares": {mads: 1, sofie: 2}}
    assert change(m, mads, "xedit4", "efire", "edit", **bad_shares) == 400
    outsider = {**edit, "participants": [mads, pid("oliver")], "shares": None}
    assert change(m, mads, "xedit5", "efire", "edit", **outsider) == 400
    assert change(m, mads, "xedit1", "efire", "edit", **edit) == 400, "a resend is refused"
    new_expense("espin", method="wheel")
    assert change(m, mads, "xedit6", "espin", "edit", **edit) == 400, "a spin can't be edited"
    assert expense("efire")["amount_ore"] == 36000
    print("OK: someone else's edit, a 0 amount, wrong shares, an outsider and a spin are refused.")

    # Mads pays Sofie his share: now the expense can't change any more.
    assert post(m, "payments", {
        "id": pid("pfire"), "group": roskilde, "expense": pid("efire"),
        "from": mads, "to": sofie, "amount_ore": 12000,
    }) == 200
    assert change(m, mads, "xdel1", "efire", "delete") == 400
    assert not expense("efire")["deleted"]

    new_expense("ecoal")
    assert change(m, mads, "xdel2", "ecoal", "delete") == 200
    assert expense("ecoal")["deleted"]
    assert login("emil@example.com").exists("expense_changes", pid("xdel2")), "members see it"
    assert post(login("emil@example.com"), "payments", {
        "id": pid("pcoal"), "group": roskilde, "expense": pid("ecoal"),
        "from": emil, "to": mads, "amount_ore": 10000,
    }) in (400, 403), "a deleted expense can't be paid"
    print("OK: a paid expense can't change; an unpaid one is deleted and can't be paid.")


def spins(admin_pb):
    """FR-07, 1795900000: consent, one server-side draw, decline and 24-hour fallbacks."""
    roskilde = pid("groskilde")
    mads, sofie, emil = (pid(k) for k in ("mads", "sofie", "emil"))
    m, s, e = (login(f"{k}@example.com") for k in ("mads", "sofie", "emil"))
    everyone = [mads, sofie, emil]

    def spin(key, participants=everyone, shares=None, **extra):
        return post(m, "spins", {
            "id": pid(key), "group": roskilde, "creator": mads, "title": "Firewood",
            "amount_ore": 30000, "date": "2026-12-20 00:00:00.000Z",
            "participants": participants, "shares": shares, "status": "pending", **extra,
        })

    def answer(pb, user, key, target, accept):
        return post(pb, "spin_responses", {
            "id": pid(key), "group": roskilde, "spin": pid(target), "user": user, "accept": accept,
        })

    def record(collection, key):
        status, body = admin_pb.request("GET", f"/api/collections/{collection}/records/{pid(key)}")
        assert status == 200, body
        return body

    assert spin("sp1") == 200
    assert record("spins", "sp1")["status"] == "pending"
    assert answer(m, mads, "an0", "sp1", True) == 400, "the creator has already agreed"
    assert answer(s, sofie, "an1", "sp1", True) == 200
    assert record("spins", "sp1")["status"] == "pending", "Emil hasn't answered"
    assert not admin_pb.exists("expenses", pid("sp1")), "a pending spin is no expense yet"
    assert answer(e, emil, "an2", "sp1", True) == 200
    done = record("spins", "sp1")
    assert done["status"] == "drawn" and done["winner"] in everyone, done
    bill = record("expenses", "sp1")
    assert (bill["method"], bill["payer"], bill["amount_ore"]) == ("wheel", done["winner"], 30000)
    assert answer(s, sofie, "an3", "sp1", True) == 400, "one answer each"
    assert record("spins", "sp1")["winner"] == done["winner"], "no re-spin"
    print("OK: once everyone agrees, the server draws once and the bill is the drawn person's.")

    assert spin("sp2") == 200
    assert answer(s, sofie, "an4", "sp2", False) == 200
    fell = record("spins", "sp2")
    assert (fell["status"], fell["reason"], fell["decliner"]) == ("fallback", "declined", sofie)
    bill = record("expenses", "sp2")
    assert (bill["method"], bill["payer"]) == ("even", mads), "the creator pays, split as chosen"
    assert answer(e, emil, "an5", "sp2", True) == 200, "a late answer is kept"
    assert record("spins", "sp2")["status"] == "fallback", "and changes nothing"
    print("OK: a decline falls back to the normal split, paid by the spin's creator.")

    assert spin("sp3") == 200
    # Ida joins Roskilde owing nothing, so only the undecided spin stands in the way.
    ida = pid("ida")
    status, body = m.request("POST", "/api/collections/group_changes/records", {
        "id": pid("gcsp1"), "group": roskilde, "by": mads, "kind": "add", "member": ida,
    })
    assert status == 200, body
    assert spin("sp3b", participants=[mads, ida]) == 200
    status, body = m.request("POST", "/api/collections/group_changes/records", {
        "id": pid("gcsp2"), "group": roskilde, "by": mads, "kind": "remove", "member": ida,
    })
    assert status == 400 and "spin" in json.dumps(body), body
    l = login("ida@example.com")
    assert answer(l, ida, "anl", "sp3b", False) == 200
    # Declined: a normal split Ida owes on now, so she still can't go until she pays.
    status, body = m.request("POST", "/api/collections/group_changes/records", {
        "id": pid("gcsp3"), "group": roskilde, "by": mads, "kind": "remove", "member": ida,
    })
    assert status == 400 and "spin" not in json.dumps(body), body
    print("OK: nobody on an undecided spin is removed from the group.")
    status, body = e.request("POST", "/api/splendit/spins/expire")
    assert status in (401, 403), "only superusers sweep"
    later = int(time.time() * 1000) + 25 * 60 * 60 * 1000
    status, body = admin_pb.request("POST", "/api/splendit/spins/expire", query={"now": later})
    assert status == 200 and body["expired"] == 1, body
    assert record("spins", "sp3")["reason"] == "timeout"
    assert record("expenses", "sp3")["payer"] == mads
    print("OK: a spin nobody fully agreed to within 24 hours falls back to the normal split.")

    assert spin("sp4", participants=[mads, pid("oliver")]) == 400, "only group members"
    assert spin("sp5", amount_ore=0) == 400
    assert spin("sp6", winner=sofie) in (400, 403), "the server picks the winner"
    assert spin("sp7", shares={mads: 1, sofie: 2, emil: 3}) == 400, "shares add up"
    assert post(login("oliver@example.com"), "spins", {
        "id": pid("sp8"), "group": roskilde, "creator": pid("oliver"), "title": "x",
        "amount_ore": 100, "participants": [mads, sofie], "status": "pending",
    }) in (400, 403), "not someone outside the group"
    # Mads's share is covered (0), so he can never be drawn.
    for i in range(8):
        key = f"spz{i}"
        assert spin(key, participants=[mads, sofie], shares={mads: 0, sofie: 30000}) == 200
        assert answer(s, sofie, f"anz{i}", key, True) == 200
        assert record("spins", key)["winner"] == sofie
    print("OK: bad spins are refused, and a share of 0 is never drawn.")


def jackpot(admin_pb):
    """FR-07 jackpot, 1796000000: the pot fills from paid shares, and the server draws it."""
    oliver, emil = pid("oliver"), pid("emil")
    o, e = login("oliver@example.com"), login("emil@example.com")
    pot = pid("gpot")

    def group():
        status, body = admin_pb.request("GET", f"/api/collections/groups/records/{pot}")
        assert status == 200, body
        return body

    def change(pb, by, key, amount_ore):
        status, body = pb.request("POST", "/api/collections/group_changes/records", {
            "id": pid(key), "group": pot, "by": by, "kind": "jackpot", "amount_ore": amount_ore,
        })
        return status, body

    def bill(key, payer, amount_ore, method="even"):
        pb = o if payer == oliver else e
        return post(pb, "expenses", {
            "id": pid(key), "group": pot, "creator": payer, "title": "Padel", "method": method,
            "amount_ore": amount_ore, "payer": payer, "participants": [oliver, emil],
        })

    def pay(key, expense, payer, to, amount_ore):
        pb = o if payer == oliver else e
        return post(pb, "payments", {
            "id": pid(key), "group": pot, "expense": pid(expense), "from": payer, "to": to,
            "amount_ore": amount_ore,
        })

    def ready(pb, user, key, round_):
        return post(pb, "jackpot_ready", {
            "id": pid(key), "group": pot, "user": user, "round": round_,
        })

    def jackpot_bills():
        status, body = admin_pb.request("GET", "/api/collections/expenses/records", query={
            "filter": f"group = '{pot}' && method = 'jackpot'", "sort": "created",
            "perPage": 200,
        })
        assert status == 200, body
        return body["items"]

    assert post(o, "groups", {
        "id": pot, "name": "Padel pot", "admin": oliver, "members": [oliver, emil],
        "jackpot_max": 99, "jackpot_pot": 99,
    }) == 200
    assert (group()["jackpot_max"], group()["jackpot_pot"]) == (0, 0), "the server starts it"
    assert change(e, emil, "jc0", 5000)[0] in (400, 403), "only the admin turns it on"
    assert change(o, oliver, "jc1", 5000)[0] == 200
    assert group()["jackpot_max"] == 5000
    status, _ = o.request("PATCH", f"/api/collections/groups/records/{pot}", {"jackpot_pot": 5000})
    assert status != 200 and group()["jackpot_pot"] == 0, "nobody fills the pot by hand"
    assert bill("ejfake", oliver, 1000, method="jackpot") == 400, "only the draw makes one"
    print("OK: only the admin turns the jackpot on, and only the server fills it.")

    assert bill("ej1", oliver, 60000) == 200
    assert pay("pj1", "ej1", emil, oliver, 30000) == 200
    assert (group()["jackpot_pot"], group()["jackpot_shares"]) == (3000, {emil: 3000})
    assert ready(e, emil, "jr0", 0) == 400, "not full yet"
    assert change(o, oliver, "jc2", 0)[0] == 400, "not off while it holds money"
    assert change(o, oliver, "jc3", 2000)[0] == 400, "not below what it holds"
    assert bill("ej2", emil, 40000) == 200
    assert pay("pj2", "ej2", oliver, emil, 20000) == 200
    g = group()
    assert (g["jackpot_pot"], g["jackpot_shares"]) == (5000, {emil: 3000, oliver: 2000}), g
    print("OK: each paid share adds 10% to the pot, up to the max.")

    status, body = o.request("POST", "/api/collections/group_changes/records", {
        "id": pid("jcrm"), "group": pot, "by": oliver, "kind": "remove", "member": emil,
    })
    assert status == 400 and "jackpot" in json.dumps(body), body
    assert ready(e, emil, "jr1", 1) == 400, "the round that is there now"
    assert ready(e, emil, "jr2", 0) == 200
    assert ready(e, emil, "jr3", 0) == 400, "once each"
    assert jackpot_bills() == [], "Oliver isn't ready yet"
    assert post(login("freja@example.com"), "jackpot_ready", {
        "id": pid("jrfreja"), "group": pot, "user": pid("freja"), "round": 0,
    }) in (400, 403), "not someone outside the group"
    assert ready(o, oliver, "jr4", 0) == 200
    [won] = jackpot_bills()
    winner = won["payer"]
    assert winner in (oliver, emil) and won["amount_ore"] == 5000, won
    assert won["shares"] == {emil: 3000, oliver: 2000}, "each owes what they put in"
    g = group()
    assert (g["jackpot_pot"], g["jackpot_shares"], g["jackpot_round"]) == (0, {}, 1), g
    assert g["jackpot_max"] == 5000, "a new pot starts"
    print("OK: when the pot is full and everyone is ready, the server draws once.")

    loser, owed = (emil, 3000) if winner == oliver else (oliver, 2000)
    status, body = (e if loser == emil else o).request(
        "POST", "/api/collections/payments/records", {
            "id": pid("pjback"), "group": pot, "expense": won["id"], "from": loser,
            "to": winner, "amount_ore": owed,
        })
    assert status == 200, body
    assert group()["jackpot_pot"] == 0, "paying back a win adds nothing"
    print("OK: paying back a jackpot win adds nothing to the next pot.")

    # Equal chance: with a 1 kr pot, twelve draws both win at least once (fails 1 in 2,048).
    assert change(o, oliver, "jc4", 100)[0] == 200
    winners = set()
    for i in range(12):
        # Two digits: pid pads with zeros, so "zbill1" and "zbill10" would be the same id.
        assert bill(f"zbill{i:02d}", oliver, 2000) == 200
        assert pay(f"zpay{i:02d}", f"zbill{i:02d}", emil, oliver, 1000) == 200
        assert ready(o, oliver, f"zro{i:02d}", 1 + i) == 200
        assert ready(e, emil, f"zre{i:02d}", 1 + i) == 200
        winners.add(jackpot_bills()[-1]["payer"])
    assert winners == {oliver, emil}, winners
    print("OK: every member can win the draw.")


def delete_group(admin_pb):
    """1796100000: the admin deletes a settled group; it is hidden and takes no more writes."""
    oliver, emil = pid("oliver"), pid("emil")
    o, e = login("oliver@example.com"), login("emil@example.com")
    gone = pid("gdel")

    def delete(pb, by, key):
        return pb.request("POST", "/api/collections/group_changes/records", {
            "id": pid(key), "group": gone, "by": by, "kind": "delete",
        })

    assert post(o, "groups", {
        "id": gone, "name": "Delete me", "admin": oliver, "members": [oliver, emil],
    }) == 200
    assert post(o, "expenses", {
        "id": pid("edel"), "group": gone, "creator": oliver, "title": "Balls", "method": "even",
        "amount_ore": 2000, "payer": oliver, "participants": [oliver, emil],
    }) == 200
    status, body = delete(o, oliver, "gd1")
    assert status == 400 and "settled up" in json.dumps(body), body
    assert delete(e, emil, "gd2")[0] in (400, 403), "only the admin"
    assert post(e, "payments", {
        "id": pid("pdel"), "group": gone, "expense": pid("edel"), "from": emil, "to": oliver,
        "amount_ore": 1000,
    }) == 200
    assert o.request("DELETE", f"/api/collections/groups/records/{gone}")[0] != 204, \
        "no hard delete past the checks"
    assert o.request("PATCH", f"/api/collections/groups/records/{gone}", {"deleted": True})[0] \
        != 200, "only through the change record"
    print("OK: a group can only be deleted by its admin, once everyone is settled up.")

    status, body = delete(o, oliver, "gd3")
    assert status == 200, body
    assert admin_pb.request("GET", f"/api/collections/groups/records/{gone}")[1]["deleted"]
    assert o.request("GET", f"/api/collections/groups/records/{gone}")[0] == 404
    status, body = e.request("GET", "/api/collections/groups/records")
    assert gone not in [g["id"] for g in body["items"]], "hidden from the members"
    status, body = e.request("GET", "/api/collections/group_changes/records", query={
        "filter": f"group = '{gone}' && kind = 'delete'",
    })
    assert status == 200 and len(body["items"]) == 1, "the others learn it was deleted"
    assert post(e, "messages", {
        "id": pid("mdel"), "group": gone, "from": emil, "text": "Still here?",
    }) == 400, "no more writes"
    assert post(o, "expenses", {
        "id": pid("edel2"), "group": gone, "creator": oliver, "title": "More", "method": "even",
        "amount_ore": 2000, "payer": oliver, "participants": [oliver, emil],
    }) == 400
    print("OK: a deleted group is hidden, keeps its history, and takes no more writes.")


# A 1x1 PNG, so the server can check the type and make a thumbnail.
PNG = bytes.fromhex(
    "89504e470d0a1a0a0000000d4948445200000001000000010806000000"
    "1f15c4890000000d49444154789c6360f8cfc0f01f0005fe02fedccc59e70000000049454e44ae426082"
)


def upload(pb, collection, fields, filename, data, mime):
    """A multipart create, as the app sends a photo."""
    boundary = "----splendit-check"
    parts = []
    for name, value in fields.items():
        parts.append(
            f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"\r\n\r\n{value}\r\n'
            .encode()
        )
    parts.append(
        f'--{boundary}\r\nContent-Disposition: form-data; name="photo"; filename="{filename}"\r\n'
        f"Content-Type: {mime}\r\n\r\n".encode() + data + b"\r\n"
    )
    parts.append(f"--{boundary}--\r\n".encode())
    req = urllib.request.Request(
        f"http://{ADDRESS}/api/collections/{collection}/records",
        data=b"".join(parts),
        method="POST",
    )
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    req.add_header("Authorization", pb.token)
    try:
        with urllib.request.urlopen(req, timeout=20) as res:
            return res.status, json.loads(res.read().decode())
    except urllib.error.HTTPError as e:
        return e.code, None


def profile_photos():
    """FR-01-B, 1795800000: a photo is a create-only record; people who share a group see it."""
    oliver, emil = pid("oliver"), pid("emil")
    o = login("oliver@example.com")
    status, body = upload(o, "profile_photos", {"id": pid("ph1"), "user": oliver}, "me.png", PNG,
                          "image/png")
    assert status == 200, body
    assert login("emil@example.com").exists("profile_photos", pid("ph1")), "padel: Emil sees it"
    # Freja shares no group with Oliver (and was removed from Roskilde above).
    assert not login("freja@example.com").exists("profile_photos", pid("ph1"))
    file_url = f"http://{ADDRESS}/api/files/profile_photos/{pid('ph1')}/{body['photo']}?thumb=200x200"
    with urllib.request.urlopen(file_url, timeout=10) as res:
        assert res.status == 200 and res.read()[:4] == PNG[:4]
    print("OK: a profile photo is uploaded and seen by the people who share a group.")

    status, _ = upload(o, "profile_photos", {"id": pid("ph2"), "user": emil}, "x.png", PNG,
                       "image/png")
    assert status in (400, 403), "not someone else's"
    status, _ = upload(o, "profile_photos", {"id": pid("ph3"), "user": oliver}, "x.txt",
                       b"not an image", "text/plain")
    assert status == 400, "only images"
    status, _ = upload(o, "profile_photos", {"id": pid("ph1"), "user": oliver}, "me.png", PNG,
                       "image/png")
    assert status == 400, "a resend is refused on its id"
    print("OK: nobody uploads someone else's photo, a non-image is refused, a resend is a no-op.")


def group_names(pb):
    status, body = pb.request("GET", "/api/collections/groups/records")
    assert status == 200, body
    return {g["name"] for g in body["items"]}


def stop(server):
    server.terminate()
    server.wait()


def users_rules(pb):
    status, body = pb.request("GET", "/api/collections/users")
    assert status == 200, body
    return body["listRule"], body["viewRule"]


def existing_server(start_rule):
    """Run 1795500000 on a server whose users rules are start_rule; return the rules after."""
    with tempfile.TemporaryDirectory() as data, tempfile.TemporaryDirectory() as older:
        for f in (BACKEND / "pb_migrations").glob("*.js"):
            if f.name < "1795500000":
                shutil.copy(f, older)
        server = start(data, older)
        try:
            pb = PocketBase(f"http://{ADDRESS}")
            pb.login_superuser("admin@example.com", PASSWORD)
            status, body = pb.request(
                "PATCH", "/api/collections/users", {"listRule": start_rule, "viewRule": start_rule}
            )
            assert status == 200, body
        finally:
            stop(server)
        server = start(data, BACKEND / "pb_migrations")
        try:
            pb = PocketBase(f"http://{ADDRESS}")
            pb.login_superuser("admin@example.com", PASSWORD)
            return users_rules(pb)
        finally:
            stop(server)


def main():
    with tempfile.TemporaryDirectory() as data:
        server = start(data, BACKEND / "pb_migrations")
        try:
            pb = PocketBase(f"http://{ADDRESS}")
            pb.login_superuser("admin@example.com", PASSWORD)
            seed(pb, PASSWORD)

            # Emil shares Roskilde with Mads, Sofie and Freja, and padel with Oliver and Mads.
            assert names_seen_by("emil@example.com") == {
                "Emil", "Mads", "Sofie", "Freja", "Oliver"
            }
            # Freja is only in Roskilde, so she must not see Oliver, Ida or Clara.
            assert names_seen_by("freja@example.com") == {"Freja", "Mads", "Sofie", "Emil"}
            print("OK: a fresh server works, and people only see those they share a group with.")

            edits_and_reminders(pb)
            expense_changes(pb)
            profile_photos()
            spins(pb)
            jackpot(pb)
            delete_group(pb)
        finally:
            stop(server)

    shipped = (
        "id = @request.auth.id || "
        "(@collection.groups.members.id ?= id && @collection.groups.members.id ?= @request.auth.id)"
    )
    after = existing_server(shipped)
    assert after[0] == after[1] and "members ?~ id" in after[0], json.dumps(after)
    print("OK: an existing server with the shipped rule gets the new rule.")

    by_hand = "@request.auth.id != ''"
    assert existing_server(by_hand) == (by_hand, by_hand)
    print("OK: an existing server with a rule changed by hand keeps it.")


if __name__ == "__main__":
    main()
