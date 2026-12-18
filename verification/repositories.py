"""Path-agnostic access to the public repositories and caches OrthLib's evidence cites.

Evidence never names a machine. Riven and Cubature are public repositories: evidence records
{repository, commit, path} with repository-relative paths, and tools read those files with `git show` from a
sibling checkout or bare clone ($RIVEN_HOME / $CUBATURE_HOME, else ../Riven and ../Cubature), whatever is checked out there.
Gradle-cached inputs are found by SHA-256 under $GRADLE_USER_HOME and ~/.gradle; other inputs that are not in
any repository (pinned build artifacts) are passed in and identified by hash.
"""
from __future__ import annotations

import hashlib
import os
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
REPOSITORIES = {"orthrus-research/Cubature": ("CUBATURE_HOME", "Cubature"),
                "orthrus-research/Riven": ("RIVEN_HOME", "Riven"),
                "orthrus-research/OrthLib": (None, None)}
PERMALINK = re.compile(r"https://github\.com/(?P<repository>[\w.-]+/[\w.-]+)/blob/(?P<commit>[0-9a-f]{40})/"
                       r"(?P<path>[^#\s]+)#L(?P<line>\d+)")
MACHINE_PATH = re.compile(r"(?<![A-Za-z])[A-Za-z]:[\\/]|<root>|<riven>|<cubature>|<gradle-home>")


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def checkout(repository: str) -> Path:
    """The local clone of a repository: OrthLib itself, else its environment variable, else a sibling."""
    if repository not in REPOSITORIES:
        raise ValueError(f"Unknown repository {repository}")
    variable, name = REPOSITORIES[repository]
    if variable is None:
        return ROOT
    path = Path(os.environ[variable]) if os.environ.get(variable) else ROOT.parent / name
    if not ((path / ".git").exists() or (path / "HEAD").is_file()):
        raise FileNotFoundError(f"No {repository} checkout at {path}; set {variable}")
    return path


def show(repository: str, commit: str, path: str) -> bytes:
    """The file's bytes at that commit; the commit must exist in the checkout (fetch it if not)."""
    result = subprocess.run(["git", "-C", str(checkout(repository)), "show", f"{commit}:{path}"], capture_output=True)
    if result.returncode:
        raise FileNotFoundError(f"{repository}@{commit[:12]}:{path}: {result.stderr.decode(errors='replace').strip()}")
    return result.stdout


def file_record(repository: str, commit: str, path: str) -> dict:
    data = show(repository, commit, path)
    return {"repository": repository, "commit": commit, "path": path, "bytes": len(data), "sha256": sha256(data)}


def permalink(repository: str, commit: str, path: str, line: int) -> str:
    return f"https://github.com/{repository}/blob/{commit}/{path}#L{line}"


def gradle_homes() -> list[Path]:
    seen, out = set(), []
    for home in filter(None, (os.environ.get("GRADLE_USER_HOME"), str(Path.home() / ".gradle"))):
        path = Path(home).resolve()
        if path.is_dir() and path not in seen:
            seen.add(path)
            out.append(path)
    return out


def cached(name: str, digest: str) -> Path:
    """A file of that name under a Gradle cache whose SHA-256 is digest."""
    for home in gradle_homes():
        for path in (home / "caches").rglob(name):
            if path.is_file() and sha256(path.read_bytes()) == digest:
                return path
    raise FileNotFoundError(f"No {name} with SHA-256 {digest} in any Gradle home ({len(gradle_homes())} searched)")


def gradle_file(relative: str, digest: str) -> Path:
    """A file recorded as <gradle-home>/relative, checked by SHA-256 (found by name if its cache path moved)."""
    for home in gradle_homes():
        path = home / relative
        if path.is_file() and sha256(path.read_bytes()) == digest:
            return path
    return cached(Path(relative).name, digest)


def hashed_input(directory: Path, name: str, digest: str) -> Path:
    """A passed-in input outside every repository, accepted only if it hashes as the evidence expects."""
    path = directory / name
    if not path.is_file() or sha256(path.read_bytes()) != digest:
        raise SystemExit(f"{name} in {directory} is missing or differs from SHA-256 {digest}")
    return path


def refuse_machine_paths(text: str) -> str:
    """Evidence text, refused if a drive path or a machine-root placeholder would enter it."""
    found = MACHINE_PATH.search(text)
    if found:
        raise SystemExit("machine path in evidence near: " + text[max(0, found.start() - 20):found.start() + 60])
    return text
