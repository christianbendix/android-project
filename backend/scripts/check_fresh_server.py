#!/usr/bin/env python3
"""Check that a brand-new server can be built from this repo and shows the right people.

Starts PocketBase with an empty data folder, seeds it, and checks who each user can see.
Then checks what 1795500000 does on a server that already exists: it upgrades the rule we
shipped, and leaves a rule that was changed by hand alone.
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
from seed_demo import PocketBase, seed  # noqa: E402

BACKEND = Path(__file__).resolve().parent.parent
PB = os.environ.get("PB_BIN", "pocketbase")
ADDRESS = "127.0.0.1:8099"
PASSWORD = "local-check-only"


def names_seen_by(email):
    pb = PocketBase(f"http://{ADDRESS}")
    status, body = pb.request(
        "POST",
        "/api/collections/users/auth-with-password",
        {"identity": email, "password": PASSWORD},
    )
    assert status == 200, body
    pb.token = body["token"]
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
        finally:
            stop(server)
    print("OK: a fresh server works, and people only see those they share a group with.")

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
