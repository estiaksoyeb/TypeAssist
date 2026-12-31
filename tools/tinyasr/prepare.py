#!/usr/bin/env python3
"""Prepare and SHA-256 verify pinned TinyASR sources into app/build/tinyasr/source."""
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256
import os
from pathlib import Path
import shutil
import subprocess
import sys

HERE = Path(__file__).resolve().parent
REPO_ROOT = HERE.parents[1]
WORK_DIR = Path(os.environ.get("TINYASR_WORK_DIR", REPO_ROOT / "app/build/tinyasr"))
LOCAL_SRC = Path(os.environ.get("TINYASR_SRC", "/root/tinyasr-src"))
REVISION = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84"


def sha256_file(path: Path) -> str:
    h = sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(64 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def fetch(line: str) -> None:
    line = line.strip()
    if not line:
        return
    expected_digest, rel_path = line.split()
    dest = WORK_DIR / "source" / rel_path
    if not dest.is_file():
        dest.parent.mkdir(parents=True, exist_ok=True)
        local_candidate = LOCAL_SRC / rel_path
        if local_candidate.is_file() and sha256_file(local_candidate) == expected_digest:
            shutil.copyfile(local_candidate, dest)
        else:
            url = f"https://raw.githubusercontent.com/dkaraush/tinyasr/{REVISION}/{rel_path}"
            data = subprocess.check_output(["curl", "-fsSL", "--retry", "3", url])
            if sha256(data).hexdigest() != expected_digest:
                raise ValueError(f"TinyASR download SHA-256 mismatch for {rel_path}")
            dest.write_bytes(data)

    actual = sha256_file(dest)
    if actual != expected_digest:
        raise ValueError(
            f"TinyASR cached source mismatch for {rel_path}: expected {expected_digest}, got {actual}"
        )


def main() -> int:
    manifest = (HERE / "sources.sha256").read_text().splitlines()
    with ThreadPoolExecutor(max_workers=5) as pool:
        list(pool.map(fetch, manifest))
    return 0


if __name__ == "__main__":
    sys.exit(main())
