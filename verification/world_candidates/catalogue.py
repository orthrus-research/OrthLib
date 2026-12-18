"""Check every citation in docs/world-compatibility-candidates.md, offline.

Cubature and Riven citations are GitHub permalinks; each must name a file and line that exist at its commit in
a local clone, found as $CUBATURE_HOME / $RIVEN_HOME or a sibling checkout (see workspace.py; a bare clone works).
Native citations are rows of the document's "Native source citations" table: each must have its row, and when
a derived source tree is present in the local work folder, name a line that lies in the member the row states.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import sys

sys.path.insert(0, str(Path(__file__).resolve().parent))
from workspace import NATIVE_OUT, PERMALINK, ROOT, enclosing_member, sha256, show  # noqa: E402

DOCUMENT = "docs/world-compatibility-candidates.md"
NATIVE_ROW = re.compile(r"^\| (N-[A-Za-z-]+) \| `([^`]+)` \| (\d+) \| `([^`]+)` \|$", re.M)
KINDS = {"orthrus-research/Cubature": "cubature-source", "orthrus-research/Riven": "riven-context"}


def references(text: str, recorded: dict | None = None) -> dict:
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
                out[name] = {"kind": "native-derived-source", "path": path, "line": line, "member": member}
                continue
            data = source.read_bytes()
            if recorded is not None and sha256(data) != recorded.get(path):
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
    parser.parse_args()
    text = (ROOT / DOCUMENT).read_text(encoding="utf-8")
    refs = references(text)
    entries = candidates(text, refs)
    commits = {(r["repository"], r["commit"]) for r in refs.values() if "repository" in r}
    cubature = sorted(c for repository, c in commits if repository == "orthrus-research/Cubature")
    riven = sorted(c for repository, c in commits if repository == "orthrus-research/Riven")
    if len(cubature) != 1 or len(riven) > 1:
        raise ValueError(f"One Cubature snapshot and at most one Riven commit expected: {cubature} {riven}")
    print(json.dumps({"candidates": len(entries), "citations": len(refs), "cubature": cubature, "riven": riven}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
