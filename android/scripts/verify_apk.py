#!/usr/bin/env python3
"""Inspect APK packaging/signature/ELF alignment without installing or running it."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def main():
    if not __debug__:
        raise SystemExit('Verification requires Python assertions enabled')
    sdk = Path(os.environ.get("ANDROID_HOME") or Path.home() / "Library/Android/sdk")
    build_tools = sdk / "build-tools/36.0.0"
    ndk = sdk / "ndk/30.0.16248370"
    host = "darwin-x86_64" if os.uname().sysname == "Darwin" else "linux-x86_64"
    tools = ndk / "toolchains/llvm/prebuilt" / host / "bin"
    parser=argparse.ArgumentParser();parser.add_argument("--apk",default="app/build/outputs/apk/debug/app-debug.apk");parser.add_argument("--require-release",action="store_true")
    parser.add_argument("--signer-sha256")
    parser.add_argument("--variant", choices=("release", "stable"), default="release")
    args=parser.parse_args()
    package = "io.github.r1x1.concertina"
    apk=ROOT / args.apk
    env = os.environ.copy()
    studio = Path("/Applications/Android Studio.app/Contents/jbr/Contents/Home")
    if studio.exists(): env["JAVA_HOME"] = str(studio)

    def run(args):
        return subprocess.run([str(a) for a in args], check=True, capture_output=True, text=True, env=env).stdout

    signature = run([build_tools / "apksigner", "verify", "--verbose", "--print-certs", apk])
    if args.require_release:
        assert args.signer_sha256, "Release verification needs the expected signing certificate"
        signers = re.findall(r"(?im)^.*?certificate SHA-256 digest: ([0-9a-f]+)$", signature)
        assert signers == [args.signer_sha256.lower()], "Unexpected APK signer"
    run([build_tools / "zipalign", "-c", "-P", "16", "-v", "4", apk])
    badging = run([build_tools / "aapt", "dump", "badging", apk])
    version_name = re.search(r"(?m)^package: .*versionName='([^']*)'", badging).group(1)
    version_code = int(re.search(r"(?m)^package: .*versionCode='([0-9]+)'", badging).group(1))
    label = re.search(r"(?m)^application-label:'([^']*)'$", badging).group(1)
    assert label == "Concertina", label
    if args.require_release:
        channel = "stable" if args.variant == "stable" else "development"
        assert version_name.endswith(f"-{channel}"), version_name
    expected = {f"Java_io_github_r1x1_concertina_NativeBridge_{name}" for name in ["create", "command", "poll", "awaitUpdate", "readUpdate", "destroy", "uploadCreate", "uploadPoll", "uploadDestroy", "downloadCreate", "downloadPoll", "downloadDestroy", "probeServer", "forwardCreate", "forwardPoll", "forwardDestroy", "networkCommand"]}
    expected_compression = zipfile.ZIP_DEFLATED if args.require_release else zipfile.ZIP_STORED
    libraries = []
    profiles = []
    with zipfile.ZipFile(apk) as archive, tempfile.TemporaryDirectory(prefix="rex-apk-") as temporary:
        for name in archive.namelist():
            if name.startswith("assets/dexopt/"):profiles.append({"name":name,"bytes":archive.getinfo(name).file_size})
            if not name.startswith("lib/") or not name.endswith(".so"): continue
            assert name.startswith("lib/arm64-v8a/"), name
            path = Path(temporary) / Path(name).name
            path.write_bytes(archive.read(name))
            assert "AArch64" in run([tools / "llvm-readelf", "-h", path]), name
            headers = run([tools / "llvm-readelf", "-lWd", path])
            alignments = [int(line.split()[-1], 16) for line in headers.splitlines() if line.strip().startswith("LOAD ")]
            assert alignments and all(value >= 16384 for value in alignments), (name, alignments)
            assert not re.search(r"\(NEEDED\).*\[libc\+\+_shared\.so\]", headers), f"Unexpected C++ runtime dependency: {name}"
            if name.endswith("libconcertina_android.so"):
                symbols = run([tools / "llvm-nm", "-D", "--defined-only", path])
                assert all(symbol in symbols for symbol in expected), "missing JNI export"
            if args.require_release and name.endswith("libconcertina_network.so"):
                build_info = run(["go", "version", "-m", path]).splitlines()
                assert any(line.strip() == "build\t-tags=ts_omit_logtail" for line in build_info), "Go log uploads must be compiled out"
            assert archive.getinfo(name).compress_type == expected_compression, f"Unexpected native library compression: {name}"
            libraries.append({"name": name, "bytes": path.stat().st_size, "load_alignment": min(alignments)})
    if args.require_release:
        assert {Path(item["name"]).name for item in libraries} == {
            "libandroidx.graphics.path.so", "libconcertina_android.so", "libconcertina_network.so",
        }, libraries
    assert any(item["name"].endswith("libconcertina_android.so") for item in libraries)
    assert any(item["name"].endswith("libconcertina_network.so") for item in libraries)
    analyzers = sorted((sdk / "cmdline-tools").glob("*/bin/apkanalyzer"))
    manifest = run([analyzers[-1], "manifest", "print", apk])
    if args.require_release:
        assert 'android:usesCleartextTraffic="false"' in manifest
        assert 'android:allowBackup="false"' in manifest
        android = "{http://schemas.android.com/apk/res/android}"
        root = ET.fromstring(manifest)
        assert root.attrib["package"] == package, root.attrib["package"]
        application = root.find("application")
        for provider in application.findall("provider"):
            for authority in provider.attrib[android + "authorities"].split(";"):
                assert authority.startswith(package + "."), authority
        assert application.get(android + "extractNativeLibs", "true") == "true", "Release installer must extract the compressed native libraries"
        expected_permissions = {
            "android.permission." + name for name in (
                "INTERNET", "ACCESS_LOCAL_NETWORK", "ACCESS_NETWORK_STATE", "POST_NOTIFICATIONS",
                "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_CONNECTED_DEVICE", "CHANGE_NETWORK_STATE")
        } | {f"{package}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
        requested = {n.get(android + "name") for n in root if n.tag.startswith("uses-permission")}
        assert requested == expected_permissions, requested ^ expected_permissions
        def component_class(name):
            if name.startswith("."):
                return root.attrib["package"] + name
            if "." not in name:
                return root.attrib["package"] + "." + name
            return name

        public_components = {
            (n.tag, component_class(n.attrib[android + "name"]), n.get(android + "permission"))
            for n in application if n.get(android + "exported") == "true"
        }
        assert public_components == {
            ("activity", "io.github.r1x1.concertina.MainActivity", None),
            ("activity", "io.github.r1x1.concertina.ShareActivity", None),
            ("receiver", "androidx.profileinstaller.ProfileInstallReceiver", "android.permission.DUMP"),
        }, public_components
    debuggable='android:debuggable="true"' in manifest
    if args.require_release:
        assert not debuggable,"Release must not be debuggable"
        assert any(item["name"]=="assets/dexopt/baseline.prof" and item["bytes"]>0 for item in profiles),"Missing baseline profile"
    permissions = re.findall(r'<uses-permission[^>]*android:name="([^"]+)"', manifest)
    assert "android.permission.INTERNET" in permissions
    assert "android.permission.ACCESS_FINE_LOCATION" not in permissions
    print(json.dumps({"apk": str(apk.relative_to(ROOT)), "application_label": label, "version_name": version_name, "version_code": version_code, "sha256": hashlib.sha256(apk.read_bytes()).hexdigest(), "bytes": apk.stat().st_size, "signature_verified": True, "debuggable": debuggable, "art_profiles": profiles, "zip_alignment_16k": True, "permissions": permissions, "native_libraries": libraries, "runtime_execution": "not performed by this static APK check"}, indent=2))


if __name__ == "__main__":
    main()
