"""Download pinned upstream data into the local cache."""

from __future__ import annotations

import hashlib
import json
import logging
import shutil
import urllib.parse
import urllib.request
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

from .sources import ALL_SOURCES, Source

log = logging.getLogger(__name__)

USER_AGENT = "mojimichi-dictbuilder/1.0 (+https://github.com/)"


@dataclass
class LockedFile:
    url: str
    file: str
    sha256: str


def _http_get(url: str) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=120) as response:
        return response.read()


def _download(url: str, target: Path) -> str:
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_suffix(target.suffix + ".part")
    digest = hashlib.sha256()
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=300) as response, tmp.open("wb") as out:
        while chunk := response.read(1 << 20):
            digest.update(chunk)
            out.write(chunk)
    tmp.replace(target)
    return digest.hexdigest()


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as f:
        while chunk := f.read(1 << 20):
            digest.update(chunk)
    return digest.hexdigest()


def resolve_latest(source: Source) -> tuple[str, list[str]]:
    """Return (version, urls) for the newest upstream release of ``source``."""
    if source.rolling_url:
        return datetime.now(timezone.utc).date().isoformat(), [source.rolling_url]
    if source.raw_paths:
        commit = json.loads(_http_get(f"https://api.github.com/repos/{source.github_repo}/commits/master"))
        sha = commit["sha"]
        base = f"https://raw.githubusercontent.com/{source.github_repo}/{sha}"
        return sha, [f"{base}/{path}" for path in source.raw_paths]

    release = json.loads(_http_get(f"https://api.github.com/repos/{source.github_repo}/releases/latest"))
    for asset in release["assets"]:
        name = asset["name"]
        if name.startswith(source.asset_prefix) and name.endswith(source.asset_suffix):
            return release["tag_name"], [asset["browser_download_url"]]
    raise RuntimeError(f"No asset matching {source.asset_prefix}*{source.asset_suffix} in {source.github_repo}")


def update_lock(lock_path: Path) -> dict:
    lock = {"generated": datetime.now(timezone.utc).isoformat(timespec="seconds"), "sources": {}}
    for source in ALL_SOURCES:
        version, urls = resolve_latest(source)
        log.info("%s -> %s", source.key, version)
        lock["sources"][source.key] = {
            "version": version,
            "license": source.license,
            "rolling": bool(source.rolling_url),
            "files": [
                {"url": url, "file": urllib.parse.unquote(url.rsplit("/", 1)[-1]), "sha256": None} for url in urls
            ],
        }
    lock_path.write_text(json.dumps(lock, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return lock


def fetch(lock_path: Path, cache_dir: Path) -> dict:
    """Download every file in the lock that is missing from ``cache_dir``.

    Files with a recorded checksum are verified; newly resolved files get their
    checksum written back to the lock.
    """
    lock = json.loads(lock_path.read_text(encoding="utf-8"))
    changed = False
    for key, entry in lock["sources"].items():
        for item in entry["files"]:
            target = cache_dir / key / item["file"]
            if target.exists():
                actual = _sha256(target)
            else:
                log.info("downloading %s", item["url"])
                actual = _download(item["url"], target)
            if item["sha256"] is None:
                item["sha256"] = actual
                changed = True
            elif item["sha256"] != actual and entry.get("rolling"):
                log.warning("%s changed upstream (rolling source); recording the new checksum", item["file"])
                item["sha256"] = actual
                entry["version"] = datetime.now(timezone.utc).date().isoformat()
                changed = True
            elif item["sha256"] != actual:
                target.unlink(missing_ok=True)
                raise RuntimeError(f"Checksum mismatch for {item['file']}: expected {item['sha256']}, got {actual}")
    if changed:
        lock_path.write_text(json.dumps(lock, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return lock


def source_file(cache_dir: Path, lock: dict, key: str, name_suffix: str = "") -> Path:
    for item in lock["sources"][key]["files"]:
        if item["file"].endswith(name_suffix):
            return cache_dir / key / item["file"]
    raise KeyError(f"{key}: no file ending with {name_suffix!r}")


def clean(cache_dir: Path) -> None:
    shutil.rmtree(cache_dir, ignore_errors=True)
