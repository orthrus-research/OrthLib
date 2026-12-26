"""Exact platform admission shared by OrthLib build and native evidence tools: the target is the platform of the set
this checkout builds from (Java and its exact JDK build, Cleanroom, CleanroomGradle, LWJGL)."""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
import subprocess


# Who publishes the set's JDK builds, by a path segment every one of their download URLs carries.
VENDORS = {"adoptium": "Eclipse Adoptium"}


def _gradle_property(name: str) -> str | None:
    """A Gradle property as a build started here would see it: GRADLE_OPTS (a maintainers' job passes the Set there),
    ORG_GRADLE_PROJECT_<name>, then gradle.properties in the Gradle home (set.home, for a maintainers' .set file)."""
    for option in os.environ.get("GRADLE_OPTS", "").split():
        for prefix in ("-Dorg.gradle.project." + name + "=", "-P" + name + "="):
            if option.startswith(prefix):
                return option[len(prefix):]
    if os.environ.get("ORG_GRADLE_PROJECT_" + name):
        return os.environ["ORG_GRADLE_PROJECT_" + name]
    home = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")
    try:
        lines = (home / "gradle.properties").read_text(encoding="utf-8").splitlines()
    except OSError:
        return None
    for line in lines:
        key, separator, value = line.partition("=")
        if separator and key.strip() == name:
            return value.strip()
    return None


def set_file(root: Path) -> Path:
    """The set.json of the set this checkout builds from, found as settings.gradle finds it: the set.dir property,
    else the nearest .set file above the checkout, in the exports set.home names."""
    folder = _gradle_property("set.dir")
    if folder is None:
        mark = next((d / ".set" for d in (root.resolve(), *root.resolve().parents) if (d / ".set").is_file()), None)
        home = _gradle_property("set.home")
        pin = root / "set.pin"
        if mark is not None and home is not None:
            folder = home + "/" + json.loads(mark.read_text(encoding="utf-8"))["set"]
        elif pin.is_file():
            # The clone settings.gradle makes of the revision set.pin names, once a build has made it.
            gradle_home = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle")
            folder = str(gradle_home / "caches" / "orthrus-set" / json.loads(pin.read_text(encoding="utf-8"))["set"])
        else:
            raise ValueError("No Set for this checkout: pass -Pset.dir=<clone of the Set> in GRADLE_OPTS, "
                             "or commit a set.pin and build once")
    path = Path(folder) / "set.json"
    if not path.is_file():
        raise ValueError(f"The set has no set.json at {path}")
    return path


def held(root: Path, key: str, artifact: str) -> dict:
    """One artifact of a hold in the set this checkout builds from, as ``{"commit", "sha256", "file"}``: an input
    OrthLib's evidence stays on until it is requalified, such as the Cubature of the adapter's native qualification
    (``cubature:mod@orthlib``)."""
    document = json.loads(set_file(root).read_text(encoding="utf-8"))
    try:
        hold = document["holds"][key]
        entry = hold["artifacts"][artifact]
        return {"commit": str(hold["commit"]), "sha256": str(entry["sha256"]), "file": str(entry["file"])}
    except (KeyError, TypeError):
        raise ValueError(f"The set holds no {artifact} for {key}") from None


def target_of(document: dict) -> dict:
    """The production target the set's platform names: its Java and exact JDK build, Cleanroom, CleanroomGradle and
    the loader-supplied LWJGL. OrthLib ships ordinary bytecode for that Java, never preview."""
    try:
        platform = document["platform"]
        major = platform["java"]
        jdk = platform["jdk"][str(major)]
        urls = [system["url"] for system in jdk.values() if isinstance(system, dict) and "url" in system]
        vendor = next((name for part, name in VENDORS.items() if urls and all(f"/{part}/" in u for u in urls)), None)
        cleanroom = platform["cleanroom"]
        return {"schema": 1, "id": f"orthlib-p0-java{major}-cleanroom-{cleanroom['version']}",
                "java": {"major": major, "classfileMajor": major + 44 if type(major) is int else major,
                         "classfileMinor": 0, "runtimeVersion": jdk["build"], "vendor": vendor},
                "cleanroom": {"version": cleanroom["version"]},
                "cleanroomGradle": {"version": platform["cleanroomgradle"]},
                "lwjgl": {"version": cleanroom["lwjgl"]}, "preview": False}
    except (KeyError, TypeError, AttributeError) as error:
        raise ValueError("Incomplete or malformed platform in the set") from error


def load_target(root: Path) -> dict:
    """The complete production target of the set this checkout builds from; this lane never silently enables
    preview."""
    return check_target(target_of(json.loads(set_file(root).read_text(encoding="utf-8"))))


def check_target(target: dict) -> dict:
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
            raise ValueError("Java vendor is required: the set's JDK builds come from no known publisher")
        for key in ("cleanroom", "cleanroomGradle"):
            value = target[key]
            if not isinstance(value["version"], str) or not re.fullmatch(r"\d+\.\d+\.\d+(?:-[A-Za-z0-9.]+)?", value["version"]):
                raise ValueError(f"An exact {key} version is required")
        if not isinstance(target["lwjgl"]["version"], str) or not re.fullmatch(r"3\.\d+\.\d+", target["lwjgl"]["version"]):
            raise ValueError("An exact loader-supplied LWJGL 3 version is required")
    except (KeyError, TypeError) as error:
        raise ValueError("Incomplete or malformed platform target") from error
    return target


# Platform keys that are build inputs, not the runtime platform; the Set's runtimePlatformDigest leaves them out too.
BUILD_ONLY_PLATFORM_KEYS = ("logic", "plugin_repositories")


def target_identity(root: Path, target: dict) -> dict:
    """The target's id and the SHA-256 of the set's runtime platform (keys sorted, without the build-only keys
    ``logic`` and ``plugin_repositories``): the value the Set calls ``runtimePlatformDigest`` and the JARs carry as
    ``OrthLib-Platform``. It changes when a runtime platform value does, not when the Set moves only its build logic."""
    platform = json.loads(set_file(root).read_text(encoding="utf-8"))["platform"]
    runtime = {key: value for key, value in platform.items() if key not in BUILD_ONLY_PLATFORM_KEYS}
    data = json.dumps(runtime, sort_keys=True, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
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



def resolve_jdk(target: dict, explicit: Path | None = None) -> dict:
    """The exact platform JDK, verified: --java-home, else $ORTHLIB_JAVA_HOME, else $JAVA_HOME.

    The first one named is used and must be the target's exact build; the target names no location."""
    for value in (explicit, os.environ.get("ORTHLIB_JAVA_HOME"), os.environ.get("JAVA_HOME")):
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
