#!/usr/bin/env python3
"""One-command local fallback for mirroring the latest verified PROLOGUE release."""
import argparse
import getpass
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

REPO = "zanekkz/prologue-tv"
CERT = "fd40cccf6d8a6f6fea5c292a5c5f796ddbda5e387268ec7d377edb5b54cd7034"
TOOLS = Path(__file__).resolve().parent
SERVICE = "PROLOGUE Gitee mirror token"


def gh(*args):
    return subprocess.check_output(["gh", *args], text=True)


def keychain_token():
    if sys.platform != "darwin":
        return ""
    result = subprocess.run(["/usr/bin/security", "find-generic-password", "-s", SERVICE,
                             "-a", getpass.getuser(), "-w"], capture_output=True, text=True)
    return result.stdout.strip() if result.returncode == 0 else ""


def read_token():
    token = os.environ.get("GITEE_TOKEN") or keychain_token()
    if token:
        return token
    if not sys.stdin.isatty():
        raise SystemExit("Set GITEE_TOKEN in your own secure terminal before running.")
    if sys.platform == "darwin":
        choice = input("首次使用：是否将 Gitee 令牌存到 macOS 钥匙串，方便下次免输入？[y/N] ").strip().lower()
        if choice == "y":
            # -w LAST prompts for the value instead of placing it on the command line.
            print("请在系统提示中输入自己的 Gitee 个人令牌，不要粘贴到聊天里。", flush=True)
            subprocess.run(["/usr/bin/security", "add-generic-password",
                            "-s", SERVICE, "-a", getpass.getuser(), "-w"], check=True)
            token = keychain_token()
            if not token:
                raise SystemExit("未能读取钥匙串中的令牌。")
            return token
    return getpass.getpass("请输入 Gitee 个人令牌（不显示，仅此次使用）：").strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify-only", action="store_true", help="Check signed APKs without uploading anything.")
    args = parser.parse_args()
    release = json.loads(gh("api", f"repos/{REPO}/releases/latest"))
    tag = release["tag_name"]
    if release["draft"] or release["prerelease"] or not re.fullmatch(r"v\d+\.\d+\.\d+", tag):
        raise SystemExit("Latest is not a stable release.")
    version = tag[1:]
    sdk_root = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
                    or Path.home() / "Library/Android/sdk")
    sdk = sdk_root / "build-tools/36.0.0"
    if not (sdk / "apksigner").is_file() or not (sdk / "aapt2").is_file():
        raise SystemExit("Android SDK Build Tools 36.0.0 not found.")
    with tempfile.TemporaryDirectory(prefix="prologue-local-mirror-") as tmp:
        work = Path(tmp)
        apk64 = f"prologue-{version}-arm64-v8a.apk"
        apk32 = f"prologue-{version}-armeabi-v7a.apk"
        print(f"Checking publicly released {tag} from GitHub...", flush=True)
        subprocess.run(["gh", "release", "download", tag, "--repo", REPO, "--dir", tmp,
                        "--pattern", apk64, "--pattern", apk32, "--pattern", "updates.json"], check=True)
        published = json.loads((work / "updates.json").read_bytes())
        if published["applicationId"] != "dev.prologue" or published["versionName"] != version:
            raise SystemExit("GitHub manifest identity mismatch.")
        (work / "notes.txt").write_text(published["notes"], encoding="utf-8")
        base = f"https://github.com/{REPO}/releases/download/{tag}"
        generated = subprocess.check_output([sys.executable, str(TOOLS / "update-manifest.py"),
            "--sdk-tools", str(sdk), "--version", version, "--code", str(published["versionCode"]),
            "--notes", str(work / "notes.txt"), "--certificate", CERT,
            "--arm64", str(work / apk64), "--armv7", str(work / apk32),
            "--arm64-github", f"{base}/{apk64}", "--armv7-github", f"{base}/{apk32}"])
        verified = json.loads(generated)
        if verified != published:
            raise SystemExit("Verified APK manifest differs from published manifest.")
        (work / "updates.json").write_bytes(generated)
        print("Two APKs and signing identity verified.", flush=True)
        if args.verify_only:
            return
        active_runs = json.loads(gh("run", "list", "--repo", REPO, "--workflow",
                                  "release-update-manifest.yml", "--limit", "20",
                                  "--json", "status,url"))
        if any(r["status"] in {"queued", "in_progress", "waiting", "requested", "pending"} for r in active_runs):
            raise SystemExit("GitHub 同步任务仍在运行，避免同时上传。请等任务结束后再运行本机备用流程。")
        token = read_token()
        if not token:
            raise SystemExit("No Gitee token supplied.")
        env = dict(os.environ, TAG=tag, RELEASE_WORK=tmp, GITEE_TOKEN=token)
        subprocess.run([sys.executable, str(TOOLS / "mirror-release.py")], env=env, check=True)


if __name__ == "__main__":
    main()
