"""Compile and execute exact-artifact mesh consumers; native mesh workflows compile only."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
from urllib.parse import urlparse
from urllib.request import url2pathname
import zipfile

from evidence_inputs import source_digest, source_inputs
from platform_target import load_target, target_identity, validate_classfile, verify_jdk

ROOT = Path(__file__).resolve().parents[1]
CORE_CHECKS = (
    "java26", "material_channels_policy", "six_face_winding_normals", "nonunit_down_uv_mirror",
    "explicit_cull_policy", "transform_clears_cull", "reflection_winding_uv_attachment",
    "nonuniform_shear_normal", "quad_defensive_copy", "quad_vertices_immutable",
    "definition_order_and_counts", "definition_defensive_copy", "definition_lists_immutable",
    "inclusive_local_numeric_bounds", "signed_zero_uv_preserved", "reject_nonfinite_uv",
    "reject_excess_coordinates_uv", "reject_invalid_material_id", "reject_tint_range",
    "reject_wrong_vertex_count", "reject_negative_material", "reject_missing_material",
    "reject_nonplanar", "reject_duplicate", "reject_collinear", "reject_bowtie", "reject_concave",
    "reject_transform_outside_bound", "double_geometry_native_precision_separate",
    "reject_empty_definition", "maximum_definition_budget", "oversize_quad_list_before_traversal",
    "oversize_material_before_quad_traversal", "reject_missing_iterator_element",
    "reject_extra_iterator_element", "reject_null_elements",
)
ROOT_CHECKS = (
    "java26", "identity_references", "identity_null_rejection", "capture_preserves_identity",
    "capture_callbacks_are_lazy", "capture_null_rejection", "written_counts",
    "written_negative_rejection", "rejected_reason", "invalidated_reason_and_count",
    "invalidated_negative_rejection", "result_null_reason_rejection",
)
NATIVE_SOURCE = r'''import dev.orthlib.api.mesh.MeshDefinition;
import dev.orthlib.client.mesh.MeshCapture;
import dev.orthlib.client.mesh.MeshEmission;
import dev.orthlib.client.mesh.MeshFailure;
import dev.orthlib.client.mesh.MeshPlan;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Its data branch runs without native dependencies; Workflow only compiles. */
public final class MeshNativeConsumerProbe {
    private static final LinkedHashSet<String> CHECKS = new LinkedHashSet<>();
    public static void main(String[] args) {
        check("java26", Runtime.version().feature() == 26);
        Object request = new Object(), world = new Object(), atlas = new Object();
        var identity = new MeshCapture.Identity(request, world, atlas);
        check("identity_references", identity.request() == request && identity.world() == world && identity.atlas() == atlas);
        check("identity_null_rejection", rejects(NullPointerException.class, () -> new MeshCapture.Identity(null, world, atlas))
            && rejects(NullPointerException.class, () -> new MeshCapture.Identity(request, null, atlas))
            && rejects(NullPointerException.class, () -> new MeshCapture.Identity(request, world, null)));
        var callbacks = new AtomicInteger();
        var capture = new MeshCapture(identity, callbacks::incrementAndGet, () -> { callbacks.incrementAndGet(); return identity; });
        check("capture_preserves_identity", capture.captured() == identity);
        check("capture_callbacks_are_lazy", callbacks.get() == 0);
        check("capture_null_rejection", rejects(NullPointerException.class, () -> new MeshCapture(null, () -> {}, () -> identity))
            && rejects(NullPointerException.class, () -> new MeshCapture(identity, null, () -> identity))
            && rejects(NullPointerException.class, () -> new MeshCapture(identity, () -> {}, null)));
        check("written_counts", new MeshEmission.Written(0).vertices() == 0 && new MeshEmission.Written(4).vertices() == 4);
        check("written_negative_rejection", rejects(IllegalArgumentException.class, () -> new MeshEmission.Written(-1)));
        check("rejected_reason", new MeshEmission.Rejected(MeshFailure.PLAN_RETIRED).reason() == MeshFailure.PLAN_RETIRED);
        var invalidated = new MeshEmission.Invalidated(MeshFailure.REQUEST_CHANGED, 4);
        check("invalidated_reason_and_count", invalidated.reason() == MeshFailure.REQUEST_CHANGED && invalidated.vertices() == 4);
        check("invalidated_negative_rejection", rejects(IllegalArgumentException.class,
            () -> new MeshEmission.Invalidated(MeshFailure.WORLD_CHANGED, -1)));
        check("result_null_reason_rejection", rejects(NullPointerException.class, () -> new MeshEmission.Rejected(null))
            && rejects(NullPointerException.class, () -> new MeshEmission.Invalidated(null, 0)));
        System.out.println("{\"checks\":[\"" + String.join("\",\"", CHECKS)
            + "\"],\"javaRuntimeVersion\":\"" + System.getProperty("java.runtime.version")
            + "\",\"artifactCodeSource\":\"" + MeshCapture.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm()
            + "\",\"nativeExecuted\":false}");
    }
    private static boolean rejects(Class<? extends Throwable> expected, Runnable action) {
        try { action.run(); return false; }
        catch (RuntimeException failure) { if (expected.isInstance(failure)) return true; throw failure; }
    }
    private static void check(String name, boolean condition) {
        if (!condition || !CHECKS.add(name)) throw new AssertionError("Exported root mesh check failed: " + name);
    }

    /** Actual native signatures: this class must not load during the data probe. */
    public static final class Workflow {
        public static MeshPlan prepare(MeshDefinition definition, Object atlas,
                Map<String, net.minecraft.client.renderer.texture.TextureAtlasSprite> sprites, Runnable ownerThread) {
            return MeshPlan.bake(definition, atlas, sprites, ownerThread);
        }
        public static net.minecraft.client.renderer.block.model.IBakedModel staticModel(MeshPlan plan, Object atlas) {
            if (!plan.isUsable(atlas)) throw new IllegalStateException("Consumer must prepare the current atlas");
            return plan.borrowModel(atlas);
        }
        public static MeshPlan.Selection select(MeshPlan plan, MeshCapture capture) {
            return plan.select(capture);
        }
        public static MeshEmission emit(MeshPlan plan, MeshCapture capture,
                net.minecraft.client.renderer.BlockModelRenderer renderer, net.minecraft.world.IBlockAccess view,
                net.minecraft.block.state.IBlockState state, net.minecraft.util.math.BlockPos position,
                net.minecraft.client.renderer.BufferBuilder hostBegunBuffer, boolean smooth, boolean checkSides, long seed) {
            MeshPlan.Selection selection = plan.select(capture);
            if (selection instanceof MeshPlan.Selection.Rejected rejected) return new MeshEmission.Rejected(rejected.reason());
            return plan.emit(capture, renderer, view, state, position, hostBegunBuffer, smooth, checkSides, seed);
        }
        public static long retainedVertexPayload(MeshPlan plan) {
            if (plan.quadCount() < 1) throw new IllegalStateException("Empty prepared plan");
            return plan.packedVertexBytes();
        }
        public static void retire(MeshPlan plan) { plan.close(); }
    }
}
'''


def describe(path: Path) -> dict:
    path = path.resolve(strict=True)
    before = path.stat()
    data = path.read_bytes()
    after = path.stat()
    if (before.st_size, before.st_mtime_ns) != (after.st_size, after.st_mtime_ns):
        raise ValueError("Input changed while reading: " + str(path))
    return {"path": str(path), "bytes": len(data), "sha256": hashlib.sha256(data).hexdigest()}


def jar_contents(path: Path) -> tuple[dict[str, bytes], dict[str, str]]:
    if not path.is_file() or path.suffix.lower() != ".jar":
        raise ValueError("Classpath entries must be explicit JAR files: " + str(path))
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        if len(names) != len(set(names)):
            raise ValueError("Duplicate JAR entries: " + str(path))
        attributes = {}
        if "META-INF/MANIFEST.MF" in names:
            unfolded = []
            for line in archive.read("META-INF/MANIFEST.MF").decode("utf-8").splitlines():
                if line.startswith(" "):
                    if not unfolded or not unfolded[-1]:
                        raise ValueError("Invalid manifest continuation: " + str(path))
                    unfolded[-1] += line[1:]
                else:
                    unfolded.append(line)
            main_section = True
            for line in unfolded:
                if not line:
                    main_section = False
                    continue
                if ": " not in line:
                    raise ValueError("Malformed manifest attribute: " + str(path))
                key, value = line.split(": ", 1)
                key = key.lower()
                if key == "class-path" and value.strip():
                    raise ValueError("Unrecorded manifest Class-Path dependencies are not admitted: " + str(path))
                if main_section:
                    if key in attributes:
                        raise ValueError("Duplicate main manifest attribute: " + str(path))
                    attributes[key] = value
        return {name: archive.read(name) for name in names if name.endswith(".class")}, attributes


def inspect_exports(core: Path, artifact: Path, target: dict) -> dict:
    core_classes, _ = jar_contents(core)
    root_classes, attributes = jar_contents(artifact)
    if not artifact.name.endswith("-mcp.jar") or not core.name.startswith("orthlib-core-"):
        raise ValueError("Select exported core and root MCP artifacts")
    if (attributes.get("orthlib-platform") != target["id"]
            or attributes.get("orthlib-java-version") != str(target["java"]["major"])
            or attributes.get("implementation-title") != "OrthLib" or attributes.get("modtype") != "CRL"):
        raise ValueError("Root artifact does not match the selected platform/mod identity")
    required_core = {"dev/orthlib/api/mesh/" + name + ".class" for name in
                     ("MeshDefinition", "MeshQuad", "MeshVertex", "MeshMaterial")}
    required_root = {"dev/orthlib/client/mesh/" + name + ".class" for name in
                     ("MeshPlan", "MeshCapture", "MeshEmission", "MeshFailure")}
    if not required_core <= core_classes.keys() or not required_root <= root_classes.keys():
        raise ValueError("Exported artifact lacks the settled public mesh API")
    for name, code in core_classes.items():
        validate_classfile(code, target)
        if root_classes.get(name) != code:
            raise ValueError("Root artifact embeds different or missing core bytes: " + name)
        if any(token in code for token in (b"net/minecraft/", b"net/minecraftforge/", b"org/lwjgl/", b"com/cleanroommc/")):
            raise ValueError("Core artifact links a native or loader class: " + name)
    for name, code in root_classes.items():
        validate_classfile(code, target)
    return {"embeddedCoreByteParity": True, "coreClassCount": len(core_classes), "rootClassCount": len(root_classes),
            "requiredCoreClasses": sorted(required_core), "requiredRootClasses": sorted(required_root)}


def inspect_native(jars: list[Path], target: dict) -> dict:
    required = {name + ".class" for name in (
        "net/minecraft/client/renderer/BlockModelRenderer", "net/minecraft/client/renderer/BufferBuilder",
        "net/minecraft/world/IBlockAccess", "net/minecraft/block/state/IBlockState", "net/minecraft/util/math/BlockPos",
        "net/minecraft/client/renderer/block/model/IBakedModel", "net/minecraft/client/renderer/texture/TextureAtlasSprite",
        "net/minecraftforge/client/model/pipeline/UnpackedBakedQuad")}
    providers, cleanroom = {}, []
    for path in jars:
        classes, attributes = jar_contents(path)
        if any(name.startswith("dev/orthlib/") or "/dev/orthlib/" in name for name in classes):
            raise ValueError("Native compile JAR shadows OrthLib exports: " + str(path))
        if attributes.get("implementation-title") == "Cleanroom":
            if (attributes.get("implementation-version") != target["cleanroom"]["version"]
                    or attributes.get("implementation-vendor-id") != "com.cleanroommc"):
                raise ValueError("Native compile JAR belongs to a different Cleanroom target: " + str(path))
            cleanroom.append({"artifact": describe(path), "manifest": attributes})
        for name in required & classes.keys():
            if name in providers:
                raise ValueError("Native signature class has multiple providers: " + name)
            providers[name] = str(path)
    if len(cleanroom) != 1 or providers.keys() != required:
        raise ValueError("Native compile dependencies must contain the selected Cleanroom and complete mesh signatures")
    return {"cleanroom": cleanroom[0], "signatureProviders": providers}


def validate_checks(payload: dict, expected: tuple[str, ...], target: dict, artifact: Path) -> None:
    if not isinstance(payload, dict):
        raise ValueError("Consumer payload must be a JSON object")
    if (payload.get("checks") != list(expected)
            or payload.get("javaRuntimeVersion") != target["java"]["runtimeVersion"]
            or payload.get("nativeExecuted") is not False):
        raise ValueError("Consumer reported a changed check inventory/runtime/scope")
    if not isinstance(payload.get("artifactCodeSource"), str):
        raise ValueError("Consumer code source must be a URL string")
    location = urlparse(payload["artifactCodeSource"])
    if location.scheme != "file" or location.netloc or Path(url2pathname(location.path)).resolve() != artifact:
        raise ValueError("Consumer classes did not come from the selected exported artifact")


def run_logged(argv: list[str], cwd: Path, environment: dict, timeout: int, log: Path,
               record: dict, phase: str) -> subprocess.CompletedProcess:
    try:
        completed = subprocess.run(argv, cwd=cwd, env=environment, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired as error:
        def decoded(value):
            return value.decode("utf-8", errors="replace") if isinstance(value, bytes) else value or ""
        log.write_text(decoded(error.stdout) + decoded(error.stderr), encoding="utf-8")
        record[phase + "TimedOut"] = True
        raise
    log.write_text(completed.stdout + completed.stderr, encoding="utf-8")
    record[phase + "ExitCode"] = completed.returncode
    return completed


def stage(name: str, source: Path, main_class: str, compile_jars: list[Path], runtime_jar: Path,
          expected: tuple[str, ...], target: dict, java_home: Path, work: Path, output: Path,
          environment: dict, stages: list) -> None:
    directory = work / name
    classes, empty_sources = directory / "classes", directory / "empty-sourcepath"
    classes.mkdir(parents=True)
    empty_sources.mkdir()
    suffix = ".exe" if os.name == "nt" else ""
    compile_args = [str(java_home / "bin" / ("javac" + suffix)), "--release", "26", "-encoding", "UTF-8",
                    "-proc:none", "-classpath", os.pathsep.join(map(str, compile_jars)), "-sourcepath", str(empty_sources),
                    "-d", str(classes), str(source)]
    class_log = output / (name + "-class-load.log")
    run_args = [str(java_home / "bin" / ("java" + suffix)), "--illegal-final-field-mutation=deny",
                "-Xlog:class+load=info:file=" + class_log.name + ":time,level,tags:filecount=0",
                "-classpath", os.pathsep.join((str(classes), str(runtime_jar))), main_class]
    record = {"name": name, "status": "failed", "source": describe(source), "compileArgv": compile_args,
              "runtimeArgv": run_args, "compileClasspathJars": list(map(str, compile_jars)),
              "runtimeArtifact": str(runtime_jar), "expectedChecks": list(expected)}
    stages.append(record)
    compile_log, run_log = output / (name + "-compile.log"), output / (name + "-execution.log")
    compilation = run_logged(compile_args, directory, environment, 90, compile_log, record, "compile")
    if compilation.returncode:
        raise ValueError(name + ": exported consumer compilation failed")
    compiled = sorted(classes.rglob("*.class"))
    if not compiled:
        raise ValueError(name + ": consumer compilation produced no classes")
    for path in compiled:
        validate_classfile(path.read_bytes(), target)
    record["consumerClasses"] = [describe(path) for path in compiled]
    execution = run_logged(run_args, output, environment, 30, run_log, record, "runtime")
    if execution.returncode:
        raise ValueError(name + ": exported consumer execution failed")
    payload = json.loads(execution.stdout)
    validate_checks(payload, expected, target, runtime_jar)
    record["checks"] = payload
    loaded = set(re.findall(r"\[class,load\]\s+(\S+)\s+source:", class_log.read_text(encoding="utf-8", errors="strict")))
    forbidden = sorted(value for value in loaded if value.startswith(("org.lwjgl.", "net.minecraft.",
        "net.minecraftforge.", "com.cleanroommc.", "MeshNativeConsumerProbe$Workflow", "dev.orthlib.client.mesh.MeshPlan")))
    required = "dev.orthlib.client.mesh.MeshCapture" if name == "root-admission" else "dev.orthlib.api.mesh.MeshDefinition"
    if forbidden or required not in loaded or main_class not in loaded:
        raise ValueError(name + ": class-loading boundary differs from the claimed execution")
    record.update(status="passed", classLoadLog=describe(class_log), nativeOrLoaderClassesLoaded=forbidden)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core-artifact", type=Path, required=True)
    parser.add_argument("--artifact", type=Path, required=True, help="Exact exported root MCP JAR")
    parser.add_argument("--native-compile-jar", type=Path, action="append", required=True,
                        help="Native MCP compile dependency; repeat as needed, never a classes directory")
    parser.add_argument("--build-receipt", type=Path, required=True)
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--java-home", type=Path)
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,100}", args.run_id):
        parser.error("Use a fresh simple run identifier")
    output = ROOT / "evidence/mesh-consumer" / args.run_id
    output.mkdir(parents=True, exist_ok=False)
    work = ROOT / "build/verification/mesh-consumer" / args.run_id
    result = {"schema": 1, "kind": "mesh-exported-consumer", "runId": args.run_id, "status": "failed",
              "capturedAtUtc": datetime.now(timezone.utc).isoformat(), "stages": [],
              "productionSourceOutputDirectoriesOnClasspath": False, "nativeExecuted": False,
              "fullPackQualified": False, "compiledWorkflows": ["Generation-bound native baking and static model borrowing",
                  "Captured request selection, flat/smooth native emission into a caller-begun buffer", "Owner-thread plan retirement"],
              "executionScope": "Pure mesh descriptions and public capture/emission data constructors only"}
    try:
        target = load_target(ROOT)
        identity = target_identity(ROOT, target)
        jdk = verify_jdk(args.java_home or Path(target["java"]["defaultHome"]), target)
        java_home = Path(jdk["home"])
        core, artifact = args.core_artifact.resolve(strict=True), args.artifact.resolve(strict=True)
        native_jars = [path.resolve(strict=True) for path in args.native_compile_jar]
        if len(set([core, artifact, *native_jars])) != len(native_jars) + 2:
            raise ValueError("Compile artifacts and native dependency paths must be distinct")
        result.update(platform=identity, jdk=jdk, exports=inspect_exports(core, artifact, target))
        inputs = {"coreArtifact": describe(core), "rootArtifact": describe(artifact),
                  "consumer": describe(ROOT / "verification/MeshConsumerProbe.java"),
                  "runner": describe(Path(__file__)), "platform": describe(ROOT / "verification/platform.json"),
                  "platformHelper": describe(ROOT / "verification/platform_target.py"),
                  "sourceHelper": describe(ROOT / "verification/evidence_inputs.py"),
                  "profile": describe(ROOT / "docs/acceptance/r2-exported.md"),
                  "buildReceipt": describe(args.build_receipt)}
        for index, path in enumerate(native_jars):
            inputs["nativeCompileJar" + str(index)] = describe(path)
        result["inputs"] = inputs
        result["nativeCompileAdmission"] = inspect_native(native_jars, target)
        receipt = json.loads(args.build_receipt.read_text(encoding="utf-8"))
        if not isinstance(receipt, dict):
            raise ValueError("Build receipt must be a JSON object")
        source = receipt.get("source", {})
        artifacts = receipt.get("artifacts", {})
        if not isinstance(source, dict) or not isinstance(artifacts, dict) or any(
                not isinstance(artifacts.get(name), dict) for name in ("core", "development")):
            raise ValueError("Build receipt has malformed source/artifact records")
        if (receipt.get("schema") != 1 or receipt.get("kind") != "orthlib-build" or receipt.get("status") != "passed"
                or receipt.get("buildExitCode") != 0 or receipt.get("sourceAfter") != source
                or receipt.get("platform") != identity or receipt.get("sourceUnchanged") is not True
                or receipt.get("testsBoundToBuild") is not True or not isinstance(source.get("files"), dict)
                or source_digest(source["files"]) != source.get("digest")
                or receipt.get("jdk") != jdk
                or artifacts["core"].get("sha256") != inputs["coreArtifact"]["sha256"]
                or artifacts["development"].get("sha256") != inputs["rootArtifact"]["sha256"]
                or any(artifacts[name].get(flag) is not True for name in ("core", "development") for flag in ("fresh", "executed"))):
            raise ValueError("Successful source-bound build receipt does not qualify these exact artifacts/platform/JDK")
        current_source = source_inputs(ROOT)
        if current_source != source["files"]:
            raise ValueError("Current checkout sources differ from the artifact's successful build receipt")
        result.update(inputs=inputs, buildSourceDigest=source["digest"], currentSourceDigest=source_digest(current_source))
        work.mkdir(parents=True, exist_ok=False)
        snapshots = output / "input-snapshots"
        snapshots.mkdir()
        result["inputSnapshots"] = {}
        for label in ("consumer", "runner", "platform", "platformHelper", "sourceHelper", "profile", "buildReceipt"):
            original = Path(inputs[label]["path"])
            snapshot = snapshots / (label + original.suffix)
            snapshot.write_bytes(original.read_bytes())
            record = describe(snapshot)
            if record["sha256"] != inputs[label]["sha256"]:
                raise ValueError("Input changed while preserving source snapshot: " + label)
            result["inputSnapshots"][label] = record
        generated = output / "MeshNativeConsumerProbe.java"
        generated.write_text(NATIVE_SOURCE, encoding="utf-8")
        inputs["generatedConsumer"] = describe(generated)
        environment = os.environ.copy()
        for key in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH"):
            environment.pop(key, None)
        consumer = ROOT / "verification/MeshConsumerProbe.java"
        stage("core", consumer, "MeshConsumerProbe", [core], core, CORE_CHECKS, target, java_home,
              work, output, environment, result["stages"])
        stage("embedded-core", consumer, "MeshConsumerProbe", [artifact], artifact, CORE_CHECKS, target, java_home,
              work, output, environment, result["stages"])
        stage("root-admission", generated, "MeshNativeConsumerProbe", [artifact, *native_jars], artifact,
              ROOT_CHECKS, target, java_home, work, output, environment, result["stages"])
        for label, record in inputs.items():
            if describe(Path(record["path"])) != record:
                raise ValueError("Consumer input changed during execution: " + label)
        for label, record in result["inputSnapshots"].items():
            if describe(Path(record["path"])) != record:
                raise ValueError("Consumer source snapshot changed during execution: " + label)
        for record in result["stages"]:
            for compiled in record["consumerClasses"]:
                if describe(Path(compiled["path"])) != compiled:
                    raise ValueError("Consumer class changed during execution: " + compiled["path"])
        if load_target(ROOT) != target or target_identity(ROOT, target) != identity or verify_jdk(java_home, target) != jdk:
            raise ValueError("Selected platform/JDK changed during execution")
        if source_inputs(ROOT) != current_source:
            raise ValueError("Current checkout sources changed during execution")
        result.update(status="passed", coreChecksPerArtifact=len(CORE_CHECKS), rootDataChecks=len(ROOT_CHECKS))
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError, zipfile.BadZipFile) as error:
        result["error"] = type(error).__name__ + ": " + str(error)
    result["logs"] = [describe(path) for path in sorted(output.glob("*.log"))]
    result["finishedAtUtc"] = datetime.now(timezone.utc).isoformat()
    with (output / "receipt.json").open("x", encoding="utf-8") as stream:
        stream.write(json.dumps(result, indent=2) + "\n")
    print(json.dumps({"status": result["status"], "receipt": str(output / "receipt.json"),
                      "coreChecksPerArtifact": result.get("coreChecksPerArtifact"),
                      "rootDataChecks": result.get("rootDataChecks"), "error": result.get("error")}))
    return 0 if result["status"] == "passed" else 1


if __name__ == "__main__":
    raise SystemExit(main())
