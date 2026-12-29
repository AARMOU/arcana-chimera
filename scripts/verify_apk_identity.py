#!/usr/bin/env python3
"""Fail unless an APK really is the given build: package, name under the icon, and the version in its diagnostic report.
Usage: verify_apk_identity.py APK SHORT_COMMIT "BUILD STRING"   (needs the Android SDK's aapt2)
"""
import glob, os, subprocess, sys, zipfile

apk, commit, build = sys.argv[1:4]
sdk = os.environ.get("ANDROID_HOME", "/usr/local/lib/android/sdk")
tools = sorted(glob.glob(f"{sdk}/build-tools/*/aapt2"))
if not tools:
    sys.exit("::error::aapt2 not found")
badging = subprocess.run([tools[-1], "dump", "badging", apk], capture_output=True, text=True, check=True).stdout
for want in (f"package: name='org.arcanachimera.arcanaforge.t{commit}'", f"application-label:'Arcana {commit}'"):
    if want not in badging:
        sys.exit(f"::error::{apk}: expected {want}; got:\n" + "\n".join(badging.splitlines()[:12]))
with zipfile.ZipFile(apk) as z:
    if not any(build.encode() in z.read(n) for n in z.namelist() if n.endswith(".dex")):
        sys.exit(f"::error::{apk} doesn't contain build {build}")
print(f"VERIFIED: {os.path.basename(apk)} is build {build}, installed as 'Arcana {commit}'")
