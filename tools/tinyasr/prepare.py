#!/usr/bin/env python3
"""Prepare and SHA-256 verify pinned TinyASR sources into app/build/tinyasr/source."""
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
import os
from pathlib import Path
import shutil
import sys

HERE = Path(__file__).resolve().parent
REPO_ROOT = HERE.parents[1]
WORK_DIR = Path(os.environ.get("TINYASR_WORK_DIR", REPO_ROOT / "app/build/tinyasr"))
VENDORED_SRC = REPO_ROOT / "app/src/main/cpp/tinyasr"
ENV_SRC = os.environ.get("TINYASR_SRC")


def resolve_source_root() -> Path:
    candidates = []
    if ENV_SRC:
        candidates.append(Path(ENV_SRC))
    candidates.extend([VENDORED_SRC, Path("/root/tinyasr-src")])
    for candidate in candidates:
        if (candidate / "Cargo.toml").is_file():
            return candidate
    searched = ", ".join(str(p) for p in candidates)
    raise FileNotFoundError(
        f"TinyASR source tree not found (checked: {searched}). "
        "Ensure app/src/main/cpp/tinyasr is present or set TINYASR_SRC."
    )


def sha256_file(path: Path) -> str:
    h = sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(64 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def copy_and_verify(source_root: Path, line: str) -> None:
    line = line.strip()
    if not line:
        return
    expected_digest, rel_path = line.split()
    dest = WORK_DIR / "source" / rel_path
    src = source_root / rel_path
    if not src.is_file():
        raise FileNotFoundError(f"Missing pinned TinyASR source file: {src}")

    src_digest = sha256_file(src)
    if src_digest != expected_digest:
        raise ValueError(
            f"TinyASR source mismatch for {src}: expected {expected_digest}, got {src_digest}"
        )

    if not dest.is_file() or sha256_file(dest) != expected_digest:
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, dest)

    actual = sha256_file(dest)
    if actual != expected_digest:
        raise ValueError(
            f"TinyASR staged source mismatch for {rel_path}: expected {expected_digest}, got {actual}"
        )


def main() -> int:
    source_root = resolve_source_root()
    manifest = (HERE / "sources.sha256").read_text().splitlines()
    with ThreadPoolExecutor(max_workers=5) as pool:
        futures = [pool.submit(copy_and_verify, source_root, line) for line in manifest]
        for future in futures:
            future.result()

    lockfile = source_root / "Cargo.lock"
    if lockfile.is_file():
        shutil.copyfile(lockfile, WORK_DIR / "source/Cargo.lock")
    return 0


if __name__ == "__main__":
    sys.exit(main())
