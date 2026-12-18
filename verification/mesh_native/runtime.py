"""Qualify the isolated installed R2 mesh fixture using the verified platform bootstrap."""
from __future__ import annotations

import argparse
import contextlib
import importlib.util
import io
import json
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import zipfile
import zlib

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('orthlib_mesh_installed_runtime', ROOT / 'verification/installed/runtime.py')
base = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(base)
base.RUNS = ROOT / 'run/mesh-native'
_installed_inspect_candidate = base.inspect_candidate
_installed_verify_plan = base.verify_plan
ATTEMPT_CASES = ['baseline', 'superseded', 'replacement', 'reload-stale', 'reload-current',
                 'callback-invalidated', 'world-retired']
cost_spec = importlib.util.spec_from_file_location('orthlib_mesh_native_costs', Path(__file__).with_name('costs.py'))
costs = importlib.util.module_from_spec(cost_spec)
assert cost_spec.loader is not None
cost_spec.loader.exec_module(costs)
COST_REGISTRATION = ROOT / 'docs/acceptance/r2-native-costs.md'


def inspect_probe(path: Path) -> None:
    with zipfile.ZipFile(path) as archive:
        classes = [name for name in archive.namelist() if name.endswith('.class')]
        if ('dev/orthlib/verification/mesh/MeshProbeMod.class' not in classes
                or any(not name.startswith('dev/orthlib/verification/mesh/') for name in classes)):
            raise ValueError('Selected probe does not contain only the exact mesh fixture namespace')
        metadata = json.loads(archive.read('mcmod.info'))
        if (not isinstance(metadata, list) or len(metadata) != 1 or not isinstance(metadata[0], dict)
                or metadata[0].get('modid') != 'orthlib_mesh_probe'):
            raise ValueError('Selected mesh mod metadata differs from the fixture')


def inspect_candidate(path: Path, role: str, target: dict) -> dict:
    record = _installed_inspect_candidate(path, role, target)
    if role == 'probe':
        inspect_probe(path)
    return record


base.inspect_candidate = inspect_candidate


def profile(name: str = 'mesh-native') -> dict:
    if name != 'mesh-native':
        raise ValueError('This harness accepts only the live-world mesh profile')
    value = base.read(Path(__file__).with_name('profile.json'))
    if (value.get('schema') != 1 or value.get('name') != 'mesh-native' or value.get('enabled') is not True
            or value.get('artifactClassifier') != 'mesh-probe' or value.get('extensions') != []
            or value.get('activeProcessorCount') != 2 or value.get('attemptCases') != ATTEMPT_CASES):
        raise ValueError('Mesh acceptance profile is incomplete or changed')
    checks, captures = value.get('checks'), value.get('screenshots')
    if (not isinstance(checks, list) or len(checks) != 47 or len(set(checks)) != len(checks)
            or 'mesh_native_costs' not in checks
            or any(not re.fullmatch(r'mesh_[a-z0-9_]{1,90}', check) for check in checks)
            or captures != ['screenshots/mesh-world.png', 'screenshots/mesh-main-menu.png']):
        raise ValueError('Mesh check/capture inventory is incomplete')
    return value


# These are in-process bindings only. The installed harness file remains unchanged.
base.capability_profile = profile


def prepare(args: argparse.Namespace) -> None:
    registration = base.describe(COST_REGISTRATION)
    args.scenario, args.profile, args.eula_authorization = 'client', 'mesh-native', None
    with contextlib.redirect_stdout(io.StringIO()):
        base.prepare(args)
    run = base.run_path(args.run_id)
    plan = base.read(run / 'launch.json')
    argument_file = Path(plan['argumentFile']['path'])
    arguments = argument_file.read_text(encoding='utf-8')
    if 'ActiveProcessorCount' in arguments:
        raise ValueError('Prepared argument file already declares a processor override')
    argument_file.write_text(base.quote_argument('-XX:ActiveProcessorCount=2') + '\n' + arguments, encoding='utf-8')
    world = Path(plan['gameDirectory']) / 'saves' / ('orthlib-mesh-' + args.run_id)
    if world.exists():
        raise ValueError('The mesh fixture must create its own fresh world')
    copied_registration = run / 'evidence/r2-native-costs-registration.md'
    shutil.copyfile(COST_REGISTRATION, copied_registration)
    if base.digest(copied_registration) != registration['sha256']:
        raise ValueError('Native cost registration changed during preparation')
    plan.update(argumentFile=base.describe(argument_file), expectedWorldDirectory=str(world),
                fixture='orthlib-live-world-mesh', activeProcessorCount=2,
                nativeCostRegistration=registration, nativeCostRegistrationCopy=base.describe(copied_registration),
                qualificationScope='Installed client, fresh owned world, worker capture/publication and native resource retirement')
    base.write(run / 'launch.json', plan)
    print(json.dumps({'state': 'prepared', 'profile': 'mesh-native', 'run': str(run), 'world': str(world)}))


def verify_plan(run: Path, plan: dict, *, before_launch: bool) -> None:
    _installed_verify_plan(run, plan, before_launch=before_launch)
    expected_world = (run / 'client/saves' / ('orthlib-mesh-' + run.name)).resolve()
    if (plan.get('scenario') != 'client' or plan.get('profile') != 'mesh-native'
            or plan.get('fixture') != 'orthlib-live-world-mesh' or plan.get('activeProcessorCount') != 2
            or base.source_path(plan.get('expectedWorldDirectory')) != expected_world):
        raise ValueError('Mesh plan/profile/world ownership differs from its prepared identity')
    verify_cost_registration(run, plan)
    arguments = Path(plan['argumentFile']['path']).read_text(encoding='utf-8')
    if (not arguments.startswith(base.quote_argument('-XX:ActiveProcessorCount=2') + '\n')
            or arguments.count('ActiveProcessorCount') != 1):
        raise ValueError('Mesh processor bound differs from the prepared profile')
    if before_launch and expected_world.exists():
        raise ValueError('Mesh world already exists; select a fresh run')
    probe = next(row for row in plan['installedArtifacts'] if row['role'] == 'probe')
    inspect_probe(Path(probe['path']))


def verify_cost_registration(run: Path, plan: dict) -> None:
    if (plan.get('nativeCostRegistration') != base.describe(COST_REGISTRATION)
            or plan.get('nativeCostRegistrationCopy') != base.describe(run / 'evidence/r2-native-costs-registration.md')
            or plan['nativeCostRegistration']['sha256'] != plan['nativeCostRegistrationCopy']['sha256']):
        raise ValueError('Native cost registration bytes differ from preparation')


base.verify_plan = verify_plan


def launch(args: argparse.Namespace) -> None:
    base.launch(args)


def positive_integer(value, field: str) -> int:
    if type(value) is not int or value <= 0:
        raise ValueError('Mesh observation must be a positive integer: ' + field)
    return value


def integer(value, field: str, minimum: int = 0, maximum: int = 2**63 - 1) -> int:
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError('Mesh observation is outside its integer bound: ' + field)
    return value


def validate_direct(value: dict, kind: str, reason: str = '') -> dict:
    fields = {'kind', 'reason', 'vertices', 'beforeVertices', 'afterVertices', 'beforeBytes', 'afterBytes',
              'sentinelUnchanged', 'allBytesUnchanged', 'hostFinalized', 'hostReset', 'callbackFired',
              'injectedCaught', 'actualNativeTaskFinished'}
    if not isinstance(value, dict) or set(value) != fields:
        raise ValueError('Mesh direct emission fields differ from the registered protocol')
    if value['kind'] != kind or value['reason'] != reason:
        raise ValueError('Mesh direct emission returned the wrong outcome')
    before = integer(value['beforeVertices'], 'direct.beforeVertices', 4, 4)
    after = integer(value['afterVertices'], 'direct.afterVertices', 4, 28)
    vertices = integer(value['vertices'], 'direct.vertices', 0, 24)
    if (integer(value['beforeBytes'], 'direct.beforeBytes') != before * 28
            or integer(value['afterBytes'], 'direct.afterBytes') != after * 28):
        raise ValueError('Mesh direct emission byte and vertex counts disagree')
    for field in ('sentinelUnchanged', 'allBytesUnchanged', 'hostFinalized', 'hostReset',
                  'callbackFired', 'injectedCaught', 'actualNativeTaskFinished'):
        if type(value[field]) is not bool:
            raise ValueError('Mesh direct emission flag is not a boolean: ' + field)
    if not all(value[field] for field in ('sentinelUnchanged', 'hostFinalized', 'hostReset')):
        raise ValueError('Mesh direct emission changed the sentinel or retained borrowed buffer ownership')
    if value['allBytesUnchanged'] != (before == after):
        raise ValueError('Mesh direct emission content evidence contradicts its output count')
    if kind in ('Written', 'Invalidated'):
        if (vertices, after) != (24, 28):
            raise ValueError('Mesh direct emission did not append the expected six faces')
    elif kind == 'Rejected':
        if (vertices, after) != (0, 4):
            raise ValueError('Rejected mesh emission wrote into its borrowed sink')
    elif kind == 'Exception':
        if vertices != 0:
            raise ValueError('Exceptional mesh emission claims a returned vertex result')
    else:
        raise ValueError('Unregistered mesh direct emission outcome')
    if (value['callbackFired'] != (kind in ('Invalidated', 'Exception'))
            or value['injectedCaught'] != (kind == 'Exception')
            or value['actualNativeTaskFinished'] != (kind in ('Rejected', 'Invalidated'))):
        raise ValueError('Mesh direct callback/task observations contradict their outcome')
    return dict(value)


def validate_observations(observed: dict, plan: dict) -> dict:
    """Protocol fields are coordinated with the native fixture, independent from check booleans."""
    if observed.get('worldLoaded') is not True or observed.get('returnedToMainMenu') is not True:
        raise ValueError('Mesh run must load its fresh world and return to the main menu')
    world = base.source_path(observed.get('worldDirectory'))
    if world != Path(plan['expectedWorldDirectory']).resolve():
        raise ValueError('Mesh observation belongs to another world')
    client = positive_integer(observed.get('clientThreadId'), 'clientThreadId')
    worker = positive_integer(observed.get('workerThreadId'), 'workerThreadId')
    if client == worker:
        raise ValueError('Mesh preparation did not execute on a distinct worker')
    captured = positive_integer(observed.get('capturedRequestId'), 'capturedRequestId')
    current = positive_integer(observed.get('currentRequestId'), 'currentRequestId')
    published = positive_integer(observed.get('publishedRequestId'), 'publishedRequestId')
    if captured == current or published != current:
        raise ValueError('Mesh publication did not reject stale capture and admit the current request')
    if type(observed.get('stalePreparations')) is not int or observed['stalePreparations'] != 3:
        raise ValueError('Mesh fixture did not exercise all three stale preparation cases')
    if type(observed.get('stalePublications')) is not int or observed['stalePublications'] != 0:
        raise ValueError('Mesh fixture published stale output')
    created = positive_integer(observed.get('createdVbos'), 'createdVbos')
    if (type(observed.get('deletedVbos')) is not int or observed['deletedVbos'] != created
            or type(observed.get('liveVbos')) is not int or observed['liveVbos'] != 0):
        raise ValueError('Mesh fixture has not retired every owned native buffer')
    before, after = observed.get('atlasGenerationBefore'), observed.get('atlasGenerationAfter')
    if type(before) is not int or before < 0 or type(after) is not int or after <= before:
        raise ValueError('Mesh resource reload did not advance the atlas generation')
    block_reads = positive_integer(observed.get('liveBlockReads'), 'liveBlockReads')
    light_reads = positive_integer(observed.get('liveLightReads'), 'liveLightReads')
    uploaded_bytes = positive_integer(observed.get('uploadedBytes'), 'uploadedBytes')
    return {'world': str(world), 'clientThreadId': client, 'workerThreadId': worker,
            'capturedRequestId': captured, 'currentRequestId': current, 'publishedRequestId': published,
            'stalePreparations': 3, 'stalePublications': 0,
            'createdVbos': created, 'deletedVbos': created, 'liveVbos': 0,
            'atlasGenerationBefore': before, 'atlasGenerationAfter': after,
            'liveBlockReads': block_reads, 'liveLightReads': light_reads, 'uploadedBytes': uploaded_bytes}


def validate_attempts(observed: dict, lifecycle: dict) -> list[dict]:
    attempts = observed.get('attempts')
    if not isinstance(attempts, list) or len(attempts) != 7:
        raise ValueError('Mesh fixture must retain all seven ordered native attempts')
    workers = observed.get('ownedWorkerThreadIds')
    if (not isinstance(workers, list) or len(workers) != 2
            or any(type(worker) is not int or worker <= 0 for worker in workers)
            or len(set(workers)) != 2 or lifecycle['clientThreadId'] in workers):
        raise ValueError('Mesh fixture must identify its two distinct owned native workers')
    fields = {'request', 'worldIncarnation', 'atlasGeneration', 'captureThread', 'workerThread',
              'publicationThread', 'publicationRequest', 'publicationIncarnation', 'publicationGeneration',
              'held', 'cpuComplete', 'returned', 'published', 'blockReads', 'lightReads', 'ownerReads',
              'otherReads', 'modelCalls', 'machineCalls', 'overlayCalls', 'plateCalls', 'rejectedSelections',
              'workerGlContextAbsent', 'directInitial', 'directAfterInvalidation', 'exceptionCleanup',
              'exceptionRecovery', 'aoColorDifferences'}
    cases = profile()['attemptCases']
    published = {1, 3, 5}
    rejected = {2: 'REQUEST_CHANGED', 4: 'ATLAS_CHANGED', 7: 'WORLD_CHANGED'}
    admitted = []
    for request, row in enumerate(attempts, 1):
        if not isinstance(row, dict) or set(row) != fields:
            raise ValueError('Mesh attempt fields differ from the registered protocol')
        integer(row['request'], 'attempt.request', request, request)
        integer(row['worldIncarnation'], 'attempt.worldIncarnation', 1, 1)
        generation = 1 if request <= 4 else 2
        integer(row['atlasGeneration'], 'attempt.atlasGeneration', generation, generation)
        if (positive_integer(row['captureThread'], 'attempt.captureThread') != lifecycle['clientThreadId']
                or positive_integer(row['workerThread'], 'attempt.workerThread') not in workers):
            raise ValueError('Mesh attempt capture/preparation escaped its native owner/worker')
        expected_flags = {'held': request in rejected, 'cpuComplete': True, 'returned': True,
                          'published': request in published, 'workerGlContextAbsent': True}
        for field, expected in expected_flags.items():
            if row[field] is not expected:
                raise ValueError('Mesh attempt lifecycle flag differs: ' + field)
        publication = {'publicationThread': lifecycle['clientThreadId'], 'publicationRequest': request,
                       'publicationIncarnation': row['worldIncarnation'], 'publicationGeneration': generation}
        for field, expected in publication.items():
            expected = expected if request in published else 0
            integer(row[field], 'attempt.' + field, expected, expected)
        block = integer(row['blockReads'], 'attempt.blockReads', 4097, 500_000)
        light = integer(row['lightReads'], 'attempt.lightReads', 1, 500_000)
        integer(row['ownerReads'], 'attempt.ownerReads', 0, block + light)
        integer(row['otherReads'], 'attempt.otherReads', 0, 0)
        model = integer(row['modelCalls'], 'attempt.modelCalls', 1, 500_000)
        components = [integer(row[field], 'attempt.' + field, 1, 500_000)
                      for field in ('machineCalls', 'overlayCalls', 'plateCalls')]
        if sum(components) != model:
            raise ValueError('Mesh native model callbacks do not reconcile to their consumer paths')
        integer(row['rejectedSelections'], 'attempt.rejectedSelections', 0, 0)
        validate_direct(row['directInitial'], 'Written')
        if request in rejected:
            validate_direct(row['directAfterInvalidation'], 'Rejected', rejected[request])
        elif request == 6:
            validate_direct(row['directAfterInvalidation'], 'Invalidated', 'REQUEST_CHANGED')
        elif row['directAfterInvalidation'] is not None:
            raise ValueError('Mesh successful publication claims an extra invalidation emission')
        if request == 1:
            validate_direct(row['exceptionCleanup'], 'Exception')
            validate_direct(row['exceptionRecovery'], 'Written')
            integer(row['aoColorDifferences'], 'attempt.aoColorDifferences', 1, 24)
        elif (row['exceptionCleanup'] is not None or row['exceptionRecovery'] is not None
                or integer(row['aoColorDifferences'], 'attempt.aoColorDifferences') != 0):
            raise ValueError('Mesh extra AO/exception scenario was not registered')
        admitted.append({'case': cases[request - 1], **row})
    expected_summary = {'capturedRequestId': 2, 'currentRequestId': 5, 'publishedRequestId': 5,
                        'retiredRequestId': 7, 'atlasGenerationBefore': 1, 'atlasGenerationAfter': 2,
                        'directWrittenVertices': 24, 'machineBodyQuads': 6, 'overlayQuads': 1, 'plateQuads': 6,
                        'nativeMachineVertices': 24, 'nativePlateVertices': 24, 'nativeOverlayBytes': 112}
    baseline = attempts[0]
    expected_summary.update(workerThreadId=baseline['workerThread'], liveBlockReads=baseline['blockReads'],
                            liveLightReads=baseline['lightReads'], nativeModelCalls=baseline['modelCalls'],
                            nativeMachineCalls=baseline['machineCalls'], nativeOverlayCalls=baseline['overlayCalls'],
                            nativePlateCalls=baseline['plateCalls'], aoColorDifferences=baseline['aoColorDifferences'])
    for field, expected in expected_summary.items():
        integer(observed.get(field), field, expected, expected)
    created = integer(observed.get('plansCreated'), 'plansCreated', 6, 9)
    if created % 3:
        raise ValueError('Mesh plan count does not cover complete body/overlay/plate generations')
    integer(observed.get('plansRetired'), 'plansRetired', created, created)
    integer(observed.get('livePlans'), 'livePlans', 0, 0)
    integer(observed.get('createdVbos'), 'createdVbos', 4, 4)
    integer(observed.get('litVertices'), 'litVertices', 1)
    lifecycle.update({field: observed[field] for field in expected_summary})
    lifecycle.update(ownedWorkerThreadIds=list(workers), plansCreated=created, plansRetired=created, livePlans=0)
    return admitted


def validate_receipt(plan: dict, receipt: dict, target: dict) -> dict:
    for field in ('runId', 'scenario', 'inputFingerprint'):
        if receipt.get(field) != plan[field]:
            raise ValueError('Mesh receipt identity differs: ' + field)
    if (receipt.get('schema') != 1 or receipt.get('targetId') != target['id'] or receipt.get('platform') != plan['target']
            or receipt.get('status') != 'passed' or receipt.get('errors') != []):
        raise ValueError('Mesh receipt platform/schema/status differs')
    base.validate_receipt_platform(receipt, target)
    base.validate_client_graphics(receipt, target)
    declarations = receipt.get('declarations', {})
    if declarations.get('mapping') != 'SRG' or declarations.get('bootstrap') != plan['bootstrap']:
        raise ValueError('Mesh receipt does not identify the installed bootstrap')
    observed = receipt.get('observed', {})
    if (observed.get('pid') != plan['launcherPid'] or observed.get('deobfuscatedEnvironment') is not False
            or base.source_path(observed.get('workingDirectory')) != Path(plan['gameDirectory']).resolve()):
        raise ValueError('Mesh receipt process, directory or mapping differs')
    for artifact in plan['installedArtifacts']:
        role, expected = artifact['role'], Path(artifact['path']).resolve()
        if (base.source_path(observed.get('codeSources', {}).get(role)) != expected
                or base.source_path(observed.get('modSources', {}).get(role)) != expected):
            raise ValueError('Mesh code/mod source differs from installed candidate: ' + role)
    acceptance = profile()
    checks = receipt.get('checks')
    if (not isinstance(checks, dict) or set(checks) != set(acceptance['checks'])
            or any(not isinstance(value, dict) or value.get('passed') is not True for value in checks.values())):
        raise ValueError('Mesh check inventory is incomplete or failed')
    if receipt.get('screenshots') != acceptance['screenshots']:
        raise ValueError('Mesh capture inventory differs from its profile')
    if receipt.get('fullPackQualified') is not False or receipt.get('humanVisualAcceptance') is not False:
        raise ValueError('Mesh receipt overstates its qualification scope')
    lifecycle = validate_observations(observed, plan)
    lifecycle['attempts'] = validate_attempts(observed, lifecycle)
    lifecycle['nativeCosts'] = costs.validate_costs(observed, lifecycle)
    return lifecycle


def screenshot_shape(data: bytes) -> tuple[int, int]:
    if len(data) < 57 or len(data) > 32 * 1024 * 1024 or data[:8] != b'\x89PNG\r\n\x1a\n':
        raise ValueError('Invalid mesh screenshot signature/length')
    offset, shape, compressed, ended = 8, None, bytearray(), False
    while offset < len(data):
        if offset + 12 > len(data):
            raise ValueError('Truncated mesh screenshot')
        length = struct.unpack('>I', data[offset:offset + 4])[0]
        kind, end = data[offset + 4:offset + 8], offset + 12 + length
        if end > len(data):
            raise ValueError('Mesh screenshot payload exceeds its file')
        payload = data[offset + 8:offset + 8 + length]
        if zlib.crc32(kind + payload) & 0xffffffff != struct.unpack('>I', data[end - 4:end])[0]:
            raise ValueError('Mesh screenshot checksum differs')
        if offset == 8 and kind != b'IHDR':
            raise ValueError('Mesh screenshot does not begin with IHDR')
        if kind == b'IHDR':
            if length != 13 or shape is not None:
                raise ValueError('Duplicate/malformed mesh screenshot header')
            width, height, bits, color, compression, filtering, interlace = struct.unpack('>IIBBBBB', payload)
            if ((width, height) != (960, 540) or bits != 8 or color not in (2, 6)
                    or (compression, filtering, interlace) != (0, 0, 0)):
                raise ValueError('Unsupported mesh screenshot shape/encoding')
            shape = width, height, 3 if color == 2 else 4
        elif kind == b'IDAT':
            compressed.extend(payload)
        elif kind == b'IEND':
            if length != 0 or end != len(data):
                raise ValueError('Malformed mesh screenshot end')
            ended = True
        offset = end
    if shape is None or not compressed or not ended:
        raise ValueError('Incomplete mesh screenshot')
    width, height, channels = shape
    expected = height * (1 + width * channels)
    decoder = zlib.decompressobj()
    pixels = decoder.decompress(compressed, expected + 1)
    if len(pixels) != expected or not decoder.eof or decoder.unconsumed_tail or decoder.unused_data:
        raise ValueError('Invalid mesh screenshot decompressed rows')
    if any(pixels[row * (1 + width * channels)] > 4 for row in range(height)):
        raise ValueError('Invalid mesh screenshot row filter')
    return width, height


def inspect_class_loads(path: Path) -> dict:
    classes = set(re.findall(r'\[class,load\]\s+(\S+)\s+source:', path.read_text(encoding='utf-8', errors='replace')))
    if not {'dev.orthlib.OrthLib', 'dev.orthlib.verification.mesh.MeshProbeMod',
            'dev.orthlib.api.mesh.MeshDefinition', 'dev.orthlib.client.mesh.MeshPlan'} <= classes:
        raise ValueError('Class-load log does not prove root, mesh probe and exported mesh API loaded')
    if any(value.startswith(('com.cleanroommc.modularui.', 'dev.orthlib.integration.mui.')) for value in classes):
        raise ValueError('Optional MUI classes entered the root-only mesh fixture')
    return {**base.describe(path), 'loadedClassCount': len(classes), 'optionalMuiAbsent': True,
            'exportedMeshApiLoaded': True}


def collect(args: argparse.Namespace) -> None:
    run = base.run_path(args.run_id)
    plan = base.read(run / 'launch.json')
    if plan.get('state') != 'exited' or plan.get('launcherExitCode') != 0:
        raise ValueError('Mesh JVM did not exit successfully')
    verify_plan(run, plan, before_launch=False)
    receipt_path = run / 'evidence/receipt.json'
    receipt = base.read(receipt_path)
    lifecycle = validate_receipt(plan, receipt, base.load_target(ROOT))
    world = Path(plan['expectedWorldDirectory'])
    if not world.is_dir() or not (world / 'level.dat').is_file():
        raise ValueError('The fresh mesh world was not persisted under the owned game directory')
    screenshots = []
    for relative in receipt['screenshots']:
        path = (run / 'evidence' / base.safe_relative(relative)).resolve()
        if not path.is_relative_to(run / 'evidence'):
            raise ValueError('Mesh screenshot escaped its evidence root')
        shape = screenshot_shape(path.read_bytes())
        screenshots.append({**base.describe(path), 'width': shape[0], 'height': shape[1]})
    result = {'schema': 1, 'runId': run.name, 'profile': 'mesh-native', 'scenario': 'client', 'status': 'passed',
              'collectedAtUtc': base.now(), 'target': plan['target'], 'inputFingerprint': plan['inputFingerprint'],
              'launch': base.describe(run / 'launch.json'), 'receipt': base.describe(receipt_path),
              'log': base.inspect_runtime_log(run / 'process.log'), 'sourceArchive': plan['sourceArchive'],
              'candidateArtifacts': plan['candidateArtifacts'], 'installedArtifacts': plan['installedArtifacts'],
              'runtimeManifest': plan['runtimeManifest'], 'runtimeInputCount': len(plan['runtimeInputs']),
              'nativeCostRegistration': plan['nativeCostRegistration'],
              'nativeCostRegistrationCopy': plan['nativeCostRegistrationCopy'],
              'observedRuntimeSources': base.loaded_runtime_sources(plan, receipt, run),
              'classLoads': inspect_class_loads(Path(plan['gameDirectory']) / 'class-load.log'),
              'nativeLoads': base.inspect_native_loads(Path(plan['gameDirectory']) / 'native-libraries.log', plan),
              'assertions': len(receipt['checks']), 'screenshots': screenshots, 'lifecycle': lifecycle,
              'savedWorld': base.describe(world / 'level.dat'),
              'testedArtifactMapping': 'Installed SRG artifacts via official Cleanroom Foundation bootstrap',
              'installableArtifactRuntimeQualified': True, 'fullPackQualified': False,
              'humanVisualAcceptance': False, 'physicalInput': False}
    base.write(run / 'evidence/collection.json', result, exclusive=True)
    print(json.dumps({'status': 'passed', 'profile': 'mesh-native', 'collection': str(run / 'evidence/collection.json')}))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest='command', required=True)
    prep = commands.add_parser('prepare')
    prep.add_argument('run_id')
    prep.add_argument('--runtime', type=Path, required=True)
    prep.add_argument('--candidate', type=Path, required=True)
    prep.add_argument('--probe', type=Path, required=True)
    prep.add_argument('--java-home', type=Path)
    prep.add_argument('--timeout', type=int, default=900)
    prep.set_defaults(action=prepare)
    for name, action in (('launch', launch), ('collect', collect)):
        command = commands.add_parser(name)
        command.add_argument('run_id')
        command.set_defaults(action=action)
    args = parser.parse_args()
    if args.command == 'prepare' and not 60 <= args.timeout <= 1200:
        parser.error('Mesh deadline must be between 60 and 1200 seconds')
    try:
        args.action(args)
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError,
            zipfile.BadZipFile) as failure:
        parser.exit(1, 'Mesh qualification rejected: ' + str(failure) + '\n')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
