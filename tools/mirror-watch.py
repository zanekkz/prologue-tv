#!/usr/bin/env python3
"""Local, repo-scoped release mirror watcher. Never fetch or execute remote code automatically."""
import argparse
import fcntl
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

REPO="zanekkz/prologue-tv"
PUBLIC_GITEE="https://gitee.com"
API=PUBLIC_GITEE+"/api/v5/repos/"+REPO
TAG_RE=re.compile(r"v\d+\.\d+\.\d+")

def gh_json(*args):
    return json.loads(subprocess.check_output(["gh",*args],text=True,timeout=30))

def public_json(url):
    return json.loads(subprocess.check_output(["curl","--disable","--fail","--silent","--show-error",
        "--max-time","25","--location","--proto-redir","=https",url],timeout=30))

def stable_release(release):
    return not release["draft"] and not release["prerelease"] and bool(TAG_RE.fullmatch(release["tag_name"]))

def manifest_matches(published,mirror,tag,attachments):
    if not isinstance(mirror,dict):return False
    if any(mirror.get(k)!=published.get(k) for k in ("applicationId","versionName","versionCode","notes")):return False
    if mirror.get("applicationId")!="dev.prologue" or tag!="v"+mirror.get("versionName",""):return False
    names={a["name"]:a.get("size") for a in attachments}
    for abi in ("arm64-v8a","armeabi-v7a"):
        a=published.get("apks",{}).get(abi,{})
        b=mirror.get("apks",{}).get(abi,{})
        name=f"prologue-{tag[1:]}-{abi}.apk"
        if not a or any(a.get(k)!=b.get(k) for k in ("sha256","size","github","versionName")):return False
        if b.get("gitee")!=f"{PUBLIC_GITEE}/{REPO}/releases/download/{tag}/{name}" or names.get(name)!=a.get("size"):return False
    return all(name in names for name in ("SHA256SUMS.txt","updates.json"))

def load_token(path):
    # Existing user-owned RTF only; no other credential file is searched.
    if not path.is_file():
        candidates=[p for p in path.parent.glob("*.rtf") if "prologue release sync" in p.name.lower() and ("令牌" in p.name or "token" in p.name.lower())]
        if len(candidates)!=1:raise RuntimeError("Configured Gitee credential file unavailable")
        path=candidates[0]
    text=subprocess.check_output(["textutil","-convert","txt","-stdout",str(path)],text=True)
    entries=[]
    for line in text.splitlines():
        line=line.strip()
        if re.fullmatch(r"[A-Za-z0-9._~-]{24,180}",line):entries.append(line)
        else:
            m=re.search(r"(?i)(?:token|令牌|access_token)\s*[=:：]\s*([A-Za-z0-9._~-]{24,180})\s*$",line)
            if m:entries.append(m.group(1))
    entries=list(dict.fromkeys(entries))
    if len(entries)!=1:raise RuntimeError("Gitee credential file does not contain exactly one supported token")
    return entries[0]

def main():
    p=argparse.ArgumentParser()
    p.add_argument("--credential-file",type=Path,required=True)
    p.add_argument("--state-dir",type=Path,required=True)
    p.add_argument("--force",action="store_true")
    p.add_argument("--check-only",action="store_true")
    args=p.parse_args()
    args.state_dir.mkdir(parents=True,exist_ok=True,mode=0o700)
    with (args.state_dir/"watch.lock").open("a+") as lock:
        try:fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB)
        except BlockingIOError:
            print("Mirror check already running",flush=True);return
        release=gh_json("api",f"repos/{REPO}/releases/latest")
        if not stable_release(release):raise RuntimeError("Latest release is not stable")
        tag=release["tag_name"]
        required_names={"updates.json","SHA256SUMS.txt",f"prologue-{tag[1:]}-arm64-v8a.apk",f"prologue-{tag[1:]}-armeabi-v7a.apk"}
        if not required_names <= {a["name"] for a in release["assets"]}:
            print("Waiting for signed Release assets and manifest",flush=True);return
        published=gh_json("release","download",tag,"--repo",REPO,"--pattern","updates.json","--output","-")
        mirror=public_json(f"{PUBLIC_GITEE}/{REPO}/raw/main/updates-android.json")
        if mirror.get("versionCode",0)>published.get("versionCode",0):
            raise RuntimeError("Refusing to downgrade the Gitee update source")
        if mirror.get("versionCode")==published.get("versionCode") and mirror.get("versionName")==published.get("versionName"):
            release_gitee=public_json(f"{API}/releases/tags/{tag}")
            attachments=public_json(f"{API}/releases/{int(release_gitee['id'])}/attach_files")
            if manifest_matches(published,mirror,tag,attachments) and not args.force:
                print(f"{tag}: Gitee APKs and update manifest already synchronized",flush=True);return
        if args.check_only:
            print(f"{tag}: mirror requires work; check-only stops before credentials/writes",flush=True);return
        state_path=args.state_dir/"attempt.json"
        state=json.loads(state_path.read_text()) if state_path.exists() else {}
        now=time.time()
        if not args.force and state.get("tag")==tag and now-state.get("time",0)<1800:
            print(f"{tag}: cooldown after prior attempt; will try later",flush=True);return
        state_path.write_text(json.dumps({"tag":tag,"time":now}))
        state_path.chmod(0o600)
        env=dict(os.environ,GITEE_TOKEN=load_token(args.credential_file))
        env.pop("GH_DEBUG",None)
        subprocess.run([sys.executable,str(Path(__file__).resolve().with_name("mirror-local.py"))],env=env,check=True)
        print(f"{tag}: signed mirror complete",flush=True)

if __name__=="__main__":
    main()
