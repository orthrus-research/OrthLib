"""Read-only capture of exact external owner pins; no owner build or runtime launch.

Reads Cubature c3e240d1 and Riven d6407939 (whose dev/cc.lock.json pins it) with `git show` from sibling
checkouts (verification/repositories.py). The pinned JARs, the copied lock and the notices are not in any
repository; pass their directory with --artifacts (default .local/owner-qualification/cubature-c3e240d) and each
is accepted only if it hashes as the lock pins it or as Cubature holds it. --check regenerates the record and
compares it with the committed one.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import struct
import sys
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "verification"))
from repositories import ROOT, file_record, hashed_input, refuse_machine_paths, sha256, show  # noqa: E402

OWNER = ("orthrus-research/Cubature", "c3e240d12da170d3e3df33fa0644828d40d0b6f5")
CONSUMER = ("orthrus-research/Riven", "d6407939ed94940d8d180822edd868915793bd83")
ORTHLIB = ("orthrus-research/OrthLib", "3421984204d4d2db75da2ef31b8fee8906cfab6b")
OUTPUT = Path(__file__).with_name("cubature-inputs-20261111.json")


def pinned(path: Path, riven_path: str) -> dict:
    """A pinned artifact named by its path in Riven (an ignored folder, so it has no blob), with its bytes' hash."""
    data = path.read_bytes()
    return {"repository": CONSUMER[0], "commit": CONSUMER[1], "path": riven_path, "bytes": len(data), "sha256": sha256(data)}


def capture(copies: Path) -> dict:
    lock_record = file_record(*CONSUMER, "dev/cc.lock.json")
    lock = json.loads(show(*CONSUMER, "dev/cc.lock.json"))
    assert lock["commit"] == OWNER[1]
    hashed_input(copies, "cc.lock.json", lock_record["sha256"])
    artifacts = []
    for key, digest_key in (("artifact", "sha256"), ("sourcesArtifact", "sourcesSha256")):
        copy = hashed_input(copies, Path(lock[key]).name, lock[digest_key])
        artifacts.append({"role": key, "pinned": pinned(copy, lock[key])})
    matches = []
    with zipfile.ZipFile(copies / Path(lock["sourcesArtifact"]).name) as archive:
        for name in sorted(n for n in archive.namelist() if n.endswith(".java")):
            data = archive.read(name)
            present = []
            for root in ("src/main/java/", "CubicChunksAPI/src/main/java/"):
                try:
                    present.append((root + name, show(*OWNER, root + name)))
                except FileNotFoundError:
                    pass
            assert len(present) == 1 and present[0][1] == data, name
            matches.append({"entry": name, "source": present[0][0], "sha256": sha256(data)})
    assert len(matches) == 416
    with zipfile.ZipFile(copies / Path(lock["artifact"]).name) as archive:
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
    notices = []
    for name in ("NOTICE.md", "MODIFICATIONS.md"):
        record = file_record(*OWNER, name)
        hashed_input(copies, name, record["sha256"])
        notices.append(record)
    platform = file_record(*ORTHLIB, "verification/platform.json")
    content = json.loads(show(*ORTHLIB, "verification/platform.json"))
    content["java"].pop("defaultHome", None)  # a machine path at that commit; the lock record's hash covers it
    return {
        "schema": 2,
        "scope": "External owner input identity and source correspondence; not native qualification or a fresh build receipt",
        "capturedDate": "2026-11-11",
        "owner": {"repository": OWNER[0], "commit": OWNER[1]},
        "consumerContext": {"repository": CONSUMER[0], "commit": CONSUMER[1]},
        "ownerLock": lock_record,
        "artifacts": artifacts,
        "sourceCorrespondence": {"comparison": "byte-for-byte", "matchedJavaEntries": len(matches), "entries": matches},
        "binary": {"classfileMajorCounts": versions, "ownerClassfileMajorCounts": own_versions,
                   "manifest": manifest, "modMetadata": mod_metadata},
        "notices": notices,
        "orthlibTarget": {"lock": platform, "platform": content},
        "qualification": {
            "nativeOnOrthlibTarget": False,
            "freshOwnerBuildPerformed": False,
            "historicalRuntimeTarget": "Cleanroom 0.7.9-alpha",
            "historicalClaims": "Read the owner lock; no historical owner receipt closes the OrthLib target gate.",
            "knownOwnerWarning": "Mixin configuration names absent common.MixinItemMap; held-map behavior remains unqualified.",
            "doNotSubstitute": "Cubature's own cleanroom/build/cleanroom/libs artifacts and later builds describe other bytes/commits.",
        },
    }


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--artifacts", type=Path, default=ROOT / ".local/owner-qualification/cubature-c3e240d")
    parser.add_argument("--check", action="store_true", help="compare with the committed record instead of writing")
    args = parser.parse_args()
    text = refuse_machine_paths(json.dumps(capture(args.artifacts), indent=2) + "\n")
    if args.check:
        same = json.loads(OUTPUT.read_text(encoding="utf-8")) == json.loads(text)
        print(json.dumps({"matchesCommittedRecord": same}))
        return 0 if same else 1
    OUTPUT.write_text(text, encoding="utf-8", newline="\n")
    record = json.loads(text)
    print(json.dumps({"output": OUTPUT.relative_to(ROOT).as_posix(),
                      "javaSourcesMatched": record["sourceCorrespondence"]["matchedJavaEntries"],
                      "classfileMajorCounts": record["binary"]["classfileMajorCounts"], "nativeQualified": False}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
