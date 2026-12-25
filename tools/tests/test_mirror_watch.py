import importlib.util
from pathlib import Path
import unittest
spec=importlib.util.spec_from_file_location("mirror_watch",Path(__file__).resolve().parents[1]/"mirror-watch.py")
watch=importlib.util.module_from_spec(spec);spec.loader.exec_module(watch)

class WatchTests(unittest.TestCase):
    def test_stable_only(self):
        self.assertTrue(watch.stable_release({"draft":False,"prerelease":False,"tag_name":"v1.0.7"}))
        self.assertFalse(watch.stable_release({"draft":True,"prerelease":False,"tag_name":"v1.0.7"}))
    def test_skip_only_verified_metadata(self):
        from copy import deepcopy
        a={"applicationId":"dev.prologue","versionName":"1.0.7","versionCode":24,"notes":"test","apks":{}}
        b=deepcopy(a);files=[{"name":"updates.json"},{"name":"SHA256SUMS.txt"}]
        for abi in ("arm64-v8a","armeabi-v7a"):
            name=f"prologue-1.0.7-{abi}.apk"
            m={"sha256":"a"*64,"size":100,"github":"https://github.com/example/"+name,"versionName":"1.0.7"}
            a["apks"][abi]=m;b["apks"][abi]=dict(m,gitee=f"https://gitee.com/{watch.REPO}/releases/download/v1.0.7/{name}")
            files.append({"name":name,"size":100})
        self.assertTrue(watch.manifest_matches(a,b,"v1.0.7",files))
        self.assertFalse(watch.manifest_matches(a,b,"v1.0.7",files[:-1]))
        b["versionCode"]=23
        self.assertFalse(watch.manifest_matches(a,b,"v1.0.7",files))
