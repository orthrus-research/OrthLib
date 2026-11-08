"""Read-only structural/evidence validation for the prepared R3 reconciliation.

This checks bindings, not semantic sufficiency. Reviewers must approve each
operation-to-case mapping. No source occurrence is promoted to an executed test.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import zipfile
from collections import Counter
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]


def sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read(path: Path):
    return json.loads(path.read_text(encoding="utf-8"))


def pointer(document, value):
    if value in ("", "#"):
        return document
    if value.startswith("#"):
        value = value[1:]
    if not value.startswith("/"):
        raise ValueError(f"Not a JSON pointer: {value}")
    for part in value[1:].split("/"):
        part = part.replace("~1", "/").replace("~0", "~")
        document = document[int(part)] if isinstance(document, list) else document[part]
    return document


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path,
                        default=ROOT / "verification/rendering/r3-final-reconciliation.json")
    parser.add_argument("--require-complete", action="store_true")
    args = parser.parse_args()
    manifest = read(args.manifest)
    errors = []
    checked = set()

    def expect(condition, detail):
        if not condition:
            errors.append(detail)

    def bound(record):
        path = Path(record["path"])
        if not path.is_absolute():
            path = ROOT / path
        if (str(path), record["sha256"]) not in checked:
            expect(path.is_file(), f"Missing input: {path}")
            if path.is_file():
                expect(sha(path) == record["sha256"], f"Changed input: {path}")
            checked.add((str(path), record["sha256"]))
        return path

    inputs = {key: read(bound(value)) for key, value in manifest["inputs"].items()}
    approval = manifest.get("semanticApproval")
    if approval:
        for section, expected_sha256 in approval["sectionSha256"].items():
            canonical = json.dumps(manifest[section], sort_keys=True,
                                   separators=(",", ":")).encode("utf-8")
            expect(hashlib.sha256(canonical).hexdigest() == expected_sha256,
                   f"Changed approved semantic section: {section}")
    for document in manifest.get("contextDocuments", {}).values():
        bound(document)
    inventory = inputs["inventory"]
    ledger = inputs["dispositions"]
    source = {row["id"]: row for row in inventory["sourceObligations"]}
    expected_members = {}
    for fi, file in enumerate(ledger["files"]):
        bound({"path": str(Path(manifest["ownerSourceRoot"]) / file["file"]),
               "sha256": file["sha256"]})
        for mi, member in enumerate(file["members"]):
            expected_members[f"/files/{fi}/members/{mi}"] = (file, member)

    members = manifest["members"]
    expect(len(members) == 611 == len(expected_members), "Member count is not exactly 611")
    expect(len({m["id"] for m in members}) == 611, "Member IDs are not unique")
    expect({m["sourcePointer"] for m in members} == set(expected_members),
           "Source member partition differs from frozen ledger")
    claims = manifest["operationClaims"]
    actual_ids = []
    for member in members:
        file, original = expected_members[member["sourcePointer"]]
        expect(member["file"] == file["file"] and member["sourceSha256"] == file["sha256"]
               and member["enclosingMember"] == original["enclosingMember"],
               f"Changed member identity: {member['id']}")
        expect(member["occurrenceIds"] == original["occurrenceIds"],
               f"Changed occurrence assignment: {member['id']}")
        expect(member["occurrenceAccounting"] == original["occurrenceAccounting"],
               f"Changed occurrence kinds: {member['id']}")
        expect(member["sourceReviewOnly"] is True and member["ownerMemberExecuted"] is False,
               f"False member execution promotion: {member['id']}")
        expect(member["ownerMigrationStatus"] == "not-implemented-or-qualified",
               f"Owner migration promotion: {member['id']}")
        expect(bool(member["aspects"]), f"No semantic aspects: {member['id']}")
        for aspect in member["aspects"]:
            expect(bool(aspect["rationale"]), f"Missing semantic rationale: {member['id']}")
            for claim in aspect.get("claimIds", []):
                expect(claim in claims, f"Unknown operation {claim}: {member['id']}")
                if claim in claims:
                    expected_status = ("pending-qualification" if claims[claim]["status"] == "pending-qualification"
                                       else "evidence-linked")
                    expect(aspect["status"] == expected_status,
                           f"Stale claim/aspect state: {member['id']}/{claim}")
            expect(aspect["status"] != "passed", f"Blanket aspect pass: {member['id']}")
        actual_ids.extend(member["occurrenceIds"])
    expect(len(actual_ids) == 4668 and set(actual_ids) == set(source), "Source ID set mismatch")
    expect(all(count == 1 for count in Counter(actual_ids).values()), "Duplicate source ID assignment")
    occurrence_rows = manifest["occurrences"]
    expect(len(occurrence_rows) == 4668, "Occurrence index count mismatch")
    member_by_id = {m["id"]: m for m in members}
    expect(len({row["id"] for row in occurrence_rows}) == 4668, "Occurrence index duplicate")
    for row in occurrence_rows:
        original = source[row["id"]]
        member = member_by_id[row["memberId"]]
        expect(row["id"] in member["occurrenceIds"] and row["kind"] == original["kind"],
               f"Occurrence index mismatch: {row['id']}")
        expect(row["executionClaim"] is False, f"Occurrence execution promotion: {row['id']}")
        expect(row["aspectIndexes"] and all(0 <= i < len(member["aspects"])
               for i in row["aspectIndexes"]), f"Unmapped aspect: {row['id']}")
    dependency_ids = [i for member in members for aspect in member["aspects"]
                      if aspect["kind"] == "dependency-or-addon-abi"
                      for i in aspect["occurrenceIds"]]
    expect(len(dependency_ids) == 2182 and len(set(dependency_ids)) == 2182,
           "Dependency/signature partition is not exactly 2182 IDs")

    inheritance = manifest["boundedInheritance"]
    old_core, current_core = bound(inheritance["oldCore"]), bound(inheritance["currentCore"])
    with zipfile.ZipFile(old_core) as old_zip, zipfile.ZipFile(current_core) as current_zip:
        old_names = sorted(n for n in old_zip.namelist() if n.endswith(".class"))
        expect(old_names == [entry["name"] for entry in inheritance["entries"]],
               "Class inheritance list omits or adds historical entries")
        expect(len(old_names) == inheritance["comparedClassCount"] == 184,
               "Unexpected inherited class count")
        for entry in inheritance["entries"]:
            old_bytes, current_bytes = old_zip.read(entry["name"]), current_zip.read(entry["name"])
            expect(old_bytes == current_bytes and hashlib.sha256(old_bytes).hexdigest() == entry["sha256"],
                   f"Changed inherited class: {entry['name']}")

    evidence = manifest["evidence"]
    documents = {}
    for key, entry in evidence.items():
        documents[key] = read(bound(entry))
        expect(documents[key].get("status") == "passed", f"Nonpassing evidence: {key}")
        for attachment in entry.get("boundAttachments", []):
            bound(attachment)
        if entry["kind"] == "native-collection":
            collection = documents[key]
            expect(collection.get("status") == "passed", f"Nonpassing collection: {key}")
            receipt = read(bound(collection["receipt"]))
            expect(receipt.get("status") == "passed", f"Nonpassing receipt: {key}")
            documents[key + ":receipt"] = receipt
            orthlib = [a for a in collection["candidateArtifacts"] if a["role"] == "orthlib"]
            expect(len(orthlib) == 1 and orthlib[0]["sha256"] == manifest["productionArtifactSha256"],
                   f"Production artifact mismatch: {key}")
            for artifact in collection["candidateArtifacts"]:
                bound(artifact)
            bound(collection["sourceArchive"])
            for screenshot in collection.get("screenshots", []):
                bound(screenshot)

    pending = []
    for key, claim in claims.items():
        if claim["status"] == "pending-qualification":
            pending.append(key)
            expect(not claim["bindings"], f"Pending claim has misleading evidence: {key}")
            continue
        expect(claim["status"] == "bounded-evidence-bound", f"Unknown claim state: {key}")
        expect(bool(claim["bindings"]) and bool(claim["limitations"]), f"Unbounded claim: {key}")
        for binding in claim["bindings"]:
            eid = binding["evidenceId"]
            document = documents[eid]
            for check in binding.get("checks", []):
                expect(documents[eid + ":receipt"]["checks"][check]["passed"] is True,
                       f"Failed native check {eid}/{check}")
            for value in binding.get("pointers", []):
                pointer(document, value)
            for selection in binding.get("artifacts", []):
                matches = [a for a in document.get("artifacts", [])
                           if Path(a["path"]).name == selection["basename"]]
                expect(len(matches) == 1, f"Artifact selector mismatch {eid}/{selection['basename']}")
                if len(matches) != 1:
                    continue
                raw = read(bound(matches[0]))
                for value in selection.get("pointers", [""]):
                    pointer(raw, value)
                for rows in selection.get("rowSelections", []):
                    population = pointer(raw, rows["pointer"])
                    expect(isinstance(population, list), f"Selected rows are not an array: {key}")
                    selected = []
                    for row in population:
                        admitted = True
                        for condition in rows.get("where", []):
                            value = pointer(row, condition["pointer"])
                            op = condition["op"]
                            if op == "eq":
                                admitted &= value == condition["value"]
                            elif op == "in":
                                admitted &= value in condition["value"]
                            elif op == "regex":
                                admitted &= re.fullmatch(condition["value"], value) is not None
                            elif op == "nonempty":
                                admitted &= bool(value)
                            else:
                                raise ValueError(f"Unknown row predicate: {op}")
                        if admitted:
                            selected.append(row)
                    expect(len(selected) == rows["count"], f"Case subset count mismatch: {key}/{rows['name']}")
                    if rows.get("uniqueBy"):
                        tuples = {tuple(pointer(row, field) for field in rows["uniqueBy"])
                                  for row in selected}
                        expect(len(tuples) == len(selected), f"Duplicate case tuples: {key}/{rows['name']}")
                    for invariant in rows.get("allEqual", []):
                        expect(all(pointer(row, invariant["pointer"]) == invariant["value"]
                                   for row in selected), f"Case invariant failed: {key}/{rows['name']}")
            expect(bool(binding["caseScope"]), f"No bounded case description: {key}")

    groups = manifest["coverageGroups"]
    expect({g["id"] for g in groups} == {g["id"] for g in inputs["coverageMap"]["groups"]},
           "Coverage group set mismatch")
    for group in groups:
        original = next(g for g in inputs["coverageMap"]["groups"] if g["id"] == group["id"])
        for field in ("minimumCases", "oracles"):
            rows = group[field]
            expect([r["requirement"] for r in rows] == original["requiredFixture"][field],
                   f"Changed group requirement: {group['id']}/{field}")
            for row in rows:
                expect(bool(row["claimIds"]) and all(c in claims for c in row["claimIds"]),
                       f"Unmapped group requirement: {group['id']}/{field}")
        expect(group["ownerMigrationQualified"] is False, f"Owner group promotion: {group['id']}")
    expect({g["id"] for g in manifest["gapFamilies"]} == {g["id"] for g in ledger["gaps"]},
           "Gap family set mismatch")
    for gap in manifest["gapFamilies"]:
        expect(all(c in claims for c in gap["claimIds"]), f"Unknown gap operation: {gap['id']}")
        expect(gap["ownerMigrationQualified"] is False, f"Owner gap promotion: {gap['id']}")
    conditional = manifest["conditionalPlan"]
    conditional_documents = {key: read(bound(value))
                             for key, value in conditional.get("evidence", {}).items()}
    world_rows = conditional["world25"]
    expect(len(world_rows) == 25 and {row["id"] for row in world_rows}
           == {f"W{i:02d}" for i in range(1, 26)}, "World catalogue accounting mismatch")
    for row in world_rows + conditional["gates"]:
        if row["id"].startswith("W") and row["id"] != "W3":
            expect(row["allFamilyBehaviorImplemented"] is False and bool(row["remainingOwnerScope"]),
                   f"World family overpromotion: {row['id']}")
            expect(bool(row["proofBindings"]), f"No named world evidence: {row['id']}")
        for proof in row.get("proofBindings", []):
            document = conditional_documents[proof["evidenceId"]]
            for check in proof.get("checks", []):
                expect(document["checks"][check]["passed"] is True,
                       f"Failed conditional prerequisite: {row['id']}/{check}")
            for value in proof.get("pointers", []):
                pointer(document, value)
    for name in ("ownerMigrationQualified", "cclRemovalQualified", "addonAbiQualified",
                 "fullPackQualified", "humanVisualAcceptance"):
        expect(manifest["qualification"][name] is False, f"Unqualified promotion: {name}")
    final_review = manifest["finalReview"]
    for review in final_review:
        if review["status"] == "reviewed":
            expect(bool(review.get("reviewer")) and bool(review.get("decision"))
                   and bool(review.get("evidenceRefs")), f"Unsubstantiated final review: {review['id']}")
            for reference in review.get("evidenceRefs", []):
                record = pointer(manifest, "/" + reference.replace(".", "/"))
                expect(isinstance(record, dict) and "path" in record and "sha256" in record,
                       f"Final review reference is not hash-bound: {review['id']}/{reference}")
                if isinstance(record, dict) and "path" in record and "sha256" in record:
                    bound(record)
    complete = not pending and all(g["status"] == "reviewed" for g in final_review)
    expect(manifest["qualification"]["libraryScopeComplete"] == complete,
           "Library completion disagrees with pending claims/final review")
    if args.require_complete:
        expect(complete, "Final library acceptance remains incomplete")
    result = {"status": "passed" if not errors else "failed", "mode": "read-only-bindings",
              "semanticSufficiencyAutomaticallyProved": False,
              "members": len(members), "sourceOccurrences": len(actual_ids),
              "coverageGroups": len(groups), "gapFamilies": len(manifest["gapFamilies"]),
              "boundFiles": len(checked), "pendingClaims": pending,
              "pendingFinalReview": [g["id"] for g in final_review if g["status"] != "reviewed"],
              "libraryScopeComplete": complete, "errors": errors}
    print(json.dumps(result, indent=2))
    return 0 if not errors else 1


if __name__ == "__main__":
    raise SystemExit(main())
