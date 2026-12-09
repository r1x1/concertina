#!/usr/bin/env python3
"""Build the pinned Ghostty + Rust JNI library; no adb/device operations."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tarfile
import tempfile

ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT.parent / "android"
TARGET = "aarch64-linux-android"


def run(command, **kwargs):
    subprocess.run([str(v) for v in command], check=True, **kwargs)


def download(url, expected, path):
    if path.exists() and hashlib.sha256(path.read_bytes()).hexdigest() == expected:
        return
    with tempfile.NamedTemporaryFile(dir=path.parent) as partial:
        run(["curl", "--proto", "=https", "--proto-redir", "=https", "-fL", "--retry", "2", url, "-o", partial.name])
        if hashlib.file_digest(partial, "sha256").hexdigest() != expected:
            raise RuntimeError(f"Checksum mismatch: {url}")
        # Publish atomically without exposing an incomplete cache file.
        with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as ready:
            partial.seek(0)
            shutil.copyfileobj(partial, ready)
        Path(ready.name).replace(path)


def build_ghostty(manifest, arch, host, prefix, flags, env):
    cache = ROOT / ".build/cache"
    cache.mkdir(parents=True, exist_ok=True, mode=0o700)
    tool = manifest["zig"][f"{arch}-{host}"]
    zig_archive = cache / Path(tool["tarball"]).name
    source_archive = cache / ("ghostty-" + manifest["revision"] + ".tar.gz")
    with tempfile.TemporaryDirectory(dir=cache) as temporary:
        staging = Path(temporary)
        for url, digest, archive in [(tool["tarball"], tool["shasum"], zig_archive),
                                     (manifest["source_url"], manifest["source_sha256"], source_archive)]:
            download(url, digest, archive)
            with archive.open("rb") as source:
                if hashlib.file_digest(source, "sha256").hexdigest() != digest:
                    raise RuntimeError(f"Checksum mismatch: {archive}")
                source.seek(0)
                with tarfile.open(fileobj=source) as tar:
                    tar.extractall(staging, filter="data")
        zig = staging / zig_archive.name.removesuffix(".tar.xz") / "zig"
        source = staging / ("ghostty-" + manifest["revision"])
        run([zig, "build", "-Demit-lib-vt", "-Demit-macos-app=false", "-Demit-xcframework=false",
             "-Doptimize=ReleaseFast", *flags, "--prefix", prefix], cwd=source, env=env)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host-test", action="store_true")
    parser.add_argument("--ghostty-only", choices=["host", "android"])
    parser.add_argument("--prefix", type=Path)
    args = parser.parse_args()
    host_build = args.host_test or args.ghostty_only == "host"
    manifest = json.loads((ROOT / "native/ghostty-source.json").read_text())
    arch = {"arm64": "aarch64", "aarch64": "aarch64", "x86_64": "x86_64"}[platform.machine()]
    host = {"Darwin": "macos", "Linux": "linux"}[platform.system()]
    env = os.environ.copy()
    cargo = shutil.which("cargo") or str(Path.home() / ".cargo/bin/cargo")
    rustup = shutil.which("rustup") or str(Path.home() / ".cargo/bin/rustup")
    env["CARGO_TARGET_DIR"] = str(ROOT / ".build/rust")
    prefix = args.prefix.resolve() if args.prefix else ROOT / (".build/ghostty-host" if host_build else ".build/ghostty-arm64")
    flags = []
    if not host_build:
        sdk = Path(env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT") or Path.home() / "Library/Android/sdk")
        ndks = sdk / "ndk"
        ndk = Path(env["ANDROID_NDK_HOME"]) if env.get("ANDROID_NDK_HOME") else ndks / manifest["android_ndk_version"]
        env["ANDROID_HOME"] = str(sdk)
        env["ANDROID_NDK_HOME"] = str(ndk)
        flags += ["-Dtarget=aarch64-linux-android.28"]
        compiler_root = ndk / "toolchains/llvm/prebuilt" / ("darwin-x86_64" if host == "macos" else "linux-x86_64")
        compiler = compiler_root / "bin/aarch64-linux-android28-clang"
        env["CC_aarch64_linux_android"] = str(compiler)
        env["CXX_aarch64_linux_android"] = str(compiler) + "++"
        env["AR_aarch64_linux_android"] = str(compiler_root / "bin/llvm-ar")
        env["CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"] = str(compiler)
        env["CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS"] = "-C link-arg=-Wl,-z,max-page-size=16384"
    build_ghostty(manifest, arch, host, prefix, flags, env)
    if args.ghostty_only:
        return
    if not host_build:
        network = ROOT.parent / "network"
        network_prefix = ROOT / ".build/network-arm64"
        network_prefix.mkdir(parents=True, exist_ok=True)
        network_env = env.copy()
        network_env.update({"GOOS":"android", "GOARCH":"arm64", "CGO_ENABLED":"1", "CC":str(compiler), "CGO_LDFLAGS":"-Wl,-z,max-page-size=16384"})
        run(["go", "build", "-buildvcs=false", "-tags=ts_omit_logtail", "-mod=readonly", "-trimpath", "-buildmode=c-shared", "-ldflags=-s -w", "-o", network_prefix / "libconcertina_network.so", "."], cwd=network, env=network_env)
        env["CONCERTINA_NETWORK_PREFIX"] = str(network_prefix)
    env["GHOSTTY_PREFIX"] = str(prefix)
    if args.host_test:
        run([cargo, "test", "--locked", "--workspace", "--all-features", "--manifest-path", ROOT / "Cargo.toml"], cwd=ROOT, env=env)
        return
    run([rustup, "target", "add", TARGET], env=env)
    run([cargo, "build", "--locked", "--release", "--target", TARGET, "--manifest-path", ROOT / "Cargo.toml", "-p", "concertina-jni"], cwd=ROOT, env=env)
    destination = ANDROID / "app/src/main/jniLibs/arm64-v8a"
    destination.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(ROOT / f".build/rust/{TARGET}/release/libconcertina_android.so", destination / "libconcertina_android.so")
    shutil.copyfile(network_prefix / "libconcertina_network.so", destination / "libconcertina_network.so")
    shutil.copyfile(compiler_root / "sysroot/usr/lib/aarch64-linux-android/libc++_shared.so", destination / "libc++_shared.so")
    print(f"Android arm64 JNI libraries built in {destination}")


if __name__ == "__main__":
    main()
