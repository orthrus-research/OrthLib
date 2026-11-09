"""Read-only capture of the owner/caller sources used for OrthLib W0/W1 decisions.

Reads Riven 6be08046 and Cubature 70ed8b18 with `git show` from sibling checkouts (verification/repositories.py),
so the record does not depend on what either checkout has checked out. The pinned Cubature JARs are not in any
repository; pass their directory with --artifacts (default .local/owner-qualification/cubature-70ed8b1) and they
are accepted only if they hash as Riven's dev/cc.lock.json at that commit pins them. --check regenerates the
record and compares it with the committed one, ignoring only the capture time.
"""
import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import sys
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "verification"))
from repositories import ROOT, file_record, hashed_input, refuse_machine_paths, sha256, show  # noqa: E402

RIVEN = ("orthrus-research/Riven", "6be08046b6111ba2bb0295f3e98b50d1eb5f39f7")
CUBATURE = ("orthrus-research/Cubature", "70ed8b18022f34476678f4222ec7b8a85a31bc01")
ORTHLIB = ("orthrus-research/OrthLib", "dc0fdde2204832f8ab720c5824b36ce0b5c311fc")
OUT = Path(__file__).with_name("source-20261106.json")
SOURCES = {
    "riven": ["src/main/java/cc/orthrus/riven/RivenCommand.java",
              "src/main/java/cc/orthrus/riven/FirstAnimals.java", "docs/RUNTIME.md", "dev/cc.lock.json"],
    "cubature": [
        "CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICubeProvider.java",
        "CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/ICube.java",
        "CubicChunksAPI/src/main/java/io/github/opencubicchunks/cubicchunks/api/world/IMinMaxHeight.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/server/CubeProviderServer.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/client/CubeProviderClient.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/world/cube/Cube.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/world/cube/BlankCube.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinWorld_HeightLimits.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/selectable/common/MixinWorld_CollisionCheck.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/MixinPathNavigateGround.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/compat/distanthorizons/CubicChunkSnapshot.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/server/delivery/DeferredArrivals.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/server/PlayerCubeMap.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/core/common/MixinNetHandlerPlayServer_DeferredArrival.java",
        "src/main/java/io/github/opencubicchunks/cubicchunks/core/asm/mixin/fixes/common/vanillaclient/MixinNetHandlerPlayServer.java",
    ],
}


def artifact_record(path: Path, riven_path: str) -> dict:
    """A pinned artifact named by its path in Riven (it lives in an ignored folder, so it has no blob)."""
    data = path.read_bytes()
    return {"repository": RIVEN[0], "commit": RIVEN[1], "path": riven_path, "bytes": len(data), "sha256": sha256(data)}


def capture(artifacts: Path) -> dict:
    owners = {"riven": RIVEN, "cubature": CUBATURE}
    files = {name: [file_record(*owners[name], relative) for relative in relatives] for name, relatives in SOURCES.items()}
    lock = json.loads(show(*RIVEN, "dev/cc.lock.json"))
    artifact = hashed_input(artifacts, Path(lock["artifact"]).name, lock["sha256"])
    source_archive = hashed_input(artifacts, Path(lock["sourcesArtifact"]).name, lock["sourcesSha256"])
    with zipfile.ZipFile(artifact) as z:
        versions = sorted(set((int.from_bytes(z.read(n)[6:8], "big"), int.from_bytes(z.read(n)[4:6], "big"))
                              for n in z.namelist() if n.endswith(".class")))
    matches = []
    with zipfile.ZipFile(source_archive) as z:
        for row in files["cubature"]:
            entry = row["path"].split("/src/main/java/", 1)[-1].removeprefix("src/main/java/")
            entry = entry if entry in z.namelist() else None
            actual = show(*CUBATURE, row["path"]).replace(b"\r\n", b"\n")
            match = entry is not None and z.read(entry).replace(b"\r\n", b"\n") == actual
            matches.append({"source": row["path"], "archiveEntry": entry, "matchesIgnoringLineEndings": match})
    return {"schema": 2, "capturedAtUtc": datetime.now(timezone.utc).isoformat(),
            "scope": "Read-only source and artifact inventory; no runtime qualification",
            "repositories": {name: {"repository": repository, "commit": commit}
                             for name, (repository, commit) in owners.items()},
            "sourceFiles": files,
            "artifact": artifact_record(artifact, lock["artifact"]) | {"classfileVersions": versions},
            "sourcesArtifact": artifact_record(source_archive, lock["sourcesArtifact"]),
            "sourcesMatches": matches,
            "orthlibTarget": file_record(*ORTHLIB, "verification/platform.json"),
            "gates": {"w1Demand": "confirmed: RivenCommand.trees complete loaded footprint",
                      "w2Candidate": "Cubature MixinPathNavigateGround bounded vertical support search",
                      "ownerNativeOnOrthlibTarget": "incomplete",
                      "w3OwnerCompletion": "incomplete: no request token/application/ACK callback or Riven adopter",
                      "u1ConsumerGap": "not established"},
            "nativeLaunchPerformed": False, "ownerSourcesChanged": False}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--artifacts", type=Path, default=ROOT / ".local/owner-qualification/cubature-70ed8b1")
    parser.add_argument("--check", action="store_true", help="compare with the committed record instead of writing")
    args = parser.parse_args()
    text = refuse_machine_paths(json.dumps(capture(args.artifacts), indent=2) + "\n")
    result = json.loads(text)
    if args.check:
        recorded = json.loads(OUT.read_text(encoding="utf-8"))
        same = ({k: v for k, v in recorded.items() if k != "capturedAtUtc"}
                == {k: v for k, v in result.items() if k != "capturedAtUtc"})
        print(json.dumps({"matchesCommittedRecord": same}))
        return 0 if same else 1
    OUT.write_text(text, encoding="utf-8", newline="\n")
    print(json.dumps({"evidence": OUT.relative_to(ROOT).as_posix(), "sourceCount": len(result["sourcesMatches"]),
                      "sourceMatches": sum(m["matchesIgnoringLineEndings"] for m in result["sourcesMatches"])}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
