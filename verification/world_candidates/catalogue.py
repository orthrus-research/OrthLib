"""Check every citation in docs/world-compatibility-candidates.md and write its evidence manifest.

Cubature and Riven citations are GitHub permalinks; each must name a file and line that exist at its commit in
a sibling checkout (see workspace.py). Native citations are rows of the document's "Native source citations"
table; each must name a line of a regenerated source (decompile.py) that hashes as recorded and lies in the
member the row states. The manifest records repositories, commits, repository-relative paths and hashes only.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
from workspace import NATIVE_OUT, PERMALINK, ROOT, enclosing_member, sha256, show  # noqa: E402

DOCUMENT = "docs/world-compatibility-candidates.md"
MANIFEST = ROOT / "evidence/world-compatibility-candidates.json"
PROBES = "evidence/world-assumption-probes.json"
NATIVE_ROW = re.compile(r"^\| (N-[A-Za-z-]+) \| `([^`]+)` \| (\d+) \| `([^`]+)` \|$", re.M)
KINDS = {"orthrus-research/Cubature": "cubature-source", "orthrus-research/Riven": "riven-context"}


def references(text: str, recorded: dict) -> dict:
    definitions = dict(re.findall(r"^\[([NCR]-[A-Za-z-]+)\]: (\S+)$", text, re.M))
    rows = {name: (path, int(line), member) for name, path, line, member in NATIVE_ROW.findall(text)}
    out = {}
    for name, target in sorted(definitions.items()):
        if name.startswith("N-"):
            if target != "#native-source-citations" or name not in rows:
                raise ValueError(f"{name}: native citations link to the table and have a row")
            path, line, member = rows[name]
            source = NATIVE_OUT / path
            if not source.is_file():
                raise SystemExit(f"Missing {path}; run verification/world_candidates/decompile.py first")
            data = source.read_bytes()
            if sha256(data) != recorded.get(path):
                raise ValueError(f"{name}: {path} differs from the recorded derived source")
            found = enclosing_member(data.decode("utf-8"), line, Path(path).stem)
            if found != member:
                raise ValueError(f"{name}: line {line} lies in {found}, not {member}")
            out[name] = {"kind": "exact-native-derived-source", "path": path, "line": line, "member": member,
                         "sha256": sha256(data)}
            continue
        match = PERMALINK.fullmatch(target)
        if not match:
            raise ValueError(f"{name}: not a GitHub permalink: {target}")
        repository, commit, path, line = match["repository"], match["commit"], match["path"], int(match["line"])
        data = show(repository, commit, path)
        if not 1 <= line <= len(data.decode("utf-8").splitlines()):
            raise ValueError(f"{name}: line {line} outside {path}")
        out[name] = {"kind": KINDS[repository], "repository": repository, "commit": commit, "path": path,
                     "line": line, "sha256": sha256(data)}
    if set(rows) - set(definitions):
        raise ValueError(f"Table rows without a citation: {sorted(set(rows) - set(definitions))}")
    return out


def candidates(text: str, refs: dict) -> list:
    headings = list(re.finditer(r"^### (W\d{2}) \((P[0-3])\)\s*[^\n]*", text, re.M))
    if [m[1] for m in headings] != [f"W{i:02}" for i in range(1, len(headings) + 1)]:
        raise ValueError("Candidate headings must run W01, W02, ... in order")
    entries = []
    for i, heading in enumerate(headings):
        body = text[heading.end():headings[i + 1].start() if i + 1 < len(headings) else len(text)]
        body = re.split(r"^## ", body, maxsplit=1, flags=re.M)[0]
        labels = sorted({label for label in re.findall(r"\[[^\]\n]+\]\[([^\]\n]+)\]", body) if label in refs})
        fields = {}
        for field in ("Coverage", "Candidate"):
            found = re.search(r"\*\*" + field + r":\*\*\s*(.*?)(?=\n\s*\n|\Z)", body, re.S)
            if found:
                fields[field.lower() + "Markdown"] = found[1].strip()
        entries.append({"id": heading[1], "priority": heading[2], "title": heading[0].split(")", 1)[1].strip(" —-"),
                        "catalogueLine": text[:heading.start()].count("\n") + 1, "sourceLabels": labels,
                        "sources": [refs[label] for label in labels], **fields})
    return entries


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true", help="compare with the committed manifest instead of writing")
    args = parser.parse_args()
    previous = json.loads(MANIFEST.read_text(encoding="utf-8"))
    decompilation, baseline = previous["nativeDecompilation"], previous["baseline"]
    document = (ROOT / DOCUMENT).read_bytes()
    text = document.decode("utf-8")
    refs = references(text, decompilation["sourceHashes"])
    entries = candidates(text, refs)
    commits = {(r["repository"], r["commit"]) for r in refs.values() if "repository" in r}
    cubature = sorted(c for repository, c in commits if repository == "orthrus-research/Cubature")
    riven = sorted(c for repository, c in commits if repository == "orthrus-research/Riven")
    if len(cubature) != 1 or len(riven) > 1:
        raise ValueError(f"One Cubature snapshot and at most one Riven commit expected: {cubature} {riven}")
    lock = baseline["rivenRuntimeLock"]
    lock_data = show("orthrus-research/Riven", lock["commit"], lock["path"])
    if sha256(lock_data) != lock["sha256"]:
        raise ValueError("Riven runtime lock differs from the recorded one")
    probes = (ROOT / PROBES).read_bytes()
    files = {(r.get("repository", "native"), r.get("commit"), r["path"]): r for r in refs.values()}
    result = {
        "schema": 2, "capturedAtUtc": datetime.now(timezone.utc).isoformat(),
        "catalogue": {"path": DOCUMENT, "sha256": sha256(document), "candidateCount": len(entries)},
        "scope": previous["scope"],
        "cubature": {"repository": "orthrus-research/Cubature", "commit": cubature[0],
                     "arrivalApiNotice": previous["cubature"]["arrivalApiNotice"]},
        "baseline": {**baseline, "rivenRuntime": {**baseline["rivenRuntime"]}},
        "nativeDecompilation": decompilation,
        "standaloneProbes": {"path": PROBES, "sha256": sha256(probes), "results": json.loads(probes)["results"]},
        "priorityCounts": {p: sum(e["priority"] == p for e in entries) for p in ("P0", "P1", "P2", "P3")},
        "sourceAnchorCount": len(refs), "sourceFileCount": len(files),
        "sourceFiles": sorted(({k: r[k] for k in ("kind", "repository", "commit", "path", "sha256") if k in r}
                               for r in files.values()), key=lambda r: (r.get("repository", ""), r["path"])),
        "references": refs, "candidates": entries,
    }
    text_out = json.dumps(result, indent=2) + "\n"
    if re.search(r"[A-Za-z]:[\\/]|<root>|<riven>|<cubature>|<gradle-home>|\.local[\\/]", text_out):
        raise ValueError("A machine path or placeholder would enter the manifest")
    if args.check:
        fresh = json.loads(text_out)
        same = ({k: v for k, v in previous.items() if k != "capturedAtUtc"}
                == {k: v for k, v in fresh.items() if k != "capturedAtUtc"})
        print(json.dumps({"matchesCommittedManifest": same}))
        return 0 if same else 1
    MANIFEST.write_text(text_out, encoding="utf-8", newline="\n")
    print(json.dumps({"candidates": len(entries), "priorities": result["priorityCounts"], "citations": len(refs),
                      "sourceFiles": len(files), "manifest": MANIFEST.relative_to(ROOT).as_posix()}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
