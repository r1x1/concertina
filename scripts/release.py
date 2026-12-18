"""Create a private local signing identity or sign, verify and publish a release APK."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import subprocess
import sys
import tempfile
from urllib.parse import quote

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT / "android"
SIGNING = Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local/share") / "concertina/signing"
KEY = SIGNING / "release.p12"
PASSWORD = SIGNING / "password"
CERT = SIGNING / "release.der"


def run(*args):
    subprocess.run(args, check=True)


def init():
    # Create the complete identity privately before publishing it. Never replace a key.
    SIGNING.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    if SIGNING.exists():
        raise SystemExit(f"Signing directory already exists: {SIGNING}")
    keytool = Path(os.environ["JAVA_HOME"]) / "bin/keytool"
    with tempfile.TemporaryDirectory(dir=SIGNING.parent) as temporary:
        directory = Path(temporary) / "identity"
        directory.mkdir(mode=0o700)
        password = directory / PASSWORD.name
        password.write_text(secrets.token_urlsafe(48))
        key = directory / KEY.name
        run(keytool, "-genkeypair", "-alias", "release", "-keyalg", "RSA", "-keysize", "4096",
            "-validity", "10000", "-dname", "CN=Concertina Local Release", "-storetype", "PKCS12",
            "-keystore", key, "-storepass:file", password)
        run(keytool, "-exportcert", "-alias", "release", "-keystore", key,
            "-storepass:file", password, "-file", directory / CERT.name)
        directory.rename(SIGNING)
    print(f"Back up the signing directory securely: {SIGNING}")


def verify(apk, variant):
    run(sys.executable, ANDROID / "scripts/verify_apk.py", "--apk", apk, "--require-release",
        "--variant", variant, "--signer-sha256", hashlib.sha256(CERT.read_bytes()).hexdigest())


def release(apk, variant):
    if not KEY.exists():
        raise SystemExit("Initialize or restore the release key before signing.")
    unsigned = ANDROID / "app/build/outputs/apk" / variant / f"app-{variant}-unsigned.apk"
    signer = Path(os.environ["ANDROID_HOME"]) / "build-tools/36.0.0/apksigner"
    apk.parent.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=apk.parent) as temporary:
        signed = Path(temporary) / apk.name
        run(signer, "sign", "--ks", KEY, "--ks-key-alias", "release", "--ks-pass",
            f"file:{PASSWORD}", "--v4-signing-enabled", "false", "--out", signed, unsigned)
        verify(signed, variant)
        digest = hashlib.sha256(signed.read_bytes()).hexdigest()
        signed.replace(apk)
        checksum = Path(temporary) / (apk.name + ".sha256")
        checksum.write_text(f"{digest}  {apk.name}\n")
        checksum.replace(apk.with_suffix(".apk.sha256"))
    print(apk)


def publish(apk, variant):
    repo = os.environ["RELEASE_REPO"]
    tag = "stable" if variant == "stable" else "development"
    asset_name = re.compile(rf"concertina-{variant}(?:-[0-9a-f]{{10,64}})?\.apk")
    if not asset_name.fullmatch(apk.name):
        raise SystemExit(f"Unexpected APK name for {tag}: {apk.name}")
    releases = f"repos/{repo}/releases"
    release_id = subprocess.check_output([
        "gh", "api", f"{releases}?per_page=100", "--paginate",
        "--jq", f".[] | select(.tag_name == {json.dumps(tag)}) | .id",
    ], text=True).strip()
    if not release_id:
        flags = ["--prerelease"] if tag == "development" else []
        run("gh", "release", "create", tag, apk, "--repo", repo, *flags,
            "--title", tag.capitalize(), "--notes", f"Rolling {tag} APK.")
    else:
        # Snapshot asset IDs so cleanup cannot delete a concurrent replacement by name.
        pages = json.loads(subprocess.check_output([
            "gh", "api", f"{releases}/{release_id}/assets?per_page=100", "--paginate", "--slurp",
        ]))
        run("gh", "release", "upload", tag, apk, "--clobber", "--repo", repo)
        for page in pages:
            for asset in page:
                name = asset["name"]
                if name != apk.name and asset_name.fullmatch(name):
                    run("gh", "api", "--method", "DELETE", f"{releases}/assets/{asset['id']}")

    print(f"https://github.com/{repo}/releases/download/{quote(tag, safe='')}/{quote(apk.name)}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest="action", required=True)
    actions.add_parser("init")
    for action in ("release", "verify", "publish"):
        command = actions.add_parser(action)
        command.add_argument("--variant", choices=("release", "stable"), default="release")
        command.add_argument("apk", type=Path)
    args = parser.parse_args()
    os.umask(0o077)
    if args.action == "init":
        init()
    elif args.action == "release":
        release(args.apk.resolve(), args.variant)
    elif args.action == "publish":
        publish(args.apk, args.variant)
    else:
        apk = args.apk.resolve()
        verify(apk, args.variant)
        expected = f"{hashlib.sha256(apk.read_bytes()).hexdigest()}  {apk.name}\n"
        if apk.with_suffix(".apk.sha256").read_text() != expected:
            raise SystemExit("APK checksum file does not match")
