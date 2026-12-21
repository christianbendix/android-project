#!/usr/bin/env python3
"""Check that a brand-new server can be built from this repo and shows the right people.

Starts PocketBase with an empty data folder, seeds it, and checks who each user can see.
Needs `pocketbase` on the PATH (or in PB_BIN). Never touches a real server.

    python3 backend/scripts/check_fresh_server.py
"""

import os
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


def main():
    with tempfile.TemporaryDirectory() as data:
        dirs = ["--dir", data, "--migrationsDir", str(BACKEND / "pb_migrations")]
        subprocess.run(
            [PB, "superuser", "upsert", "admin@example.com", PASSWORD, *dirs], check=True
        )
        server = subprocess.Popen(
            [PB, "serve", "--http", ADDRESS, "--hooksDir", str(BACKEND / "pb_hooks"), *dirs]
        )
        try:
            for _ in range(50):
                assert server.poll() is None, "PocketBase stopped: see the error above."
                try:
                    urllib.request.urlopen(f"http://{ADDRESS}/api/health", timeout=1)
                    break
                except OSError:
                    time.sleep(0.2)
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
            server.terminate()
            server.wait()
    print("OK: a fresh server works, and people only see those they share a group with.")


if __name__ == "__main__":
    main()
