"""Regenerate the audit's derived Minecraft sources from the exact archive the catalogue cites.

The archive (Cleanroom 0.7.12-alpha userdev's minecraft-patched.jar) and Vineflower are found by the SHA-256
the evidence manifest records. Every selected class and every derived source must hash as recorded, so the
regenerated sources are the ones the citations were written against. Output stays in .local: derived Minecraft
sources are never committed or redistributed.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from platform_target import load_target, resolve_jdk  # noqa: E402
from workspace import NATIVE_OUT, ROOT, cached, sha256  # noqa: E402

MANIFEST = ROOT / "evidence/world-compatibility-candidates.json"
VINEFLOWER = "https://repo1.maven.org/maven2/org/vineflower/vineflower/1.11.2/vineflower-1.11.2.jar"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--java-home", type=Path, help="the platform JDK (default $ORTHLIB_JAVA_HOME, else $JAVA_HOME)")
    parser.add_argument("--vineflower", type=Path, help=f"vineflower-1.11.2.jar if not in a Gradle cache ({VINEFLOWER})")
    args = parser.parse_args()
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    decompilation, artifact = manifest["nativeDecompilation"], manifest["baseline"]["nativeArtifact"]
    native = cached("minecraft-patched.jar", artifact["sha256"])
    vineflower = args.vineflower or cached("vineflower-1.11.2.jar", decompilation["decompiler"]["sha256"])
    if sha256(vineflower.read_bytes()) != decompilation["decompiler"]["sha256"]:
        raise SystemExit("Vineflower differs from the recorded decompiler")
    java = Path(resolve_jdk(load_target(ROOT), args.java_home)["home"]) / "bin" / "java"
    with tempfile.TemporaryDirectory() as scratch:
        subset, out = Path(scratch) / "subset.jar", Path(scratch) / "out"
        with zipfile.ZipFile(native) as original, zipfile.ZipFile(subset, "w") as selected:
            for name, digest in decompilation["classHashes"].items():
                data = original.read(name)
                if sha256(data) != digest:
                    raise SystemExit(f"{name} differs from the recorded class")
                selected.writestr(name, data)
        out.mkdir()
        subprocess.run([str(java), "-Xmx2G", "-jar", str(vineflower), "-log=WARN", f"-e={native}", str(subset), str(out)],
                       check=True, capture_output=True)
        derived = {path.relative_to(out).as_posix(): sha256(path.read_bytes()) for path in out.rglob("*.java")}
        if derived != decompilation["sourceHashes"]:
            changed = sorted(set(derived.items()) ^ set(decompilation["sourceHashes"].items()))
            raise SystemExit(f"Derived sources differ from the recorded ones: {changed[:5]}")
        shutil.rmtree(NATIVE_OUT, ignore_errors=True)
        shutil.copytree(out, NATIVE_OUT)
    print(json.dumps({"classes": len(decompilation["classHashes"]), "sources": len(derived),
                      "output": NATIVE_OUT.relative_to(ROOT).as_posix()}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
