"""Validate explicit native receipts, input identities and screenshots; exit status alone is insufficient."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import struct
import zlib

from launch import ROOT, describe, source_inputs
from platform_target import load_target, target_identity, validate_client_graphics, validate_receipt_platform

BASE_CHECKS = {"orthlib_loaded", "mui_absent", "adapter_absent", "core_contract_usable", "no_world_or_connection"}
MUI_CHECKS = {"orthlib_loaded", "exact_mui_version", "initial_binding", "named_region", "initial_style",
              "manifest_reload_invalidates_cache", "open_panel_retained", "reloaded_binding", "reloaded_style",
              "native_texture_reload", "missing_image_fallback", "malformed_manifest_fallback", "independent_style_fallback",
              "invalid_png_fallback", "wrong_dimensions_fallback", "explicit_null_native_fallback",
              "style_null_restores_default", "native_resize", "unknown_theme_preserves_native", "existing_native_theme",
              "lease_releases_provider", "borrowed_texture_preserved", "no_world_or_connection"}
for cycle in range(1, 4):
    MUI_CHECKS.update(f"{name}_{cycle}" for name in
                      ("native_close", "closed_color_fallback", "mui_stack_released", "repeated_close_harmless"))
MUI_CHECKS.update({"fresh_reopen_1", "fresh_reopen_2"})
MUI_SHOTS = {"01-initial.png", "02-manifest-reload.png", "03-texture-reload.png", "04-missing-fallback.png",
             "05-malformed-fallback.png", "06-explicit-null.png", "07-resized.png", "08-closed.png"}
MUI_CHECKS.update("pixels_" + name.removesuffix(".png") for name in MUI_SHOTS if name != "08-closed.png")
MUI_CHECKS.update("region_pixels_" + name.removesuffix(".png") for name in
                  ("01-initial.png", "02-manifest-reload.png", "03-texture-reload.png", "07-resized.png"))


def screenshot_shape(data: bytes) -> tuple[int, int]:
    """Check complete PNG framing, checksums and bounded decoded row sizes without another dependency."""
    if len(data) < 57 or len(data) > 32 * 1024 * 1024 or data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("Invalid framebuffer PNG signature/length")
    offset = 8
    shape = None
    compressed = bytearray()
    ended = False
    while offset < len(data):
        if offset + 12 > len(data):
            raise ValueError("Truncated framebuffer PNG chunk")
        length = struct.unpack(">I", data[offset:offset + 4])[0]
        kind = data[offset + 4:offset + 8]
        end = offset + 12 + length
        if end > len(data):
            raise ValueError("Framebuffer PNG chunk exceeds source")
        payload = data[offset + 8:offset + 8 + length]
        expected_crc = struct.unpack(">I", data[offset + 8 + length:end])[0]
        if zlib.crc32(kind + payload) & 0xFFFFFFFF != expected_crc:
            raise ValueError("Framebuffer PNG checksum mismatch")
        if offset == 8 and kind != b"IHDR":
            raise ValueError("Framebuffer PNG does not begin with IHDR")
        if kind == b"IHDR":
            if shape is not None or length != 13:
                raise ValueError("Invalid framebuffer PNG header")
            width, height, bits, color, compression, filtering, interlace = struct.unpack(">IIBBBBB", payload)
            if (width, height) != (1280, 720) or bits != 8 or color not in (2, 6) or (compression, filtering, interlace) != (0, 0, 0):
                raise ValueError("Unexpected framebuffer PNG shape or encoding")
            shape = width, height, 3 if color == 2 else 4
        elif kind == b"IDAT":
            compressed.extend(payload)
        elif kind == b"IEND":
            if length != 0 or end != len(data):
                raise ValueError("Invalid framebuffer PNG end")
            ended = True
        offset = end
    if shape is None or not compressed or not ended:
        raise ValueError("Framebuffer PNG is incomplete")
    width, height, channels = shape
    expected_bytes = height * (1 + width * channels)
    decoder = zlib.decompressobj()
    pixels = decoder.decompress(compressed, expected_bytes + 1)
    if len(pixels) != expected_bytes or not decoder.eof or decoder.unconsumed_tail or decoder.unused_data:
        raise ValueError("Framebuffer PNG compressed rows are invalid")
    stride = 1 + width * channels
    if any(pixels[row * stride] > 4 for row in range(height)):
        raise ValueError("Framebuffer PNG has an invalid row filter")
    return width, height


def validate(run_root: Path) -> dict:
    run_root = run_root.resolve(strict=True)
    if run_root.parent != (ROOT / "run/native").resolve():
        raise ValueError("Run directory is outside this project's native evidence root")
    plan = json.loads((run_root / "launch.json").read_text(encoding="utf-8"))
    evidence = run_root / "evidence"
    prelaunch = json.loads((evidence / "prelaunch.json").read_text(encoding="utf-8"))
    receipt = json.loads((evidence / "receipt.json").read_text(encoding="utf-8"))
    scenario = plan["scenario"]
    if scenario not in ("mui", "base") or plan.get("schema") != 2:
        raise ValueError("Unknown native launch schema/scenario")
    target = load_target(ROOT)
    platform = target_identity(ROOT, target)
    if plan.get("runId") != run_root.name or plan.get("target") != target or plan.get("platform") != platform:
        raise ValueError("Native launch platform/identity differs from the selected target")
    for document in (prelaunch, receipt):
        if (document.get("schema") != 2 or document.get("runId") != run_root.name
                or document.get("scenario") != scenario or document.get("platform") != platform):
            raise ValueError("Native receipt identity mismatch")
    if receipt.get("status") != "passed" or receipt.get("errors") != []:
        raise ValueError("Native receipt reports failure")
    if plan.get("state") != "exited" or plan.get("launcherExitCode") != 0:
        raise ValueError("Native launcher did not exit successfully")
    validate_receipt_platform(receipt, target)
    validate_client_graphics(receipt, target)
    mapping = "MCP development JARs on Cleanroom userdev"
    if plan.get("testedArtifactMapping") != mapping or prelaunch.get("testedArtifactMapping") != mapping:
        raise ValueError("Native artifact mappings differ from this userdev collector")
    if plan.get("installableArtifactRuntimeQualified") is not False:
        raise ValueError("Userdev launch cannot qualify installable artifacts")
    if receipt.get("modularuiLoaded") != (scenario == "mui"):
        raise ValueError("Optional dependency loaded state differs from the selected scenario")
    if any(receipt.get(name) is not False for name in ("humanVisualAcceptance", "physicalInput", "fullPackQualified")):
        raise ValueError("Unsupported qualification claim in native receipt")
    expected = MUI_CHECKS if scenario == "mui" else BASE_CHECKS
    checks = receipt.get("checks")
    if not isinstance(checks, dict) or set(checks) != expected or any(value.get("passed") is not True for value in checks.values()):
        raise ValueError(f"Native assertion inventory failed or changed: expected {sorted(expected)}, got {sorted(checks or {})}")
    if prelaunch.get("sourceInputs") != plan.get("sourceInputs") or source_inputs(ROOT) != plan.get("sourceInputs"):
        raise ValueError("Source inputs changed after native preparation")
    if prelaunch.get("candidateArtifacts") != plan.get("candidateArtifacts"):
        raise ValueError("Native candidate artifacts differ from launch selection")
    dependencies = prelaunch.get("resolvedRuntime")
    if not isinstance(dependencies, list) or not dependencies:
        raise ValueError("Native dependency inventory is missing")
    for record in plan["sourceInputs"] + plan["candidateArtifacts"] + plan["candidateArtifactSnapshots"] + dependencies:
        actual = describe(Path(record["path"]))
        if any(actual[key] != record.get(key) for key in ("path", "bytes", "sha256")):
            raise ValueError(f"Native input drift: {record['path']}")
    required_shots = MUI_SHOTS if scenario == "mui" else {"01-base-menu.png"}
    shots = receipt.get("screenshots")
    if not isinstance(shots, list) or set(shots) != {"screenshots/" + name for name in required_shots} or len(shots) != len(required_shots):
        raise ValueError("Native screenshot inventory differs from the scenario contract")
    screenshots = []
    for relative in shots:
        path = evidence / relative
        data = path.read_bytes()
        width, height = screenshot_shape(data)
        screenshots.append({**describe(path), "width": width, "height": height})
    return {"schema": 2, "runId": run_root.name, "scenario": scenario, "status": "passed",
            "platform": platform,
            "collectedAtUtc": datetime.now(timezone.utc).isoformat(), "assertions": len(checks),
            "launch": describe(run_root / "launch.json"), "prelaunch": describe(evidence / "prelaunch.json"),
            "receipt": describe(evidence / "receipt.json"), "events": describe(evidence / "events.jsonl"),
            "screenshots": screenshots, "candidateArtifacts": plan["candidateArtifactSnapshots"],
            "sourceInputCount": len(plan["sourceInputs"]), "resolvedRuntimeCount": len(dependencies),
            "testedArtifactMapping": "MCP development JARs on Cleanroom userdev",
            "installableArtifactRuntimeQualified": False, "fullPackQualified": False,
            "humanVisualAcceptance": False, "physicalInput": False}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("run_id")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,79}", args.run_id):
        parser.error("Invalid run identifier")
    run_root = ROOT / "run/native" / args.run_id
    try:
        result = validate(run_root)
    except (OSError, ValueError, KeyError, TypeError) as error:
        parser.exit(1, f"Native collection rejected: {error}\n")
    destination = run_root / "evidence/collection.json"
    with destination.open("x", encoding="utf-8") as output:
        output.write(json.dumps(result, indent=2) + "\n")
    print(json.dumps({"status": result["status"], "assertions": result["assertions"],
                      "captures": len(result["screenshots"]), "collection": str(destination)}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
