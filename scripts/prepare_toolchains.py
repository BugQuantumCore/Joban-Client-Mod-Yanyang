#!/usr/bin/env python3
"""Prepare the GCC toolchains that are bundled into JCM release jars.

The jars ship one prebuilt GCC per supported desktop platform under
``assets/jcm/native_toolchain/`` so that direct ``.cpp`` scripts can still be
compiled when the player has no system C++ compiler.  The archives are not
committed to git: this script downloads the pinned upstream archives listed in
``gradle/bundled-gcc.json``, verifies their SHA-256, strips the upstream
prefix and re-packages each toolchain as a single ``<platform>.zip`` next to a
``manifest.json`` that ``CppScriptCompiler`` reads at runtime.

Usage:
    python3 scripts/prepare_toolchains.py --out build/bundled_toolchains
    python3 scripts/prepare_toolchains.py --only linux-x64 --out /tmp/tc
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import sys
import tarfile
import time
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

CHUNK = 1024 * 1024
SKIP_DIRS = {"doc", "man", "info", "locale", "testsuite", "gnu-doc", "share"}
SKIP_FILES = {
    "cc1", "cc1.exe", "cc1obj", "cc1obj.exe", "cc1objplus", "cc1objplus.exe",
    "f951", "f951.exe", "d21", "d21.exe", "go1", "go1.exe", "gnat1", "gnat1.exe",
    "cob1", "cob1.exe", "m2c", "m2c.exe",
}
SKIP_FILE_PREFIXES = ("gfortran", "gdb", "gprof", "gcov", "gdc", "gdc-")
EXEC_SUFFIXES = {".exe", ".dll", ".so", ".dylib", ".sh"}


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        while True:
            block = handle.read(CHUNK)
            if not block:
                break
            digest.update(block)
    return digest.hexdigest()


def download(url: str, dest: Path, expected_sha: str, retries: int = 3) -> Path:
    if dest.is_file() and sha256_file(dest) == expected_sha:
        print(f"[toolchain] cached {dest.name}")
        return dest
    dest.parent.mkdir(parents=True, exist_ok=True)
    part = dest.with_name(dest.name + ".part")
    last_error: Exception | None = None
    for attempt in range(1, retries + 1):
        try:
            print(f"[toolchain] downloading {url} (attempt {attempt}/{retries})")
            request = urllib.request.Request(url, headers={"User-Agent": "jcm-toolchain-fetch/1"})
            with urllib.request.urlopen(request, timeout=120) as response, part.open("wb") as out:
                total = 0
                while True:
                    block = response.read(CHUNK)
                    if not block:
                        break
                    out.write(block)
                    total += len(block)
            actual = sha256_file(part)
            if actual != expected_sha:
                raise ValueError(f"sha256 mismatch: expected {expected_sha}, got {actual}")
            os.replace(part, dest)
            print(f"[toolchain] saved {dest.name} ({total} bytes)")
            return dest
        except Exception as error:  # noqa: BLE001 - retried below
            last_error = error
            try:
                part.unlink()
            except OSError:
                pass
            if attempt < retries:
                time.sleep(5 * attempt)
    raise RuntimeError(f"failed to download {url}: {last_error}")


def safe_member(dest: Path, name: str) -> Path | None:
    name = name.replace("\\", "/")
    while name.startswith("./"):
        name = name[2:]
    if not name or name.startswith("/"):
        return None
    parts = [part for part in name.split("/") if part not in ("", ".")]
    if not parts or any(part == ".." for part in parts):
        return None
    target = dest.joinpath(*parts)
    if not str(target.resolve()).startswith(str(dest.resolve())):
        return None
    return target


def extract_archive(archive: Path, dest: Path) -> None:
    lower = archive.name.lower()
    if lower.endswith(".zip"):
        with zipfile.ZipFile(archive) as bundle:
            for info in bundle.infolist():
                target = safe_member(dest, info.filename)
                if target is None:
                    continue
                if info.is_dir():
                    target.mkdir(parents=True, exist_ok=True)
                    continue
                target.parent.mkdir(parents=True, exist_ok=True)
                with bundle.open(info) as src, target.open("wb") as out:
                    shutil.copyfileobj(src, out, CHUNK)
                mode = (info.external_attr >> 16) & 0o777
                if mode:
                    os.chmod(target, mode)
        return
    if lower.endswith((".tar.gz", ".tgz", ".tar.xz")):
        mode = "r:xz" if lower.endswith(".tar.xz") else "r:gz"
        with tarfile.open(archive, mode) as bundle:
            for member in bundle.getmembers():
                target = safe_member(dest, member.name)
                if target is None:
                    continue
                if member.isdir():
                    target.mkdir(parents=True, exist_ok=True)
                elif member.issym():
                    target.parent.mkdir(parents=True, exist_ok=True)
                    if target.exists() or target.is_symlink():
                        target.unlink()
                    os.symlink(member.linkname, target)
                elif member.isfile():
                    target.parent.mkdir(parents=True, exist_ok=True)
                    source = bundle.extractfile(member)
                    if source is None:
                        continue
                    with source, target.open("wb") as out:
                        shutil.copyfileobj(source, out, CHUNK)
                    os.chmod(target, member.mode & 0o777)
        return
    raise RuntimeError(f"unsupported archive format: {archive.name}")


def is_gxx_name(name: str, windows: bool) -> bool:
    base = name
    if windows:
        if not base.lower().endswith(".exe"):
            return False
        base = base[:-4]
    lower = base.lower()
    return (
        lower == "g++"
        or lower.startswith("g++-")
        or lower.endswith("-g++")
        or "-g++-" in lower
    )


def find_compiler(tree: Path, key: str) -> tuple[Path, Path] | None:
    windows = key.startswith("windows")
    found: list[Path] = []
    for path in tree.rglob("*"):
        if not path.is_file():
            continue
        if "bin" not in path.parts:
            continue
        if is_gxx_name(path.name, windows):
            found.append(path)
    if not found:
        return None
    def rank(path: Path):
        name = path.name.lower()
        exact = 0 if name in ("g++", "g++.exe") else 1
        return (exact, len(path.parts), len(name), name)
    found.sort(key=rank)
    compiler = found[0]
    root = compiler.parent.parent if compiler.parent.name == "bin" else compiler.parent
    return root, compiler


def should_skip(relative: Path) -> bool:
    parts = relative.parts
    if any(part in SKIP_DIRS for part in parts[:-1]):
        return True
    return False


def materialize_source(path: Path, root: Path) -> Path | None:
    """Return a readable file for path (following symlinks inside root)."""
    if not path.exists():
        return None
    if path.is_dir():
        return None
    try:
        resolved = path.resolve()
    except OSError:
        return None
    if not resolved.is_file():
        return None
    # A symlink escaping the extracted toolchain is not bundled.
    try:
        resolved.relative_to(root.resolve())
    except ValueError:
        return None
    return resolved


def pack_toolchain(tree: Path, root: Path, compiler: Path, output: Path) -> None:
    output.parent.mkdir(parents=True, exist_ok=True)
    tmp = output.with_name(output.name + ".part")
    total = 0
    with zipfile.ZipFile(tmp, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as bundle:
        for dirpath, dirnames, filenames in os.walk(root):
            dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
            for filename in sorted(filenames):
                path = Path(dirpath) / filename
                relative = path.relative_to(root)
                if should_skip(relative):
                    continue
                if filename in SKIP_FILES or filename.lower().startswith(SKIP_FILE_PREFIXES):
                    continue
                if "plugin/include" in relative.as_posix():
                    continue
                source = materialize_source(path, root)
                if source is None:
                    continue
                relative_text = relative.as_posix()
                executable = (
                    relative_text.startswith("bin/")
                    or relative_text.startswith("libexec/")
                    or path.suffix.lower() in EXEC_SUFFIXES
                    or os.access(source, os.X_OK)
                )
                info = zipfile.ZipInfo(relative_text, date_time=(2020, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                info.external_attr = ((0o100755 if executable else 0o100644) & 0xFFFF) << 16
                with source.open("rb") as src, bundle.open(info, "w") as dst:
                    shutil.copyfileobj(src, dst, CHUNK)
                total += 1
    os.replace(tmp, output)
    print(f"[toolchain] packed {output.name}: {total} files, {output.stat().st_size} bytes")


def prepare_target(key: str, target: dict, cache: Path, out: Path) -> dict:
    url = target["url"]
    expected = target["sha256"].lower()
    name = target.get("archive_name") or url.rsplit("/", 1)[-1]
    archive = download(url, cache / f"{key}-{name}", expected)
    work = out / f".work-{key}"
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    try:
        extract_archive(archive, work)
        found = find_compiler(work, key)
        if found is None:
            raise RuntimeError(f"no g++ found in {archive.name} for {key}")
        root, compiler = found
        compiler_rel = compiler.relative_to(root).as_posix()
        pack_toolchain(work, root, compiler, out / f"{key}.zip")
        return {
            "archive": f"{key}.zip",
            "compiler": compiler_rel,
            "stamp": expected[:16],
        }
    finally:
        shutil.rmtree(work, ignore_errors=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, default=Path("gradle/bundled-gcc.json"))
    parser.add_argument("--out", type=Path, default=Path("build/bundled_toolchains"))
    parser.add_argument("--cache", type=Path, default=Path("build/toolchain_cache"))
    parser.add_argument("--only", action="append", default=[], help="platform key to prepare (repeatable)")
    args = parser.parse_args()

    with args.config.open("r", encoding="utf-8") as handle:
        config = json.load(handle)
    targets = config.get("targets", {})
    if not isinstance(targets, dict) or not targets:
        print(f"[toolchain] no targets in {args.config}", file=sys.stderr)
        return 1
    args.out.mkdir(parents=True, exist_ok=True)
    args.cache.mkdir(parents=True, exist_ok=True)

    manifest_path = args.out / "manifest.json"
    bundles: dict[str, dict] = {}
    if manifest_path.is_file() and args.only:
        try:
            bundles = json.loads(manifest_path.read_text(encoding="utf-8")).get("bundles", {})
        except Exception:  # noqa: BLE001
            bundles = {}
    for key, target in targets.items():
        if args.only and key not in args.only:
            continue
        print(f"[toolchain] preparing {key}")
        bundles[key] = prepare_target(key, target, args.cache, args.out)
    manifest_path.write_text(
        json.dumps({"schema": 1, "bundles": bundles}, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )
    print(f"[toolchain] wrote {manifest_path} ({len(bundles)} bundle(s))")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
