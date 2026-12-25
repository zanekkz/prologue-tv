"""Mirror verified production assets only. Never replace a published file."""
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import time

import requests

from gitee_upload import upload_attachment

repo = "zanekkz/prologue-tv"
api = "https://gitee.com/api/v5"
tag = os.environ["TAG"]
work = Path(os.environ["RELEASE_WORK"])
token = os.environ.pop("GITEE_TOKEN")
if not token or not re.fullmatch(r"v\d+\.\d+\.\d+", tag):
    raise SystemExit("Missing Gitee secret or invalid tag")


def gh(path, payload=None):
    args = ["gh", "api", f"repos/{repo}/{path}"]
    if payload:
        args.extend(["--method", "PUT", "--input", "-"])
    return json.loads(subprocess.check_output(
        args, input=json.dumps(payload).encode() if payload else None))


def latest():
    release = gh("releases/latest")
    if release["tag_name"] != tag or release["draft"] or release["prerelease"]:
        raise SystemExit("Only the latest stable release may update the mirror")
    return release


def gitee(path, *, data=None, optional=False):
    for attempt in range(4):
        try:
            r = requests.request("POST" if data else "GET", api + path,
                                 headers={"Authorization": "token " + token},
                                 data=data, timeout=(10, 100), allow_redirects=False)
            if optional and r.status_code == 404:
                return None
            if 200 <= r.status_code < 300:
                return r.json() if r.content else None
            print(f"Gitee API {path}: HTTP {r.status_code}", flush=True)
            if data or r.status_code < 500:
                raise RuntimeError(f"Gitee {path}: HTTP {r.status_code}")
        except requests.RequestException as exc:
            # Do not log raw exception strings or headers that might contain credentials.
            print(f"Gitee API {path}: {type(exc).__name__}", flush=True)
            if data:
                raise ConnectionError(f"Gitee write interrupted ({type(exc).__name__})") from None
        time.sleep(3 * (attempt + 1))
    raise RuntimeError(f"Gitee unavailable: {path}")


def verify(url, expected):
    for attempt in range(5):
        try:
            response = requests.get(url, timeout=(12, 100))
            if response.status_code == 200 and response.content == expected:
                print("Verified", url, flush=True)
                return
            print(f"Download verification attempt {attempt + 1}: "
                  f"HTTP={response.status_code} bytes={len(response.content)}", flush=True)
        except requests.RequestException as exc:
            print(f"Download verification attempt {attempt + 1}: {type(exc).__name__}", flush=True)
        time.sleep(5 * (attempt + 1))
    raise RuntimeError(f"Anonymous download mismatch or unavailable: {url}")


release = latest()
prefix = f"/repos/{repo}"
account = gitee("/user")
if account["id"] != gitee(prefix)["owner"]["id"]:
    raise SystemExit("Gitee token must belong to the repository owner")
print("Authenticated Gitee owner verified", flush=True)
version = tag[1:]
manifest = json.loads((work / "updates.json").read_bytes())
names = {a["name"] for a in release["assets"]}
files = {}
for abi, item in manifest["apks"].items():
    name = f"prologue-{version}-{abi}.apk"
    files[name] = (work / name).read_bytes()
    item["gitee"] = f"https://gitee.com/{repo}/releases/download/{tag}/{name}"
for name in [f"PROLOGUE-{version}-licenses.zip", f"PROLOGUE-{version}-source.zip", "SHA256SUMS.txt"]:
    if name in names:
        files[name] = subprocess.check_output(["gh", "release", "download", tag,
            "--repo", repo, "--pattern", name, "--output", "-"])
checksummed = set()
for line in files.get("SHA256SUMS.txt", b"").decode().splitlines():
    digest, name = line.split()
    name = name.removeprefix("./")
    if name not in files or name in checksummed or hashlib.sha256(files[name]).hexdigest() != digest:
        raise RuntimeError(f"Invalid release checksums for {name}")
    checksummed.add(name)
if "SHA256SUMS.txt" in files and not all(
    f"prologue-{version}-{abi}.apk" in checksummed for abi in manifest["apks"]
):
    raise RuntimeError("Release checksums missing APK")
published = json.loads(subprocess.check_output(["gh", "release", "download", tag,
    "--repo", repo, "--pattern", "updates.json", "--output", "-"]))
for key in ("applicationId", "versionName", "versionCode"):
    if published[key] != manifest[key]:
        raise RuntimeError("GitHub manifest identity mismatch")
for abi, apk in manifest["apks"].items():
    if any(published["apks"][abi][k] != apk[k] for k in ("size", "sha256", "github", "versionName")):
        raise RuntimeError("GitHub manifest APK mismatch")
manifest["notes"] = published["notes"]
content = (json.dumps(manifest, ensure_ascii=False, indent=2) + "\n").encode()
files["updates.json"] = content
path = "contents/updates-android.json"
old = gh(path)
previous = base64.b64decode(old["content"])
if json.loads(previous)["versionCode"] >= manifest["versionCode"] and previous != content:
    raise SystemExit("Blocked downgrade or changed manifest at same build number")

# Wait for Gitee Pull to replicate the exact tag before creating a release.
commit = gh(f"commits/{tag}")["sha"]
for i in range(18):
    tags = gitee(prefix + "/tags?per_page=100")
    if any(t["name"] == tag and t["commit"]["sha"] == commit for t in tags):
        break
    time.sleep(10)
else:
    raise SystemExit("Gitee tag missing or stale; retry after Pull sync")
endpoint = prefix + "/releases"
mirror = gitee(endpoint + "/tags/" + tag, optional=True)
if not mirror:
    mirror = gitee(endpoint, data=dict(tag_name=tag, target_commitish=commit,
        name=release["name"] or tag, body=release["body"], prerelease="false"))
if mirror["tag_name"] != tag or mirror["prerelease"]:
    raise RuntimeError("Unexpected Gitee release")
release_id = int(mirror["id"])
attachment_endpoint = f"{endpoint}/{release_id}/attach_files"


def uploaded_names():
    return {a["name"] for a in gitee(attachment_endpoint)}


existing = uploaded_names()
for name, blob in files.items():
    for attempt in range(3):
        if name in existing:
            break
        print("Uploading", name, attempt + 1, flush=True)
        try:
            upload_attachment(api, repo, token, release_id, name, blob)
        except ConnectionError as exc:
            # A lost response can still mean the server stored the attachment.
            print(str(exc), flush=True)
            time.sleep(5 * (attempt + 1))
        else:
            # A 2xx response acknowledges the upload; do not POST twice
            # while the public download propagates.
            break
        refreshed = gitee(endpoint + "/tags/" + tag)
        if refreshed["id"] != mirror["id"]:
            raise RuntimeError("Gitee release changed during upload")
        existing = uploaded_names()
    else:
        if name not in existing:
            raise RuntimeError(f"Gitee upload exhausted three transport attempts: {name}")
    # Check the actual binary independently; never advance the manifest if
    # there is no usable attachment, even when an API request returned 2xx.
    verify(f"https://gitee.com/{repo}/releases/download/{tag}/{name}", blob)

latest()
if previous != content:
    gh(path, dict(branch="main", sha=old["sha"], message=f"Mirror Android updates for {tag}",
                  content=base64.b64encode(content).decode()))
else:
    print("Manifest unchanged; no commit needed")
verify(f"https://gitee.com/{repo}/raw/main/updates-android.json", content)
