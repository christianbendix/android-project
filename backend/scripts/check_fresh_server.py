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
        [PB, "serve", "--http", ADDRESS, "--hooksDir", str(BACKEND / "pb_hooks"), *dirs]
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
    assert change(m, mads, "cremove1", "remove", "Freja Dahl", freja) == 200
    assert freja not in group()["members"]
    f = login("freja@example.com")
    assert "Roskilde 2027" not in group_names(f)
    status, _ = f.request("GET", f"/api/collections/group_changes/records/{pid('cremove1')}")
    assert status == 200, "the person removed can read the change that removed them"
    print("OK: the admin renames the group and adds and removes members.")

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
