"""Prepare and independently collect bounded installed R3 coverage groups."""
from __future__ import annotations

import argparse
import contextlib
import hashlib
import importlib.util
import io
import json
import math
import os
from pathlib import Path
import re
import subprocess
import sys
import zipfile

_EXE = '.exe' if os.name == 'nt' else ''  # the JDK's launchers carry .exe only on Windows

ROOT = Path(__file__).resolve().parents[2]
HERE = Path(__file__).resolve().parent
GROUPS = ('geometry', 'items', 'surfaces', 'support', 'lifetime', 'composition', 'nested_items', 'render_edges', 'item_transparency', 'effect_failures', 'world_lighting', 'tile_failures', 'surface_lifecycle')
COMMON_CHECKS = ('coverage_root_loaded', 'coverage_exact_java', 'coverage_exact_cleanroom',
                 'coverage_mapping_srg', 'coverage_optional_absent', 'coverage_context', 'coverage_lwjgl',
                 'coverage_integrated_world', 'coverage_real_client_world', 'coverage_scene_completed',
                 'coverage_world_retired', 'coverage_main_menu_return', 'coverage_native_capture', 'coverage_no_gl_error')
NATIVE_REQUIRED_CLASSES = frozenset((
    'dev.orthlib.client.mesh.MeshPlan', 'dev.orthlib.client.mesh.MeshCapture',
    'net.minecraft.client.renderer.BlockModelRenderer', 'net.minecraft.client.renderer.chunk.RenderChunk',
    'net.minecraft.client.renderer.chunk.ChunkRenderWorker', 'net.minecraft.client.renderer.VboRenderList',
    'net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher',
    'net.minecraftforge.client.model.animation.FastTESR',
    'net.minecraft.client.renderer.RenderItem', 'net.minecraft.client.renderer.ItemRenderer',
    'net.minecraft.client.renderer.entity.layers.LayerHeldItem', 'net.minecraft.client.renderer.entity.RenderEntityItem'))


def module(name: str, path: Path):
    specification = importlib.util.spec_from_file_location(name, path)
    if specification is None or specification.loader is None:
        raise ValueError('Coverage module is unavailable: ' + str(path))
    value = importlib.util.module_from_spec(specification)
    sys.modules[name] = value
    specification.loader.exec_module(value)
    return value


base = module('orthlib_coverage_installed_runtime', ROOT / 'verification/installed/runtime.py')
png = module('orthlib_coverage_png', HERE / 'png.py')
base.RUNS = ROOT / 'run/coverage-native'
_installed_inspect_candidate = base.inspect_candidate
_installed_verify_plan = base.verify_plan


def object_value(value, label: str) -> dict:
    if not isinstance(value, dict):
        raise ValueError(label + ' must be an object')
    return value


def integer(value, label: str, minimum: int = 0, maximum: int = 2**63 - 1) -> int:
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError(label + ' is outside its integer bound')
    return value


def unique_strings(value, label: str, expression: str, minimum: int, maximum: int) -> list[str]:
    if (not isinstance(value, list) or not minimum <= len(value) <= maximum
            or any(not isinstance(item, str) or not re.fullmatch(expression, item) for item in value)
            or len(set(value)) != len(value)):
        raise ValueError(label + ' has an invalid or duplicate inventory')
    return value


def read_json(path: Path, maximum: int = 4 * 1024 * 1024):
    with path.open('rb') as stream:
        encoded = stream.read(maximum + 1)
    if not 1 <= len(encoded) <= maximum:
        raise ValueError('Coverage JSON file is outside its byte bound: ' + str(path))
    def pairs(entries):
        value = {}
        for key, item in entries:
            if key in value:
                raise ValueError('Duplicate coverage JSON key: ' + key)
            value[key] = item
        return value
    def constant(value):
        raise ValueError('Nonfinite coverage JSON number: ' + value)
    def floating(value):
        number = float(value)
        if not math.isfinite(number):
            raise ValueError('Nonfinite coverage JSON number: ' + value)
        return number
    try:
        return json.loads(encoded.decode('utf-8'), object_pairs_hook=pairs,
                          parse_constant=constant, parse_float=floating)
    except RecursionError as error:
        raise ValueError('Coverage JSON nesting is excessive') from error


def validate_profile(value: dict, group: str) -> dict:
    object_value(value, 'Coverage profile')
    fields = {'schema', 'name', 'group', 'enabled', 'artifactClassifier', 'extensions', 'activeProcessorCount',
              'checks', 'cases', 'screenshots', 'captureShapes', 'artifacts', 'requiredClasses', 'matrixGroups', 'scope'}
    if (set(value) != fields or group not in GROUPS or type(value['schema']) is not int or value['schema'] != 1
            or value['name'] != 'coverage-' + group or value['group'] != group or value['enabled'] is not True
            or value['artifactClassifier'] != 'coverage-probe' or value['extensions'] != []
            or value['activeProcessorCount'] != 2):
        raise ValueError('Coverage profile is unavailable, incomplete or changed')
    checks = unique_strings(value['checks'], 'Checks', r'coverage_[A-Za-z0-9_]{1,130}', 15, 256)
    if tuple(checks[:len(COMMON_CHECKS)]) != COMMON_CHECKS or any(
            not check.startswith('coverage_' + group + '_') for check in checks[len(COMMON_CHECKS):]):
        raise ValueError('Coverage common/group check inventory differs')
    unique_strings(value['cases'], 'Native cases', r'[A-Za-z0-9_.:/-]{1,160}', 1, 16384)
    screenshots = unique_strings(value['screenshots'], 'Screenshots', r'screenshots/[A-Za-z0-9_-]+\.png', 2, 256)
    if screenshots[-1] != 'screenshots/main-menu.png' or any(
            not name.startswith('screenshots/' + group + '-') for name in screenshots[:-1]):
        raise ValueError('Coverage screenshot scope differs')
    shapes = object_value(value['captureShapes'], 'Capture shapes')
    if set(shapes) != set(screenshots):
        raise ValueError('Every exact screenshot must have one registered shape')
    for shape in shapes.values():
        if not isinstance(shape, list) or len(shape) != 2:
            raise ValueError('Capture shape must contain width and height')
        integer(shape[0], 'Capture width', 1, 4096)
        integer(shape[1], 'Capture height', 1, 4096)
    if sum(width * height for width, height in shapes.values()) > 64 * 1024 * 1024:
        raise ValueError('Coverage capture inventory exceeds its total decoded pixel budget')
    if shapes['screenshots/main-menu.png'] != [960, 540]:
        raise ValueError('Main menu capture must retain its installed display dimensions')
    artifacts = unique_strings(value['artifacts'], 'Data artifacts', r'data/[A-Za-z0-9_-]+\.json', 1, 64)
    if any(not name.startswith('data/' + group + '-') for name in artifacts):
        raise ValueError('Coverage data artifacts belong to a different group')
    required = unique_strings(value['requiredClasses'], 'Required loaded classes', r'[A-Za-z0-9_.$]+', 1, 128)
    if any(not re.fullmatch(r'dev\.orthlib\.verification\.(coverage|r3)\.[A-Za-z0-9_.$]+', name)
           and name not in NATIVE_REQUIRED_CLASSES for name in required):
        raise ValueError('Coverage required classes escaped the fixture and registered native route inventory')
    unique_strings(value['matrixGroups'], 'Exercised R3 matrix groups', r'R3-(0[1-9]|1[0-6])', 1, 16)
    if not isinstance(value['scope'], str) or not 20 <= len(value['scope']) <= 1000:
        raise ValueError('Coverage profile must describe its bounded claim')
    return value


def profile(name: str) -> dict:
    group = name.removeprefix('coverage-')
    if name != 'coverage-' + group or group not in GROUPS:
        raise ValueError('Unknown native coverage group')
    path = HERE / 'profiles' / (group + '.json')
    if not path.is_file() or not (HERE / (group + '.py')).is_file():
        raise ValueError('Native coverage group has no frozen profile and semantic collector: ' + group)
    return validate_profile(read_json(path), group)


def inspect_probe(path: Path) -> None:
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        classes = [name for name in names if name.endswith('.class')]
        if (len(names) != len(set(names)) or 'dev/orthlib/verification/coverage/CoverageProbeMod.class' not in classes
                or any(not name.startswith(('dev/orthlib/verification/coverage/', 'dev/orthlib/verification/r3/'))
                       for name in classes)):
            raise ValueError('Coverage probe archive does not contain only its registered fixture namespaces')
        metadata = json.loads(archive.read('mcmod.info'))
        if (not isinstance(metadata, list) or len(metadata) != 1 or not isinstance(metadata[0], dict)
                or metadata[0].get('modid') != 'orthlib_coverage_probe'):
            raise ValueError('Coverage probe mod metadata differs')


def inspect_candidate(path: Path, role: str, target: dict) -> dict:
    result = _installed_inspect_candidate(path, role, target)
    if role == 'probe':
        inspect_probe(path)
    return result


base.inspect_candidate = inspect_candidate
base.capability_profile = profile


def validate_build(receipt: dict, target: dict, jdk: dict, sources: dict, candidates: list[dict]) -> None:
    object_value(receipt, 'Coverage build receipt')
    source = object_value(receipt.get('source'), 'Build source')
    artifacts = object_value(receipt.get('artifacts'), 'Build artifacts')
    if (type(receipt.get('schema')) is not int or receipt.get('schema') != 1
            or receipt.get('kind') != 'orthlib-build' or receipt.get('profile') != 'coverage'
            or receipt.get('status') != 'passed' or receipt.get('buildExitCode') != 0
            or receipt.get('sourceUnchanged') is not True or receipt.get('testsBoundToBuild') is not True
            or receipt.get('sourceAfter') != source or receipt.get('platform') != target or receipt.get('jdk') != jdk
            or source.get('files') != sources or source.get('digest') != base.source_digest(sources)):
        raise ValueError('Coverage build does not bind this exact source/platform/JDK generation')
    by_role = {item['role']: item for item in candidates}
    if set(by_role) != {'orthlib', 'probe'} or len(candidates) != 2:
        raise ValueError('Coverage candidates must be exactly root and probe')
    for role, key in (('orthlib', 'runtime'), ('probe', 'coverage_probe')):
        artifact = object_value(artifacts.get(key), 'Build artifact ' + key)
        if (artifact.get('fresh') is not True or artifact.get('executed') is not True
                or artifact.get('sha256') != by_role[role]['sha256'] or artifact.get('bytes') != by_role[role]['bytes']):
            raise ValueError('Coverage candidate differs from its successful build: ' + role)


def prepare(args: argparse.Namespace) -> None:
    args.scenario, args.profile, args.eula_authorization = 'client', 'coverage-' + args.group, None
    acceptance = profile(args.profile)
    receipt_path = args.build_receipt.resolve(strict=True)
    receipt = read_json(receipt_path, 32 * 1024 * 1024)
    target = base.load_target(ROOT)
    jdk = base.resolve_jdk(target, args.java_home)
    candidates = [inspect_candidate(args.candidate.resolve(), 'orthlib', target),
                  inspect_candidate(args.probe.resolve(), 'probe', target)]
    validate_build(receipt, base.target_identity(ROOT, target), jdk, base.source_inputs(ROOT), candidates)
    build_record = base.describe(receipt_path)
    with contextlib.redirect_stdout(io.StringIO()):
        base.prepare(args)
    run = base.run_path(args.run_id)
    plan = base.read(run / 'launch.json')
    validate_build(receipt, plan['target'], plan['java'], plan['sourceInputs'], plan['candidateArtifacts'])
    arguments = Path(plan['argumentFile']['path'])
    original = arguments.read_text(encoding='utf-8')
    if 'ActiveProcessorCount' in original or 'orthlib.coverage.group' in original:
        raise ValueError('Coverage control arguments already exist')
    prefix = [base.quote_argument('-XX:ActiveProcessorCount=2'),
              base.quote_argument('-Dorthlib.coverage.group=' + acceptance['group'])]
    arguments.write_text('\n'.join(prefix) + '\n' + original, encoding='utf-8')
    world = Path(plan['gameDirectory']) / 'saves' / ('orthlib-coverage-' + args.run_id)
    if world.exists():
        raise ValueError('Coverage fixture requires a fresh owned world')
    snapshot = run / 'evidence/build-receipt.json'
    base.copy_verified(receipt_path, snapshot, build_record['sha256'], build_record['bytes'])
    plan.update(argumentFile=base.describe(arguments), expectedWorldDirectory=str(world),
                fixture='orthlib-r3-native-coverage', group=args.group, activeProcessorCount=2,
                buildReceipt=build_record, buildReceiptSnapshot=base.describe(snapshot),
                qualificationScope=acceptance['scope'], ownerMigrationQualified=False,
                completeR3MatrixQualified=False, cclRemovalQualified=False)
    base.write(run / 'launch.json', plan)
    print(json.dumps({'state': 'prepared', 'group': args.group, 'run': str(run), 'world': str(world)}))


def expected_arguments(run: Path, plan: dict, runtime: dict, target: dict) -> str:
    """Reconstruct the pinned installed bootstrap so checked arguments are actual launch arguments."""
    game, evidence = run / 'client', run / 'evidence'
    props = {'enabled': 'true', 'runId': run.name, 'scenario': 'client', 'targetId': target['id'],
             'targetSha256': plan['target']['sha256'], 'output': str(evidence), 'runRoot': str(run),
             'inputFingerprint': plan['inputFingerprint'], 'mapping': 'SRG', 'bootstrap': plan['bootstrap'],
             'expectedJavaMajor': '26', 'expectedJavaRuntime': target['java']['runtimeVersion'],
             'expectedJavaVendor': target['java']['vendor'], 'expectedCleanroom': target['cleanroom']['version'],
             'expectedLwjgl': target['lwjgl']['version'], 'exit': 'true', 'extensions': ''}
    values = ['-XX:ActiveProcessorCount=2', '-Dorthlib.coverage.group=' + plan['group'],
              '-Xms256M', '-Xmx2G', '-Dfile.encoding=UTF-8', '-Duser.language=en', '-Duser.country=US',
              '--enable-native-access=ALL-UNNAMED', '--add-opens=java.base/java.lang=ALL-UNNAMED',
              '--add-opens=java.base/java.lang.reflect=ALL-UNNAMED', '--add-opens=java.base/jdk.internal.loader=ALL-UNNAMED',
              '--add-opens=java.base/jdk.internal.reflect=ALL-UNNAMED', '-Djava.library.path=' + runtime['nativeDirectory'],
              '-Djava.io.tmpdir=' + str(run / 'tmp'), '-Duser.home=' + str(run / 'home'),
              '-Xlog:class+load=info:file=class-load.log:time,level,tags:filecount=0',
              '-Xlog:library=debug:file=native-libraries.log:time,level,tags:filecount=0',
              '--illegal-final-field-mutation=debug']
    values += ['-Dorthlib.platform.' + key + '=' + value for key, value in props.items()]
    values += ['-cp', os.pathsep.join(row['path'] for row in runtime['libraries']), base.MAIN_CLASS,
               '--gameDir', str(game), '--version', 'OrthLib-P0-' + target['cleanroom']['version'],
               '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker', '--username', 'OrthLibProbe',
               '--uuid', '00000000000040008000000000000026', '--accessToken', '0', '--userType', 'legacy',
               '--assetsDir', runtime['assetsDirectory'], '--assetIndex', runtime['assetIndex'], '--width', '960',
               '--height', '540', '--versionType', 'Cleanroom']
    return '\n'.join(base.quote_argument(value) for value in values) + '\n'


def validate_launch_binding(run: Path, plan: dict, acceptance: dict, runtime: dict, target: dict) -> None:
    if (plan.get('capabilityProfile') != acceptance or plan.get('qualificationScope') != acceptance['scope']
            or plan.get('bootstrap') != 'official-cleanroom-foundation-client'
            or runtime.get('schema') != 1 or runtime.get('target') != plan['target']
            or runtime.get('userdev') is not False or runtime.get('mainClass') != base.MAIN_CLASS):
        raise ValueError('Coverage profile or installed runtime binding differs')
    integer(plan.get('timeoutSeconds'), 'Coverage process timeout', 60, 900)
    argument_path = run / 'evidence/java.args'
    if (plan['argumentFile']['path'] != str(argument_path)
            or plan.get('argv') != [str(Path(plan['java']['home']) / f'bin/java{_EXE}'), '@' + str(argument_path)]):
        raise ValueError('Actual coverage launch does not use the checked pinned JDK/argument file')
    candidates = plan['candidateArtifacts']
    installed = plan['installedArtifacts']
    if (not isinstance(installed, list) or len(installed) != 2
            or {item.get('role') for item in installed} != {'orthlib', 'probe'}):
        raise ValueError('Coverage installed artifact roles differ')
    expected_candidates = {item['role']: item for item in candidates}
    for item in installed:
        source = expected_candidates[item['role']]
        expected_path = run / 'client/mods' / Path(source['path']).name
        if (item['path'] != str(expected_path) or item['sha256'] != source['sha256'] or item['bytes'] != source['bytes']):
            raise ValueError('Installed coverage bytes do not match the build-qualified candidate: ' + item['role'])
    library_records = [{key: row[key] for key in ('path', 'bytes', 'sha256')} for row in runtime['libraries']]
    if plan['classpath'] != library_records or plan['runtimeInputs'] != base.immutable_runtime_inputs(runtime, 'client'):
        raise ValueError('Coverage runtime/classpath inventory differs from the pinned installed cache')
    configuration_paths = [row.get('path') for row in plan['configuration']]
    if configuration_paths != [str(run / 'client/config/forge_early.cfg'), str(run / 'client/options.txt')]:
        raise ValueError('Coverage original configuration inventory differs from its isolated client')
    fingerprint = base.source_digest({'source': plan['sourceInputs'], 'target': plan['target'],
        'installed': installed, 'runtime': plan['runtimeManifest'], 'configuration': plan['configuration'], 'profile': acceptance})
    if plan['inputFingerprint'] != fingerprint:
        raise ValueError('Coverage prepared input fingerprint does not reconcile')
    if argument_path.read_text(encoding='utf-8') != expected_arguments(run, plan, runtime, target):
        raise ValueError('Coverage argument contents differ from the selected installed bootstrap')


def verify_plan(run: Path, plan: dict, *, before_launch: bool) -> None:
    _installed_verify_plan(run, plan, before_launch=before_launch)
    group = plan.get('group')
    expected_world = (run / 'client/saves' / ('orthlib-coverage-' + run.name)).resolve()
    if (group not in GROUPS or plan.get('scenario') != 'client' or plan.get('profile') != 'coverage-' + group
            or plan.get('fixture') != 'orthlib-r3-native-coverage' or plan.get('activeProcessorCount') != 2
            or base.source_path(plan.get('expectedWorldDirectory')) != expected_world
            or not expected_world.is_relative_to(run / 'client/saves')
            or any(plan.get(key) is not False for key in ('ownerMigrationQualified', 'completeR3MatrixQualified', 'cclRemovalQualified'))):
        raise ValueError('Coverage plan ownership/profile/scope differs from its preparation')
    acceptance = profile(plan['profile'])
    runtime = read_json(Path(plan['runtimeManifest']['path']), 32 * 1024 * 1024)
    validate_launch_binding(run, plan, acceptance, runtime, base.load_target(ROOT))
    prefix = '\n'.join((base.quote_argument('-XX:ActiveProcessorCount=2'),
                        base.quote_argument('-Dorthlib.coverage.group=' + group))) + '\n'
    arguments = Path(plan['argumentFile']['path']).read_text(encoding='utf-8')
    if (not arguments.startswith(prefix) or arguments.count('ActiveProcessorCount') != 1
            or arguments.count('orthlib.coverage.group') != 1):
        raise ValueError('Coverage processor/group controls changed')
    for key in ('buildReceipt', 'buildReceiptSnapshot'):
        path = base.verify_record(plan[key])
        validate_build(read_json(path, 32 * 1024 * 1024), plan['target'], plan['java'],
                       plan['sourceInputs'], plan['candidateArtifacts'])
    if before_launch and expected_world.exists():
        raise ValueError('Coverage world already exists; choose a fresh run')
    inspect_probe(Path(next(item['path'] for item in plan['installedArtifacts'] if item['role'] == 'probe')))


base.verify_plan = verify_plan


def validate_receipt(plan: dict, receipt: dict, target: dict, acceptance: dict) -> dict:
    object_value(receipt, 'Native coverage receipt')
    if any(receipt.get(field) != plan[field] for field in ('runId', 'scenario', 'inputFingerprint')):
        raise ValueError('Coverage receipt run/scenario/source fingerprint differs')
    if (type(receipt.get('schema')) is not int or receipt.get('schema') != 1
            or receipt.get('targetId') != target['id'] or receipt.get('platform') != plan['target']
            or receipt.get('status') != 'passed' or receipt.get('errors') != []):
        raise ValueError('Coverage receipt platform/schema/status differs')
    base.validate_receipt_platform(receipt, target)
    base.validate_client_graphics(receipt, target)
    declarations = object_value(receipt.get('declarations'), 'Coverage declarations')
    if declarations.get('mapping') != 'SRG' or declarations.get('bootstrap') != plan['bootstrap']:
        raise ValueError('Coverage receipt does not identify the installed SRG bootstrap')
    observed = object_value(receipt.get('observed'), 'Coverage observations')
    if (observed.get('pid') != plan['launcherPid'] or observed.get('deobfuscatedEnvironment') is not False
            or observed.get('group') != plan['group']
            or observed.get('lastPhase') != 'RETURNED'
            or base.source_path(observed.get('workingDirectory')) != Path(plan['gameDirectory']).resolve()
            or base.source_path(observed.get('worldDirectory')) != Path(plan['expectedWorldDirectory']).resolve()
            or any(observed.get(field) is not True for field in ('worldLoaded', 'worldRetired', 'returnedToMainMenu'))):
        raise ValueError('Coverage native process/world/group identity differs')
    integer(observed.get('clientThreadId'), 'Client owner thread', 1)
    integer(observed.get('renderedFrames'), 'Rendered frames', 1, 100000)
    integer(observed.get('clientTicks'), 'Client ticks', 1, 100000)
    shutdown = object_value(observed.get('shutdown'), 'Native world shutdown')
    if (set(shutdown) != {'serverThreadId', 'serverStoppedBeforeWorldRelease', 'clientDrainThreadId', 'channelOpenAfterDrain', 'channelClosedAtFrame', 'worldReleasedAtFrame'}
            or shutdown.get('serverStoppedBeforeWorldRelease') is not True or shutdown.get('channelOpenAfterDrain') is not False):
        raise ValueError('Native server shutdown did not precede world release')
    server_thread = integer(shutdown.get('serverThreadId'), 'Shutdown server owner', 1)
    drain_thread = integer(shutdown.get('clientDrainThreadId'), 'Shutdown client drain owner', 1)
    channel_frame = integer(shutdown.get('channelClosedAtFrame'), 'Closed channel frame', 1, 100000)
    release_frame = integer(shutdown.get('worldReleasedAtFrame'), 'Released world frame', 1, 100000)
    if (server_thread == observed['clientThreadId'] or drain_thread != observed['clientThreadId']
            or not channel_frame < release_frame < observed['renderedFrames']):
        raise ValueError('Native world shutdown did not retain the owner and client drain boundary')
    if observed.get('framebuffer') != {'width': 960, 'height': 540}:
        raise ValueError('Coverage native framebuffer dimensions differ from the installed display')
    for field in ('codeSources', 'modSources'):
        sources = object_value(observed.get(field), 'Coverage ' + field)
        for artifact in plan['installedArtifacts']:
            if base.source_path(sources.get(artifact['role'])) != Path(artifact['path']).resolve():
                raise ValueError('Coverage ' + field + ' differs from installed ' + artifact['role'])
    checks = object_value(receipt.get('checks'), 'Coverage checks')
    if (set(checks) != set(acceptance['checks'])
            or any(not isinstance(value, dict) or value.get('passed') is not True for value in checks.values())):
        raise ValueError('Coverage check inventory is incomplete, extra or failed')
    if receipt.get('screenshots') != acceptance['screenshots'] or receipt.get('artifacts') != acceptance['artifacts']:
        raise ValueError('Coverage capture/data inventory differs from its frozen profile')
    for field in ('fullPackQualified', 'humanVisualAcceptance', 'physicalInput'):
        if receipt.get(field) is not False:
            raise ValueError('Native coverage receipt overstates qualification: ' + field)
    for field in ('completeR3MatrixQualified', 'ownerMigrationQualified', 'cclRemovalQualified'):
        if receipt.get(field, False) is not False:
            raise ValueError('Native scene receipt cannot claim broader closure: ' + field)
    return object_value(observed.get('scenario'), 'Coverage scenario observations')


def evidence_file(run: Path, relative: str) -> Path:
    evidence = (run / 'evidence').resolve()
    path = (evidence / base.safe_relative(relative)).resolve(strict=True)
    if not path.is_relative_to(evidence) or not path.is_file():
        raise ValueError('Coverage artifact escaped its evidence root')
    return path


class CapturedText:
    """Bounded immutable text passed to the existing log inspectors' read_text/resolve interface."""
    def __init__(self, path: Path, maximum: int):
        self.path = path.resolve(strict=True)
        with self.path.open('rb') as stream:
            data = stream.read(maximum + 1)
        if not data or len(data) > maximum:
            raise ValueError('Coverage log is empty or exceeds its byte bound: ' + str(path))
        self.text = data.decode('utf-8', errors='replace')
        self.record = {'path': str(self.path), 'bytes': len(data), 'sha256': hashlib.sha256(data).hexdigest()}
        base.verify_record(self.record)

    def read_text(self, **ignored) -> str:
        return self.text

    def resolve(self, *, strict: bool = False) -> Path:
        return self.path.resolve(strict=strict)


def inspect_outputs(run: Path, acceptance: dict) -> tuple[dict, dict, list[dict], list[dict]]:
    evidence = run / 'evidence'
    expected = set(acceptance['screenshots'] + acceptance['artifacts'])
    actual = set()
    for folder in ('screenshots', 'data'):
        directory = evidence / folder
        if directory.resolve() != directory or not directory.is_dir():
            raise ValueError('Coverage evidence directory is missing or redirected')
        for path in directory.iterdir():
            if not path.is_file() or len(actual) >= len(expected):
                raise ValueError('Coverage evidence has nested or excessive entries')
            actual.add(path.relative_to(evidence).as_posix())
    if actual != expected:
        raise ValueError('On-disk coverage capture/data inventory differs from its profile')
    images, artifacts, image_records, artifact_records = {}, {}, [], []
    for relative in acceptance['screenshots']:
        path = evidence_file(run, relative)
        record = base.describe(path)
        image = png.read_png(path)
        base.verify_record(record)
        if [image.width, image.height] != acceptance['captureShapes'][relative]:
            raise ValueError('Coverage screenshot shape differs: ' + relative)
        images[relative] = image
        image_records.append({**record, 'relative': relative, 'width': image.width, 'height': image.height})
    for relative in acceptance['artifacts']:
        path = evidence_file(run, relative)
        record = base.describe(path)
        artifacts[relative] = object_value(read_json(path), 'Coverage data ' + relative)
        base.verify_record(record)
        artifact_records.append({**record, 'relative': relative})
    return artifacts, images, artifact_records, image_records


def inspect_class_loads(path: Path, acceptance: dict) -> dict:
    loaded = set(re.findall(r'\[class,load\]\s+(\S+)\s+source:', path.read_text(encoding='utf-8', errors='replace')))
    required = {'dev.orthlib.OrthLib', 'dev.orthlib.verification.coverage.CoverageProbeMod',
                'dev.orthlib.verification.coverage.CoverageContext', *acceptance['requiredClasses']}
    if not required <= loaded:
        raise ValueError('Coverage class-load log is missing its required exported/native fixture classes')
    forbidden = ('com.cleanroommc.modularui.', 'dev.orthlib.integration.mui.', 'io.github.opencubicchunks.',
                 'dev.orthlib.integration.cubature.', 'gregtech.', 'codechicken.')
    if any(value.startswith(forbidden) for value in loaded):
        raise ValueError('Optional owner/integration classes entered the isolated coverage fixture')
    return {**base.describe(path), 'loadedClassCount': len(loaded), 'requiredClasses': sorted(required),
            'optionalOwnerIntegrationsAbsent': True}


def collect(args: argparse.Namespace) -> None:
    run = base.run_path(args.run_id)
    launch_record = base.describe(run / 'launch.json')
    plan = read_json(run / 'launch.json', 32 * 1024 * 1024)
    if plan.get('state') != 'exited' or plan.get('launcherExitCode') != 0:
        raise ValueError('Coverage JVM did not exit successfully')
    verify_plan(run, plan, before_launch=False)
    acceptance = profile(plan['profile'])
    receipt_path = run / 'evidence/receipt.json'
    receipt_record = base.describe(receipt_path)
    receipt = read_json(receipt_path)
    scenario = validate_receipt(plan, receipt, base.load_target(ROOT), acceptance)
    process_text = CapturedText(run / 'process.log', 64 * 1024 * 1024)
    class_text = CapturedText(Path(plan['gameDirectory']) / 'class-load.log', 128 * 1024 * 1024)
    native_text = CapturedText(Path(plan['gameDirectory']) / 'native-libraries.log', 64 * 1024 * 1024)
    artifacts, images, artifact_records, image_records = inspect_outputs(run, acceptance)
    oracle = module('orthlib_coverage_oracle_' + plan['group'], HERE / (plan['group'] + '.py'))
    semantic = object_value(oracle.validate(acceptance, scenario, artifacts, images), 'Coverage semantic result')
    if semantic.get('cases') != acceptance['cases']:
        raise ValueError('Coverage semantic collector did not reconcile the exact registered native cases')
    if plan['group'] in ('geometry', 'surfaces', 'support', 'lifetime', 'nested_items', 'composition', 'render_edges', 'item_transparency', 'effect_failures', 'world_lighting', 'tile_failures', 'surface_lifecycle') and semantic.get('clientThreadId') != receipt['observed']['clientThreadId']:
        raise ValueError('Coverage semantic worker/side evidence belongs to a different client owner')
    world = Path(plan['expectedWorldDirectory'])
    saved_world = world / 'level.dat'
    if (not world.is_dir() or not saved_world.is_file() or saved_world.resolve().parent != world):
        raise ValueError('Coverage world was not persisted under its owned directory')
    world_record = base.describe(saved_world)
    runtime_sources = base.loaded_runtime_sources(plan, receipt, run)
    process_log = base.inspect_runtime_log(process_text)
    class_loads = inspect_class_loads(class_text, acceptance)
    native_loads = base.inspect_native_loads(native_text, plan)
    process_log.update(process_text.record)
    class_loads.update(class_text.record)
    native_loads['log'] = native_text.record
    result = {'schema': 1, 'runId': run.name, 'profile': plan['profile'], 'group': plan['group'], 'scenario': 'client',
              'status': 'passed', 'collectedAtUtc': base.now(), 'target': plan['target'],
              'inputFingerprint': plan['inputFingerprint'], 'scope': acceptance['scope'],
              'exercisedMatrixGroups': acceptance['matrixGroups'], 'semantic': semantic,
              'launch': launch_record, 'receipt': receipt_record,
              'buildReceipt': plan['buildReceiptSnapshot'], 'log': process_log,
              'sourceArchive': plan['sourceArchive'], 'candidateArtifacts': plan['candidateArtifacts'],
              'installedArtifacts': plan['installedArtifacts'], 'runtimeManifest': plan['runtimeManifest'],
              'runtimeInputCount': len(plan['runtimeInputs']), 'observedRuntimeSources': runtime_sources,
              'classLoads': class_loads, 'nativeLoads': native_loads,
              'assertions': len(receipt['checks']), 'nativeCases': len(acceptance['cases']),
              'screenshots': image_records, 'artifacts': artifact_records, 'savedWorld': world_record,
              'testedArtifactMapping': 'Installed SRG artifacts via official Cleanroom Foundation bootstrap',
              'installableArtifactRuntimeQualified': True, 'completeR3MatrixQualified': False,
              'ownerMigrationQualified': False, 'cclRemovalQualified': False, 'fullPackQualified': False,
              'humanVisualAcceptance': False, 'physicalInput': False}
    if len(json.dumps(result, allow_nan=False).encode('utf-8')) > 8 * 1024 * 1024:
        raise ValueError('Coverage collection result exceeds its JSON byte bound')
    verify_plan(run, plan, before_launch=False)
    for record in [launch_record, receipt_record, process_text.record, class_text.record, native_text.record,
                   world_record, *artifact_records, *image_records, *runtime_sources.values(), *native_loads['loadedLibraries']]:
        base.verify_record(record)
    base.write(run / 'evidence/collection.json', result, exclusive=True)
    print(json.dumps({'status': 'passed', 'group': plan['group'], 'collection': str(run / 'evidence/collection.json')}))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    prep = commands.add_parser('prepare')
    prep.add_argument('run_id')
    prep.add_argument('--group', choices=GROUPS, required=True)
    prep.add_argument('--runtime', type=Path, required=True)
    prep.add_argument('--candidate', type=Path, required=True)
    prep.add_argument('--probe', type=Path, required=True)
    prep.add_argument('--build-receipt', type=Path, required=True)
    prep.add_argument('--java-home', type=Path)
    prep.add_argument('--timeout', type=int, default=600)
    prep.set_defaults(action=prepare)
    for name, action in (('launch', base.launch), ('collect', collect)):
        command = commands.add_parser(name)
        command.add_argument('run_id')
        command.set_defaults(action=action)
    args = parser.parse_args()
    if args.command == 'prepare' and not 60 <= args.timeout <= 900:
        parser.error('Coverage deadline must be between 60 and 900 seconds')
    try:
        args.action(args)
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError, zipfile.BadZipFile) as failure:
        parser.exit(1, 'Coverage qualification rejected: ' + str(failure) + '\n')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
