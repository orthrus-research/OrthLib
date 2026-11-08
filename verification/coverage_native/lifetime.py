"""Independent reconciliation of the narrow installed R3 lifetime scene.

The scene observes concurrent native builder ownership, host scratch accounting,
queued cancellation and an owner-capture exception. Rebuild return is not a
native builder-pool release. These cases do not close reload, supersession,
admission-before-allocation, owner migration or the complete R3 matrix.
"""
from __future__ import annotations

import json
import re


CASE_IDS = ("concurrent_workers", "queued_cancel", "capture_failure")
DATA_PATH = "data/lifetime-lifecycle.json"
CAPTURES = ("screenshots/lifetime-world.png", "screenshots/main-menu.png")
_ATTEMPTS = ("worker_a", "worker_b", "queued_cancel", "capture_failure")
_BUDGET = {"nativeWorkers": 2, "pooledNativeBuilders": 2, "synchronousNativeBuilders": 1,
           "totalNativeBuilders": 3, "stageWords": 168,
           "stageBytes": 672, "maxLiveStages": 3, "maxStageBytes": 2016}


def _require(condition: bool, label: str) -> None:
    if not condition:
        raise ValueError("Lifetime " + label)


def _object(value, label: str) -> dict:
    _require(isinstance(value, dict), label + " must be an object")
    return value


def _integer(value, label: str, minimum: int = 0, maximum: int = 2**63 - 1) -> int:
    _require(type(value) is int and minimum <= value <= maximum, label + " is outside its integer bound")
    return value


def _positive(row: dict, field: str) -> int:
    return _integer(row.get(field), field, 1)


def _json(value) -> str:
    try:
        return json.dumps(value, sort_keys=True, allow_nan=False)
    except (TypeError, RecursionError, OverflowError) as failure:
        raise ValueError("Lifetime evidence must contain bounded JSON values") from failure


def _exact_integers(value, expected: dict, label: str) -> dict:
    value = _object(value, label)
    _require(set(value) == set(expected), label + " has a changed field inventory")
    for field, required in expected.items():
        _require(_integer(value[field], label + "." + field) == required, label + "." + field + " differs")
    return value


def _stage_accounting(attempts: list[dict], summary: dict) -> dict:
    """Reconstruct occupancy from distinct allocation/release events, not totals."""
    events = []
    for row in attempts:
        created = _positive(row, "stageCreatedSeq")
        released = _positive(row, "stageReleasedSeq")
        _require(created < released and row.get("stageReleased") is True,
                 "every host stage must be released once after allocation")
        events.extend(((created, 1, row["id"]), (released, -1, row["id"])))
    _require(len({event[0] for event in events}) == len(events), "stage event sequences must be distinct")
    active, peak = set(), 0
    for _, delta, identifier in sorted(events):
        if delta == 1:
            _require(identifier not in active, "duplicate staging allocation")
            active.add(identifier)
        else:
            _require(identifier in active, "release without live staging")
            active.remove(identifier)
        peak = max(peak, len(active))
        _require(len(active) <= _BUDGET["maxLiveStages"], "host staging exceeds the registered concurrent bound")
    _require(not active and peak == 3, "four attempts must reconcile to the declared peak and no retained stages")
    expected = {"created": 4, "released": 4, "live": 0, "peakLive": peak, "peakBytes": peak * 672}
    _exact_integers(summary, expected, "staging")
    return expected


def _worker(row: dict, owner: int, workers: list[int], both_held: int, owner_release: int) -> None:
    _require(row.get("dispatch") == "accepted", "worker dispatch must be accepted by updateChunkLater")
    _require(_positive(row, "workerThread") in workers and row["workerThread"] != owner,
             "native preparation must run on an owned worker")
    _positive(row, "builderIdentity")
    _positive(row, "bufferIdentity")
    _require(_positive(row, "modelCalls") <= 4096, "model callback count exceeds the finite fixture bound")
    _require(_integer(row.get("selectedQuads"), "selectedQuads") == 6, "worker must select the complete six-face plan")
    _require(_integer(row.get("stageWordsWritten"), "stageWordsWritten") == 168,
             "worker scratch must contain exactly six native four-vertex seven-word quads")
    vertices = _integer(row.get("nativeVertices"), "native vertex count", 4, 8 * 1024 * 1024 // 28)
    uploaded = _integer(row.get("uploadedBytes"), "native uploaded bytes", 1, 8 * 1024 * 1024)
    _require(vertices % 4 == 0 and uploaded == vertices * 28,
             "native SOLID upload must reconcile to actual four-vertex BLOCK-format output")
    _require(row.get("published") is True and _positive(row, "publicationThread") == owner,
             "successful native preparation must publish on the owner")
    _require(row.get("taskCancelled") is False and row.get("captureFailureCaught") is False,
             "successful worker must not report cancellation/capture failure")
    _require(_integer(row.get("cancelCallbacks"), "cancelCallbacks") == 0, "successful worker unexpectedly cancelled")
    for field in ("cancelStartedSeq", "cancelCallbackSeq", "cancelSeq", "cancelRepeatCallbacks"):
        _require(_integer(row.get(field), field) == 0, "successful worker carries a cancellation event")
    _require(row.get("nativeCancelReturned") is False and row.get("compiledDummy") is False
             and row.get("cancellationEvidence") == "none", "successful worker cancellation state is contradictory")
    sequence = [_positive(row, "captureSeq"), row["stageCreatedSeq"], _positive(row, "workerEnteredSeq"),
                _positive(row, "heldSeq"), both_held, owner_release, _positive(row, "releasedSeq"),
                row["stageReleasedSeq"], _positive(row, "returnedSeq"), _positive(row, "publicationSeq")]
    _require(all(first < second for first, second in zip(sequence, sequence[1:])),
             "worker capture/hold/release/return/publication order differs")
    _require(row.get("workerGlContextAbsent") is True, "native worker must have no current GL context")


def _cancelled(row: dict, failure: bool, both_held: int, owner_release: int) -> None:
    for field in ("workerThread", "builderIdentity", "bufferIdentity", "modelCalls", "selectedQuads",
                  "stageWordsWritten", "nativeVertices", "uploadedBytes", "publicationThread", "workerEnteredSeq", "heldSeq", "releasedSeq",
                  "returnedSeq", "publicationSeq"):
        _require(_integer(row.get(field), field) == 0, "cancelled/failed request acquired work or published: " + field)
    _require(row.get("published") is False and row.get("taskCancelled") is True,
             "cancelled/failed request must be cancelled without publication")
    _require(row.get("nativeCancelReturned") is True, "native host cancellation must return normally")
    _require(_integer(row.get("cancelCallbacks"), "cancelCallbacks") == 1,
             "native cancellation callback must occur exactly once")
    capture = _positive(row, "captureSeq")
    started, callback, returned = (_positive(row, field) for field in
                                   ("cancelStartedSeq", "cancelCallbackSeq", "cancelSeq"))
    _require(both_held < capture < row["stageCreatedSeq"] < started < callback < returned < owner_release,
             "cancellation must complete while both successful workers remain held")
    _require(returned < row["stageReleasedSeq"] < owner_release, "cancelled host scratch cleanup has the wrong order")
    _require(row.get("captureFailureCaught") is failure, "capture failure observation differs from its case")
    _require(row.get("workerGlContextAbsent") is False, "unprepared request cannot claim worker-context observation")
    _require(row.get("compiledDummy") is True and _integer(row.get("cancelRepeatCallbacks"), "repeat callbacks") == 0,
             "cancelled native chunk must remain uncompiled with no repeated cancellation callback")
    if failure:
        _require(row.get("dispatch") == "capture_exception"
                 and row.get("capturePhase") == "create_region_render_cache"
                 and row.get("cancellationEvidence") == "native_finish_callback",
                 "failure must originate in actual native owner capture with observed native finish cleanup")
    else:
        _require(row.get("dispatch") == "accepted" and row.get("cancellationEvidence") == "task_handle",
                 "queued request requires accepted native dispatch and its actual task-handle cancellation")


def validate(profile: dict, scenario: dict, artifacts: dict, images: dict) -> dict:
    """Reconcile exactly the registered live cases; malformed evidence raises ValueError."""
    profile = _object(profile, "profile")
    scenario = _object(scenario, "scenario")
    artifacts = _object(artifacts, "artifacts")
    images = _object(images, "images")
    _require(profile.get("group") == "lifetime" and profile.get("cases") == list(CASE_IDS),
             "profile does not declare the exact three current cases")
    _require(profile.get("artifacts") == [DATA_PATH] and set(artifacts) == {DATA_PATH}, "data inventory differs")
    _require(profile.get("screenshots") == list(CAPTURES) and set(images) == set(CAPTURES), "capture inventory differs")
    for name in CAPTURES:
        image = images[name]
        _require(getattr(image, "width", None) == 960 and getattr(image, "height", None) == 540
                 and type(getattr(image, "rgba", None)) is bytes and len(image.rgba) == 960 * 540 * 4,
                 "capture dimensions or sample storage differ")
    data = _object(artifacts[DATA_PATH], "lifecycle data")
    _require(_integer(data.get("schema"), "schema") == 1 and data.get("group") == "lifetime", "schema/group differs")
    _require(_json(scenario.get("lifecycle")) == _json(data),
             "receipt observations differ from the independent data artifact")
    _require(not any(data.get(field, False) is not False for field in
                     ("completeR3MatrixQualified", "ownerMigrationQualified", "cclRemovalQualified")),
             "scene cannot declare broader R3 closure")
    owner = _positive(data, "ownerThread")
    workers = data.get("workerThreads")
    _require(isinstance(workers, list) and len(workers) == 2, "exactly two owned worker IDs are required")
    workers = [_integer(worker, "worker thread", 1) for worker in workers]
    _require(len(set(workers)) == 2 and owner not in workers, "worker identities must be distinct from each other and owner")
    _exact_integers(data.get("budget"), _BUDGET, "budget")
    plan = _object(data.get("plan"), "plan")
    _require(_integer(plan.get("bakes"), "plan bakes") == 1 and plan.get("shared") is True
             and plan.get("retired") is True, "one shared plan must be baked and retired")
    digest = plan.get("packedSha256Before")
    _require(isinstance(digest, str) and re.fullmatch(r"[0-9a-f]{64}", digest) is not None
             and plan.get("packedSha256After") == digest,
             "shared native plan packed words changed during concurrent use")
    attempts = data.get("attempts")
    _require(isinstance(attempts, list) and len(attempts) == 4, "exactly four native attempts are required")
    for index, raw in enumerate(attempts):
        row = _object(raw, "attempt")
        _require(_integer(row.get("id"), "attempt id", 1) == index + 1 and row.get("case") == _ATTEMPTS[index],
                 "attempt order/identity differs")
        _require(_positive(row, "captureThread") == owner, "native cache capture must run on owner")
        _require(row.get("capturePhase") == "create_region_render_cache", "native cache capture hook was not observed")
        _require(_integer(row.get("planIdentity"), "planIdentity") == (1 if index < 2 else 0),
                 "worker plan sharing or unprepared-request plan identity differs")
    stages = _stage_accounting(attempts, data.get("staging"))
    concurrent = _object(data.get("concurrency"), "concurrency")
    both_held, owner_release = _positive(concurrent, "bothHeldSeq"), _positive(concurrent, "ownerReleaseSeq")
    for field in ("heldRequests", "heldWorkerThreads", "heldBuilderIdentities"):
        values = concurrent.get(field)
        _require(isinstance(values, list) and len(values) == 2, "barrier identity inventory differs: " + field)
        for value in values:
            _integer(value, field, 1)
    _require(concurrent.get("heldRequests") == [1, 2]
             and concurrent.get("heldWorkerThreads") == [row.get("workerThread") for row in attempts[:2]]
             and concurrent.get("heldBuilderIdentities") == [row.get("builderIdentity") for row in attempts[:2]]
             and _positive(concurrent, "sharedPlanIdentity") == 1,
             "owner barrier snapshot does not identify both actual request/worker/builder leases")
    for row in attempts[:2]:
        _worker(row, owner, workers, both_held, owner_release)
    _require({row["workerThread"] for row in attempts[:2]} == set(workers), "two actual workers must participate")
    for field in ("builderIdentity", "bufferIdentity"):
        _require(len({row[field] for row in attempts[:2]}) == 2, "concurrent workers share a mutable native " + field)
    _cancelled(attempts[2], False, both_held, owner_release)
    _cancelled(attempts[3], True, both_held, owner_release)
    _require(attempts[2]["stageReleasedSeq"] < attempts[3]["stageCreatedSeq"],
             "queued host staging must retire before the failed-capture stage is allocated")
    event_fields = ("captureSeq", "stageCreatedSeq", "workerEnteredSeq", "heldSeq", "releasedSeq",
                    "stageReleasedSeq", "returnedSeq", "publicationSeq", "cancelStartedSeq", "cancelCallbackSeq", "cancelSeq")
    events = [row[field] for row in attempts for field in event_fields if row[field] > 0] + [both_held, owner_release]
    _require(sorted(events) == list(range(1, 31)), "the shared sequence ledger must contain exactly thirty distinct observed events")
    teardown = _object(data.get("teardown"), "teardown")
    for field, required in (("workerThreadsAlive", 0), ("createdVbos", 16), ("deletedVbos", 16), ("liveVbos", 0)):
        _require(_integer(teardown.get(field), field) == required, "native teardown count differs: " + field)
    _require(teardown.get("borrowedAtlasAlive") is True, "borrowed native atlas was deleted")
    return {"cases": list(CASE_IDS), "clientThreadId": owner, "simultaneousNativeWorkers": 2, "distinctNativeBuilders": 2,
            "distinctSolidBuffers": 2, "staging": stages, "plansBaked": 1, "plansRetired": 1,
            "packedPlanSha256": digest, "publishedNativeVertices": sum(row["nativeVertices"] for row in attempts[:2]),
            "uploadedSolidBytes": sum(row["uploadedBytes"] for row in attempts[:2]),
            "captureFailureCancellationEvidence": "native_finish_callback",
            "historicalR2ClaimsReused": False, "completeR3MatrixQualified": False,
            "nativeBuilderPoolReturnObserved": False, "admissionBeforeHostAllocationQualified": False}
