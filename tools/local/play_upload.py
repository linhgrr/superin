"""The Play upload step of .github/workflows/deploy-store.yml, for running it from this machine.

    python tools/local/play_upload.py next-code
    python tools/local/play_upload.py upload <versionCode> <versionName> <aab> <mapping.txt>

next-code prints the highest versionCode Play has seen plus one. upload ships the bundle and its R8 mapping
to the internal track as a completed release. The key is the superin-play-billing service account (it has
"Release apps to testing tracks"); its path is SUPERIN_PLAY_SA, default server/secrets/play-billing-sa.json.
"""

import os
import sys

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

PACKAGE = "com.superin.app"
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PACKAGE}"
UPLOAD = f"https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/{PACKAGE}"


def session() -> AuthorizedSession:
    path = os.environ.get("SUPERIN_PLAY_SA", "server/secrets/play-billing-sa.json")
    creds = service_account.Credentials.from_service_account_file(
        path, scopes=["https://www.googleapis.com/auth/androidpublisher"]
    )
    return AuthorizedSession(creds)


def ok(resp):
    if resp.status_code >= 400:
        sys.exit(f"{resp.request.method} {resp.url.split('?')[0]} -> {resp.status_code}: {resp.text[:500]}")
    return resp.json() if resp.content else {}


def next_code(s: AuthorizedSession) -> int:
    edit = ok(s.post(f"{API}/edits"))["id"]
    try:
        bundles = ok(s.get(f"{API}/edits/{edit}/bundles")).get("bundles", [])
        return max((b["versionCode"] for b in bundles), default=1000) + 1
    finally:
        s.delete(f"{API}/edits/{edit}")


def upload(s: AuthorizedSession, code: int, name: str, aab: str, mapping: str) -> None:
    edit = ok(s.post(f"{API}/edits"))["id"]
    with open(aab, "rb") as f:
        bundle = ok(
            s.post(
                f"{UPLOAD}/edits/{edit}/bundles?uploadType=media",
                data=f,
                headers={"Content-Type": "application/octet-stream"},
                timeout=600,
            )
        )
    if bundle["versionCode"] != code:
        sys.exit(f"Play read versionCode {bundle['versionCode']}, expected {code}")
    with open(mapping, "rb") as f:
        ok(
            s.post(
                f"{UPLOAD}/edits/{edit}/apks/{code}/deobfuscationFiles/proguard?uploadType=media",
                data=f,
                headers={"Content-Type": "application/octet-stream"},
                timeout=600,
            )
        )
    release = {"name": name, "versionCodes": [str(code)], "status": "completed"}
    ok(s.put(f"{API}/edits/{edit}/tracks/internal", json={"track": "internal", "releases": [release]}))
    ok(s.post(f"{API}/edits/{edit}:commit"))
    print(f"versionCode {code} ({name}) is live on the internal track")


if __name__ == "__main__":
    cmd = sys.argv[1:2]
    if cmd == ["next-code"]:
        print(next_code(session()))
    elif cmd == ["upload"] and len(sys.argv) == 6:
        upload(session(), int(sys.argv[2]), sys.argv[3], sys.argv[4], sys.argv[5])
    else:
        sys.exit(__doc__)
