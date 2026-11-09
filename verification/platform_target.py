"""Exact platform admission shared by OrthLib build and native evidence tools."""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
import subprocess


def load_target(root: Path) -> dict:
    """Load a complete production target; this lane never silently enables preview."""
    target = json.loads((root / "verification/platform.json").read_text(encoding="utf-8"))
    try:
        if type(target["schema"]) is not int or target["schema"] != 1:
            raise ValueError("Unknown platform target schema")
        if not isinstance(target["id"], str) or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,119}", target["id"]):
            raise ValueError("Invalid platform target identity")
        java = target["java"]
        if any(type(java[key]) is not int for key in ("major", "classfileMajor", "classfileMinor")):
            raise ValueError("Java target versions must be integers")
        if (java["major"], java["classfileMajor"], java["classfileMinor"]) != (26, 70, 0):
            raise ValueError("This production lane requires Java 26 classfile 70.0")
        if target["preview"] is not False:
            raise ValueError("Preview bytecode has not been admitted to the production target")
        if not isinstance(java["runtimeVersion"], str) or not re.fullmatch(r"26(?:\.\d+)+\+\d+(?:[-.][A-Za-z0-9]+)*", java["runtimeVersion"]):
            raise ValueError("An exact Java 26 runtime build is required")
        if not isinstance(java["vendor"], str) or not java["vendor"].strip():
            raise ValueError("Java vendor is required")
        if not isinstance(java["defaultHome"], str) or not java["defaultHome"].strip():
            raise ValueError("A default Java home is required")
        for key in ("cleanroom", "cleanroomGradle"):
            value = target[key]
            if not isinstance(value["version"], str) or not re.fullmatch(r"\d+\.\d+\.\d+(?:-[A-Za-z0-9.]+)?", value["version"]):
                raise ValueError(f"An exact {key} version is required")
            if not isinstance(value["commit"], str) or not re.fullmatch(r"[0-9a-f]{40}", value["commit"]):
                raise ValueError(f"An exact {key} commit is required")
        if not isinstance(target["lwjgl"]["version"], str) or not re.fullmatch(r"3\.\d+\.\d+", target["lwjgl"]["version"]):
            raise ValueError("An exact loader-supplied LWJGL 3 version is required")
    except (KeyError, TypeError) as error:
        raise ValueError("Incomplete or malformed platform target") from error
    return target


def target_identity(root: Path, target: dict) -> dict:
    data = (root / "verification/platform.json").read_bytes()
    return {"id": target["id"], "sha256": hashlib.sha256(data).hexdigest()}


def validate_runtime_properties(properties: dict, target: dict) -> None:
    expected = target["java"]
    if properties.get("java.runtime.version") != expected["runtimeVersion"]:
        raise ValueError("Java runtime build differs from the exact platform target")
    if properties.get("java.vendor") != expected["vendor"]:
        raise ValueError("Java vendor differs from the exact platform target")
    if properties.get("java.version") != expected["runtimeVersion"].split("+", 1)[0]:
        raise ValueError("Java version differs from the exact platform target")


def verify_jdk(home: Path, target: dict) -> dict:
    home = home.resolve(strict=True)
    suffix = ".exe" if os.name == "nt" else ""
    java = home / "bin" / ("java" + suffix)
    javac = home / "bin" / ("javac" + suffix)
    if not java.is_file() or not javac.is_file():
        raise ValueError(f"Incomplete JDK installation: {home}")
    version = subprocess.run([str(java), "-XshowSettings:properties", "-version"],
                             capture_output=True, text=True, check=True, timeout=30)
    output = version.stdout + version.stderr
    properties = {}
    for line in output.splitlines():
        match = re.fullmatch(r"\s*(java\.(?:version|runtime\.version|vendor))\s*=\s*(.*?)\s*", line)
        if match:
            properties[match[1]] = match[2]
    validate_runtime_properties(properties, target)
    compiler = subprocess.run([str(javac), "-version"], capture_output=True, text=True, check=True, timeout=30)
    compiler_text = (compiler.stdout + compiler.stderr).strip()
    if compiler_text != "javac " + properties["java.version"]:
        raise ValueError("Compiler and runtime versions do not match the selected JDK")
    return {"home": str(home), "properties": properties, "compiler": compiler_text,
            "javaExecutableSha256": hashlib.sha256(java.read_bytes()).hexdigest(),
            "javacExecutableSha256": hashlib.sha256(javac.read_bytes()).hexdigest()}



def java_home(target: dict, explicit: Path | None = None) -> dict:
    """The exact platform JDK, verified: --java-home, else $ORTHLIB_JAVA_HOME, else $JAVA_HOME.

    The first one named is used and must be the target's exact build. The target's defaultHome is the last
    resort while the lock still carries one."""
    for value in (explicit, os.environ.get("ORTHLIB_JAVA_HOME"), os.environ.get("JAVA_HOME"),
                  target["java"].get("defaultHome")):
        if value:
            return verify_jdk(Path(value), target)
    raise ValueError(f"No JDK named: pass --java-home or set ORTHLIB_JAVA_HOME to {target['java']['vendor']} "
                     f"{target['java']['runtimeVersion']}")

def validate_classfile(code: bytes, target: dict) -> tuple[int, int]:
    if len(code) < 10 or code[:4] != b"\xca\xfe\xba\xbe":
        raise ValueError("Invalid or truncated Java classfile")
    minor = int.from_bytes(code[4:6], "big")
    major = int.from_bytes(code[6:8], "big")
    expected = target["java"]
    if (major, minor) != (expected["classfileMajor"], expected["classfileMinor"]):
        raise ValueError(f"Unexpected Java classfile version {major}.{minor}")
    return major, minor


def validate_receipt_platform(receipt: dict, target: dict) -> None:
    validate_runtime_properties({"java.version": receipt.get("java"),
                                 "java.runtime.version": receipt.get("javaRuntimeVersion"),
                                 "java.vendor": receipt.get("javaVendor")}, target)
    if receipt.get("cleanroom") != target["cleanroom"]["version"]:
        raise ValueError("Native Cleanroom version differs from the exact platform target")


def validate_client_graphics(receipt: dict, target: dict) -> None:
    """Require the client's actual LWJGL string, including its implementation build."""
    observed = receipt.get("observed")
    runtime = observed.get("lwjglRuntimeVersion") if isinstance(observed, dict) else None
    match = re.fullmatch(r"(3\.\d+\.\d+)(?:\+[0-9]+|-snapshot)", runtime) if isinstance(runtime, str) else None
    if match is None:
        raise ValueError("Native client is missing a valid actual LWJGL runtime version")
    # LWJGL's VersionImpl falls back to -snapshot when loader metadata is unavailable.
    normalized = match[1]
    if receipt.get("lwjgl") != normalized or normalized != target["lwjgl"]["version"]:
        raise ValueError("Native LWJGL version differs from the actual runtime or exact platform target")
