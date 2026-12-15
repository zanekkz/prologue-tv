#!/usr/bin/env python3
"""Generate the shared manifest from two already-signed ABI APKs."""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path
from urllib.parse import urlsplit

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("--sdk-tools", required=True, type=Path)
parser.add_argument("--version", required=True)
parser.add_argument("--code", required=True, type=int)
parser.add_argument("--notes", required=True, type=Path)
parser.add_argument("--certificate", required=True, help="Expected signer certificate SHA-256")
for arch in ("arm64", "armv7"):
    parser.add_argument("--" + arch, required=True, type=Path)
    for host in ("github", "gitee"):
        parser.add_argument("--" + arch + "-" + host, required=host == "github")
args = parser.parse_args()
manifest = dict(applicationId="dev.prologue", versionCode=args.code, versionName=args.version,
                notes=args.notes.read_text(encoding="utf-8"), apks={})
for arch, abi in (("arm64", "arm64-v8a"), ("armv7", "armeabi-v7a")):
    apk = getattr(args, arch)
    def sdk(tool, *options):
        return subprocess.check_output([str(args.sdk_tools / tool), *options, str(apk)], text=True)
    signature = sdk("apksigner", "verify", "--print-certs")
    certificates = re.findall(r"certificate SHA-256 digest: ([0-9a-f]+)", signature)
    if certificates != [args.certificate.lower()]:
        parser.error(f"Unexpected certificate for {abi}")
    metadata = sdk("aapt2", "dump", "badging")
    version_name = f"{args.version}-{abi}"
    if not metadata.startswith(
        f"package: name='dev.prologue' versionCode='{args.code}' versionName='{version_name}'"
    ):
        parser.error(f"Unexpected package or version for {abi}")
    urls = {"github": getattr(args, f"{arch}_github")}
    mirror = getattr(args, f"{arch}_gitee")
    if mirror:
        urls["gitee"] = mirror
    if any(urlsplit(url).scheme != "https" or not urlsplit(url).hostname for url in urls.values()):
        parser.error("Download URLs must use HTTPS")
    with apk.open("rb") as handle:
        digest = hashlib.file_digest(handle, "sha256").hexdigest()
    manifest["apks"][abi] = dict(versionName=version_name, size=apk.stat().st_size, sha256=digest, **urls)
print(json.dumps(manifest, ensure_ascii=False, indent=2))
