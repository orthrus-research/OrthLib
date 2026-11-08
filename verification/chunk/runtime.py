"""Run the isolated installed live-world chunk fixture using the verified platform bootstrap."""
from __future__ import annotations

import argparse
import contextlib
import importlib.util
import io
import json
from pathlib import Path
import re
import struct
import subprocess
import sys
import zipfile
import zlib

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location('orthlib_chunk_installed_runtime', ROOT / 'verification/installed/runtime.py')
base = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(base)
base.RUNS = ROOT / 'run/chunk'
_installed_inspect_candidate = base.inspect_candidate
_installed_verify_plan = base.verify_plan


def inspect_probe(path: Path) -> None:
    with zipfile.ZipFile(path) as archive:
        classes = [name for name in archive.namelist() if name.endswith('.class')]
        if ('dev/orthlib/verification/chunk/ChunkProbeMod.class' not in classes
                or any(not name.startswith('dev/orthlib/verification/chunk/') for name in classes)):
            raise ValueError('Selected probe does not contain only the exact chunk fixture namespace')
        metadata = json.loads(archive.read('mcmod.info'))
        if not isinstance(metadata, list) or len(metadata) != 1 or metadata[0].get('modid') != 'orthlib_chunk_probe':
            raise ValueError('Selected chunk mod metadata differs from the fixture')


def inspect_candidate(path: Path, role: str, target: dict) -> dict:
    record = _installed_inspect_candidate(path, role, target)
    if role == 'probe':
        inspect_probe(path)
    return record


base.inspect_candidate = inspect_candidate


def profile(name: str = 'chunk') -> dict:
    if name != 'chunk':
        raise ValueError('This harness accepts only the live-world chunk profile')
    value = base.read(Path(__file__).with_name('profile.json'))
    if (value.get('schema') != 1 or value.get('name') != 'chunk' or value.get('enabled') is not True
            or value.get('artifactClassifier') != 'chunk-probe' or value.get('extensions') != []
            or value.get('activeProcessorCount') != 2):
        raise ValueError('Chunk acceptance profile is incomplete or changed')
    checks, captures = value.get('checks'), value.get('screenshots')
    if (not isinstance(checks, list) or not 1 <= len(checks) <= 100 or len(set(checks)) != len(checks)
            or any(not re.fullmatch(r'[a-z][a-z0-9_]{0,99}', check) for check in checks)
            or not isinstance(captures, list) or not 1 <= len(captures) <= 8 or len(set(captures)) != len(captures)
            or any(not re.fullmatch(r'screenshots/[A-Za-z0-9._-]+\.png', capture) for capture in captures)):
        raise ValueError('Chunk check/capture inventory is incomplete')
    return value


# These are in-process bindings only. The installed harness file remains unchanged.
base.capability_profile = profile


def prepare(args: argparse.Namespace) -> None:
    args.scenario, args.profile, args.eula_authorization = 'client', 'chunk', None
    with contextlib.redirect_stdout(io.StringIO()):
        base.prepare(args)
    run = base.run_path(args.run_id)
    plan = base.read(run / 'launch.json')
    argument_file = Path(plan['argumentFile']['path'])
    arguments = argument_file.read_text(encoding='utf-8')
    if 'ActiveProcessorCount' in arguments:
        raise ValueError('Prepared argument file already declares a processor override')
    argument_file.write_text(base.quote_argument('-XX:ActiveProcessorCount=2') + '\n' + arguments, encoding='utf-8')
    world = Path(plan['gameDirectory']) / 'saves' / ('orthlib-chunk-' + args.run_id)
    if world.exists():
        raise ValueError('The chunk fixture must create its own fresh world')
    plan.update(argumentFile=base.describe(argument_file), expectedWorldDirectory=str(world),
                fixture='orthlib-live-world-chunk', activeProcessorCount=2,
                qualificationScope='Installed client, fresh owned world, worker capture/publication and native resource retirement')
    base.write(run / 'launch.json', plan)
    print(json.dumps({'state': 'prepared', 'profile': 'chunk', 'run': str(run), 'world': str(world)}))


def verify_plan(run: Path, plan: dict, *, before_launch: bool) -> None:
    _installed_verify_plan(run, plan, before_launch=before_launch)
    expected_world = (run / 'client/saves' / ('orthlib-chunk-' + run.name)).resolve()
    if (plan.get('scenario') != 'client' or plan.get('profile') != 'chunk'
            or plan.get('fixture') != 'orthlib-live-world-chunk' or plan.get('activeProcessorCount') != 2
            or base.source_path(plan.get('expectedWorldDirectory')) != expected_world):
        raise ValueError('Chunk plan/profile/world ownership differs from its prepared identity')
    arguments = Path(plan['argumentFile']['path']).read_text(encoding='utf-8')
    if (not arguments.startswith(base.quote_argument('-XX:ActiveProcessorCount=2') + '\n')
            or arguments.count('ActiveProcessorCount') != 1):
        raise ValueError('Chunk processor bound differs from the prepared profile')
    if before_launch and expected_world.exists():
        raise ValueError('Chunk world already exists; select a fresh run')
    probe = next(row for row in plan['installedArtifacts'] if row['role'] == 'probe')
    inspect_probe(Path(probe['path']))


base.verify_plan = verify_plan


def launch(args: argparse.Namespace) -> None:
    base.launch(args)


def positive_integer(value, field: str) -> int:
    if type(value) is not int or value <= 0:
        raise ValueError('Chunk observation must be a positive integer: ' + field)
    return value


def validate_observations(observed: dict, plan: dict) -> dict:
    """Protocol fields are coordinated with the native fixture, independent from check booleans."""
    if observed.get('worldLoaded') is not True or observed.get('returnedToMainMenu') is not True:
        raise ValueError('Chunk run must load its fresh world and return to the main menu')
    world = base.source_path(observed.get('worldDirectory'))
    if world != Path(plan['expectedWorldDirectory']).resolve():
        raise ValueError('Chunk observation belongs to another world')
    client = positive_integer(observed.get('clientThreadId'), 'clientThreadId')
    worker = positive_integer(observed.get('workerThreadId'), 'workerThreadId')
    if client == worker:
        raise ValueError('Chunk preparation did not execute on a distinct worker')
    captured = positive_integer(observed.get('capturedRequestId'), 'capturedRequestId')
    current = positive_integer(observed.get('currentRequestId'), 'currentRequestId')
    published = positive_integer(observed.get('publishedRequestId'), 'publishedRequestId')
    if captured == current or published != current:
        raise ValueError('Chunk publication did not reject stale capture and admit the current request')
    if type(observed.get('stalePreparations')) is not int or observed['stalePreparations'] != 3:
        raise ValueError('Chunk fixture did not exercise all three stale preparation cases')
    if type(observed.get('stalePublications')) is not int or observed['stalePublications'] != 0:
        raise ValueError('Chunk fixture published stale output')
    created = positive_integer(observed.get('createdVbos'), 'createdVbos')
    if (type(observed.get('deletedVbos')) is not int or observed['deletedVbos'] != created
            or type(observed.get('liveVbos')) is not int or observed['liveVbos'] != 0):
        raise ValueError('Chunk fixture has not retired every owned native buffer')
    before, after = observed.get('atlasGenerationBefore'), observed.get('atlasGenerationAfter')
    if type(before) is not int or before < 0 or type(after) is not int or after <= before:
        raise ValueError('Chunk resource reload did not advance the atlas generation')
    block_reads = positive_integer(observed.get('liveBlockReads'), 'liveBlockReads')
    light_reads = positive_integer(observed.get('liveLightReads'), 'liveLightReads')
    uploaded_bytes = positive_integer(observed.get('uploadedBytes'), 'uploadedBytes')
    return {'world': str(world), 'clientThreadId': client, 'workerThreadId': worker,
            'capturedRequestId': captured, 'currentRequestId': current, 'publishedRequestId': published,
            'stalePreparations': 3, 'stalePublications': 0,
            'createdVbos': created, 'deletedVbos': created, 'liveVbos': 0,
            'atlasGenerationBefore': before, 'atlasGenerationAfter': after,
            'liveBlockReads': block_reads, 'liveLightReads': light_reads, 'uploadedBytes': uploaded_bytes}


def validate_receipt(plan: dict, receipt: dict, target: dict) -> dict:
    for field in ('runId', 'scenario', 'inputFingerprint'):
        if receipt.get(field) != plan[field]:
            raise ValueError('Chunk receipt identity differs: ' + field)
    if (receipt.get('schema') != 1 or receipt.get('targetId') != target['id'] or receipt.get('platform') != plan['target']
            or receipt.get('status') != 'passed' or receipt.get('errors') != []):
        raise ValueError('Chunk receipt platform/schema/status differs')
    base.validate_receipt_platform(receipt, target)
    base.validate_client_graphics(receipt, target)
    declarations = receipt.get('declarations', {})
    if declarations.get('mapping') != 'SRG' or declarations.get('bootstrap') != plan['bootstrap']:
        raise ValueError('Chunk receipt does not identify the installed bootstrap')
    observed = receipt.get('observed', {})
    if (observed.get('pid') != plan['launcherPid'] or observed.get('deobfuscatedEnvironment') is not False
            or base.source_path(observed.get('workingDirectory')) != Path(plan['gameDirectory']).resolve()):
        raise ValueError('Chunk receipt process, directory or mapping differs')
    for artifact in plan['installedArtifacts']:
        role, expected = artifact['role'], Path(artifact['path']).resolve()
        if (base.source_path(observed.get('codeSources', {}).get(role)) != expected
                or base.source_path(observed.get('modSources', {}).get(role)) != expected):
            raise ValueError('Chunk code/mod source differs from installed candidate: ' + role)
    acceptance = profile()
    checks = receipt.get('checks')
    if (not isinstance(checks, dict) or set(checks) != set(acceptance['checks'])
            or any(not isinstance(value, dict) or value.get('passed') is not True for value in checks.values())):
        raise ValueError('Chunk check inventory is incomplete or failed')
    if receipt.get('screenshots') != acceptance['screenshots']:
        raise ValueError('Chunk capture inventory differs from its profile')
    if receipt.get('fullPackQualified') is not False or receipt.get('humanVisualAcceptance') is not False:
        raise ValueError('Chunk receipt overstates its qualification scope')
    return validate_observations(observed, plan)


def screenshot_shape(data: bytes) -> tuple[int, int]:
    if len(data) < 57 or len(data) > 32 * 1024 * 1024 or data[:8] != b'\x89PNG\r\n\x1a\n':
        raise ValueError('Invalid chunk screenshot signature/length')
    offset, shape, compressed, ended = 8, None, bytearray(), False
    while offset < len(data):
        if offset + 12 > len(data):
            raise ValueError('Truncated chunk screenshot')
        length = struct.unpack('>I', data[offset:offset + 4])[0]
        kind, end = data[offset + 4:offset + 8], offset + 12 + length
        if end > len(data):
            raise ValueError('Chunk screenshot payload exceeds its file')
        payload = data[offset + 8:offset + 8 + length]
        if zlib.crc32(kind + payload) & 0xffffffff != struct.unpack('>I', data[end - 4:end])[0]:
            raise ValueError('Chunk screenshot checksum differs')
        if offset == 8 and kind != b'IHDR':
            raise ValueError('Chunk screenshot does not begin with IHDR')
        if kind == b'IHDR':
            if length != 13 or shape is not None:
                raise ValueError('Duplicate/malformed chunk screenshot header')
            width, height, bits, color, compression, filtering, interlace = struct.unpack('>IIBBBBB', payload)
            if ((width, height) != (960, 540) or bits != 8 or color not in (2, 6)
                    or (compression, filtering, interlace) != (0, 0, 0)):
                raise ValueError('Unsupported chunk screenshot shape/encoding')
            shape = width, height, 3 if color == 2 else 4
        elif kind == b'IDAT':
            compressed.extend(payload)
        elif kind == b'IEND':
            if length != 0 or end != len(data):
                raise ValueError('Malformed chunk screenshot end')
            ended = True
        offset = end
    if shape is None or not compressed or not ended:
        raise ValueError('Incomplete chunk screenshot')
    width, height, channels = shape
    expected = height * (1 + width * channels)
    decoder = zlib.decompressobj()
    pixels = decoder.decompress(compressed, expected + 1)
    if len(pixels) != expected or not decoder.eof or decoder.unconsumed_tail or decoder.unused_data:
        raise ValueError('Invalid chunk screenshot decompressed rows')
    if any(pixels[row * (1 + width * channels)] > 4 for row in range(height)):
        raise ValueError('Invalid chunk screenshot row filter')
    return width, height


def inspect_class_loads(path: Path) -> dict:
    classes = set(re.findall(r'\[class,load\]\s+(\S+)\s+source:', path.read_text(encoding='utf-8', errors='replace')))
    if not {'dev.orthlib.OrthLib', 'dev.orthlib.verification.chunk.ChunkProbeMod'} <= classes:
        raise ValueError('Class-load log does not prove root and chunk probe entrypoints loaded')
    if any(value.startswith(('com.cleanroommc.modularui.', 'dev.orthlib.integration.mui.')) for value in classes):
        raise ValueError('Optional MUI classes entered the root-only chunk fixture')
    return {**base.describe(path), 'loadedClassCount': len(classes), 'optionalMuiAbsent': True}


def collect(args: argparse.Namespace) -> None:
    run = base.run_path(args.run_id)
    plan = base.read(run / 'launch.json')
    if plan.get('state') != 'exited' or plan.get('launcherExitCode') != 0:
        raise ValueError('Chunk JVM did not exit successfully')
    verify_plan(run, plan, before_launch=False)
    receipt_path = run / 'evidence/receipt.json'
    receipt = base.read(receipt_path)
    lifecycle = validate_receipt(plan, receipt, base.load_target(ROOT))
    world = Path(plan['expectedWorldDirectory'])
    if not world.is_dir() or not (world / 'level.dat').is_file():
        raise ValueError('The fresh chunk world was not persisted under the owned game directory')
    screenshots = []
    for relative in receipt['screenshots']:
        path = (run / 'evidence' / base.safe_relative(relative)).resolve()
        if not path.is_relative_to(run / 'evidence'):
            raise ValueError('Chunk screenshot escaped its evidence root')
        shape = screenshot_shape(path.read_bytes())
        screenshots.append({**base.describe(path), 'width': shape[0], 'height': shape[1]})
    result = {'schema': 1, 'runId': run.name, 'profile': 'chunk', 'scenario': 'client', 'status': 'passed',
              'collectedAtUtc': base.now(), 'target': plan['target'], 'inputFingerprint': plan['inputFingerprint'],
              'launch': base.describe(run / 'launch.json'), 'receipt': base.describe(receipt_path),
              'log': base.inspect_runtime_log(run / 'process.log'), 'sourceArchive': plan['sourceArchive'],
              'candidateArtifacts': plan['candidateArtifacts'], 'installedArtifacts': plan['installedArtifacts'],
              'runtimeManifest': plan['runtimeManifest'], 'runtimeInputCount': len(plan['runtimeInputs']),
              'observedRuntimeSources': base.loaded_runtime_sources(plan, receipt, run),
              'classLoads': inspect_class_loads(Path(plan['gameDirectory']) / 'class-load.log'),
              'nativeLoads': base.inspect_native_loads(Path(plan['gameDirectory']) / 'native-libraries.log', plan),
              'assertions': len(receipt['checks']), 'screenshots': screenshots, 'lifecycle': lifecycle,
              'savedWorld': base.describe(world / 'level.dat'),
              'testedArtifactMapping': 'Installed SRG artifacts via official Cleanroom Foundation bootstrap',
              'installableArtifactRuntimeQualified': True, 'fullPackQualified': False,
              'humanVisualAcceptance': False, 'physicalInput': False}
    base.write(run / 'evidence/collection.json', result, exclusive=True)
    print(json.dumps({'status': 'passed', 'profile': 'chunk', 'collection': str(run / 'evidence/collection.json')}))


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
        parser.error('Chunk deadline must be between 60 and 1200 seconds')
    try:
        args.action(args)
    except (OSError, ValueError, KeyError, TypeError, RuntimeError, subprocess.SubprocessError,
            zipfile.BadZipFile) as failure:
        parser.exit(1, 'Chunk qualification rejected: ' + str(failure) + '\n')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
