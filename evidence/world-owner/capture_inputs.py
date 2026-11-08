"""Read-only capture of exact external owner pins; no owner build or runtime launch."""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import zipfile


ROOT = Path(__file__).resolve().parents[2]
RIVEN_ROOT = os.environ.get("RIVEN_ROOT")
if not RIVEN_ROOT:
    raise SystemExit("Set RIVEN_ROOT to the Riven checkout (the directory containing dev/CubicChunks)")
RIVEN = Path(RIVEN_ROOT).resolve()
OWNER = RIVEN / "dev/CubicChunks"
COPIES = ROOT / ".local/owner-qualification/cubature-70ed8b1"
OUTPUT = Path(__file__).with_name("cubature-inputs-20261106.json")


def redact(text):
    """Replace machine roots so recorded evidence is location-independent (<root>, <riven>)."""
    for name, base in (("<riven>", RIVEN), ("<root>", ROOT)):
        forms = {str(base), base.as_posix(), str(base).replace("\\", "\\\\")}
        for form in sorted(forms, key=len, reverse=True):
            text = re.sub(re.escape(form), name, text, flags=re.IGNORECASE)
    return text


DRIVE_PATH = re.compile(r"(?<![A-Za-z])[A-Za-z]:[\\/]")


def redacted_json(value) -> str:
    """Serialize value and fail loudly if any absolute drive path survives redaction."""
    text = redact(json.dumps(value, indent=2)) + "\n"
    leftover = DRIVE_PATH.search(text)
    if leftover:
        raise SystemExit("unredacted drive path in output near: " + text[leftover.start():leftover.start() + 60])
    return text


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def git(path: Path, *arguments: str) -> str:
    return subprocess.check_output(["git", "-C", str(path), *arguments], text=True).strip()


def file_identity(path: Path) -> dict:
    data = path.read_bytes()
    return {"path": path.as_posix(), "bytes": len(data), "sha256": digest(data)}


def main() -> None:
    lock = json.loads((RIVEN / "dev/cc.lock.json").read_text(encoding="utf-8"))
    owner_commit = git(OWNER, "rev-parse", "HEAD")
    owner_status = git(OWNER, "status", "--porcelain")
    assert owner_commit == lock["commit"] == "70ed8b18022f34476678f4222ec7b8a85a31bc01"
    assert not owner_status, owner_status
    artifacts = []
    for key, digest_key in (("artifact", "sha256"), ("sourcesArtifact", "sourcesSha256")):
        source = RIVEN / lock[key]
        copy = COPIES / source.name
        original = file_identity(source)
        copied = file_identity(copy)
        assert copied["sha256"] == original["sha256"] == lock[digest_key]
        artifacts.append({"role": key, "original": original, "copy": copied})
    matches = []
    with zipfile.ZipFile(COPIES / "Cubature-cleanroom-sources.jar") as archive:
        for name in sorted(n for n in archive.namelist() if n.endswith(".java")):
            locations = [OWNER / "src/main/java" / name, OWNER / "CubicChunksAPI/src/main/java" / name]
            present = [path for path in locations if path.is_file()]
            assert len(present) == 1, (name, present)
            data = archive.read(name)
            assert present[0].read_bytes() == data, name
            matches.append({"entry": name, "source": present[0].relative_to(OWNER).as_posix(),
                            "sha256": digest(data)})
    assert len(matches) == 422
    with zipfile.ZipFile(COPIES / "Cubature-cleanroom.jar") as archive:
        versions: dict[str, int] = {}
        own_versions: dict[str, int] = {}
        for name in archive.namelist():
            if name.endswith(".class"):
                major = str(struct.unpack(">H", archive.read(name)[6:8])[0])
                versions[major] = versions.get(major, 0) + 1
                if name.startswith("io/github/opencubicchunks/cubicchunks/"):
                    own_versions[major] = own_versions.get(major, 0) + 1
        manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8")
        mod_metadata = json.loads(archive.read("mcmod.info"))
    platform_path = ROOT / "verification/platform.json"
    result = {
        "schema": 1,
        "scope": "External owner input identity and source correspondence; not native qualification or a fresh build receipt",
        "capturedDate": "2026-11-06",
        "owner": {"repository": lock["repository"], "checkout": OWNER.as_posix(), "commit": owner_commit,
                  "workingTreeClean": not owner_status},
        "consumerContext": {"checkout": RIVEN.as_posix(), "commit": git(RIVEN, "rev-parse", "HEAD"),
                            "workingTreeClean": not git(RIVEN, "status", "--porcelain")},
        "ownerLock": file_identity(RIVEN / "dev/cc.lock.json"),
        "copiedOwnerLock": file_identity(COPIES / "cc.lock.json"),
        "artifacts": artifacts,
        "sourceCorrespondence": {"comparison": "byte-for-byte", "matchedJavaEntries": len(matches), "entries": matches},
        "binary": {"classfileMajorCounts": versions, "ownerClassfileMajorCounts": own_versions,
                   "manifest": manifest, "modMetadata": mod_metadata},
        "notices": [file_identity(COPIES / name) for name in ("NOTICE.md", "MODIFICATIONS.md")],
        "orthlibTarget": {"lock": file_identity(platform_path), "platform": json.loads(platform_path.read_text())},
        "qualification": {
            "nativeOnOrthlibTarget": False,
            "freshOwnerBuildPerformed": False,
            "historicalRuntimeTarget": "Cleanroom 0.7.9-alpha",
            "historicalClaims": "Read the copied owner lock; no historical owner receipt closes the OrthLib target gate.",
            "knownOwnerWarning": "Mixin configuration names absent common.MixinItemMap; held-map behavior remains unqualified.",
            "doNotSubstitute": "cleanroom/build/cleanroom/libs artifacts and .local/builds/cubature-latest.json describe other bytes/commit."
        }
    }
    OUTPUT.write_text(redacted_json(result), encoding="utf-8")
    print(json.dumps({"output": redact(OUTPUT.as_posix()), "javaSourcesMatched": len(matches),
                      "classfileMajorCounts": versions, "nativeQualified": False}))


if __name__ == "__main__":
    main()
