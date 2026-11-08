"""Read-only semantic reproduction; never upgrades the retained native attempt."""
from pathlib import Path
import hashlib
import importlib.util
import json
import struct
import sys
import traceback
import zipfile

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
FROZEN = ROOT / '.worktrees/qualification-coverage-01'
RUN = FROZEN / 'run/coverage-native/coverage-geometry-01'
USERDEV = Path('<gradle-home>/caches/modules-2/files-2.1/com.cleanroommc/cleanroom-userdev/0.7.14-alpha/31bf4a5c6385987a817b27b049d0429165f9b44/cleanroom-userdev-0.7.14-alpha.jar')
MCP = Path('<gradle-home>/caches/9.8.1/transforms/0e9286df37069b6b74ec23a8e64811c8/transformed/minecraft-patched.jar')
PATCH = 'userdev/patches/net/minecraft/client/renderer/texture/TextureAtlasSprite.java.patch'
CLASS = 'net/minecraft/client/renderer/texture/TextureAtlasSprite.class'


def load(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    value = importlib.util.module_from_spec(spec)
    sys.modules[name] = value
    spec.loader.exec_module(value)
    return value


def record(path):
    content = path.read_bytes()
    return {'path': str(path), 'bytes': len(content), 'sha256': hashlib.sha256(content).hexdigest()}


def write_json(name, value):
    with (HERE / name).open('x', encoding='utf-8') as stream:
        json.dump(value, stream, indent=2, allow_nan=False)
        stream.write('\n')


runtime = load('geometry01_diagnostic_runtime', ROOT / 'verification/coverage_native/runtime.py')
old_path = FROZEN / 'verification/coverage_native/geometry.py'
new_path = ROOT / 'verification/coverage_native/geometry.py'
old = load('geometry01_original_oracle', old_path)
new = load('geometry01_corrected_oracle', new_path)
bindings = [record(path) for path in (
    Path(__file__), old_path, new_path, ROOT / 'verification/coverage_native/test_geometry.py',
    ROOT / 'verification/coverage_native/README.md', RUN / 'launch.json', RUN / 'evidence/receipt.json',
    RUN / 'evidence/build-receipt.json', RUN / 'evidence/source-snapshot.zip', RUN / 'process.log',
    RUN / 'client/class-load.log', RUN / 'client/native-libraries.log',
    FROZEN / 'src/coverageProbe/java/dev/orthlib/verification/coverage/CoverageClient.java',
    FROZEN / 'src/coverageProbe/java/dev/orthlib/verification/coverage/geometry/NativePixelCases.java',
    FROZEN / 'src/coverageProbe/java/dev/orthlib/verification/coverage/geometry/GeometryChunk.java')]
plan = runtime.read_json(RUN / 'launch.json', 32 * 1024 * 1024)
receipt = runtime.read_json(RUN / 'evidence/receipt.json')
profile = plan['capabilityProfile']
scenario = runtime.validate_receipt(plan, receipt, runtime.base.load_target(ROOT), profile)
artifacts, images, data_records, capture_records = runtime.inspect_outputs(RUN, profile)

try:
    old.validate(profile, scenario, artifacts, images)
except ValueError as failure:
    original_error = str(failure)
    original_traceback = traceback.format_exc()
else:
    raise RuntimeError('The original frozen semantic rejection did not reproduce')
if original_error != 'Geometry evidence: finite checker sprite atlas bounds differ':
    raise RuntimeError('Unexpected original rejection: ' + original_error)
with (HERE / 'original-semantic-failure.txt').open('x', encoding='utf-8') as stream:
    stream.write('Read-only reproduction using the original frozen collector and retained native outputs.\n')
    stream.write('This is not a new native launch or a successful qualification.\n\n')
    stream.write(original_traceback)

with zipfile.ZipFile(USERDEV) as archive:
    patch = archive.read(PATCH)
with zipfile.ZipFile(MCP) as archive:
    native_class = archive.read(CLASS)
patch_sha = hashlib.sha256(patch).hexdigest()
class_sha = hashlib.sha256(native_class).hexdigest()
if patch_sha != 'd7304375398e02f94a0918671ed86da359f05aa6c3f1471771879f140bb13a60':
    raise RuntimeError('Selected Cleanroom patch changed')
if class_sha != '17bc91226011a883c3fd59b938a013d51b2770bfcdd134b76d28c6f72696e5dd':
    raise RuntimeError('Selected patched Minecraft class changed')
with (HERE / 'selected-TextureAtlasSprite.java.patch').open('xb') as stream:
    stream.write(patch)

pixels = artifacts['data/geometry-pixels.json']
f32 = lambda word: struct.unpack('<f', struct.pack('<I', word & 0xffffffff))[0]
checker_uv = {row['id']: [[f32(row['nativeWords'][vertex * 7 + offset]) for offset in (4, 5)]
                         for vertex in range(4)] for row in pixels['checker']}
ground = []
for row in artifacts['data/geometry-world.json']['cases']:
    layer = row['layers']['CUTOUT_MIPPED']
    words = layer['words']
    cells, errors = set(), []
    for start in range(0, len(words), 28):
        points = [tuple(f32(words[start + vertex * 7 + axis]) for axis in range(3)) for vertex in range(4)]
        rounded = [tuple(round(component) for component in point) for point in points]
        x, z = min(point[0] for point in rounded), min(point[2] for point in rounded)
        if set(rounded) != {(x, 4, z), (x + 1, 4, z), (x + 1, 4, z + 1), (x, 4, z + 1)}:
            raise RuntimeError('Retained ground corner inventory differs')
        cells.add((x, z))
        errors.extend(abs(value - round(value)) for point in points for value in point)
    if cells != {(x, z) for x in range(16) for z in range(16)} or len(words) != 256 * 28:
        raise RuntimeError('Retained ground grid differs')
    ground.append({'case': row['id'], 'cells': len(cells), 'vertices': layer['vertices'],
                   'bytes': layer['bytes'], 'maximumIntegerCoordinateError': max(errors),
                   'sha256': layer['sha256'], 'cpuSha256': layer['cpuSha256'],
                   'fixtureObjectQuadCounts': {name: len(quads) for name, quads in layer['objects'].items()}})

semantic = new.validate(profile, scenario, artifacts, images)
for binding in [*bindings, *data_records, *capture_records]:
    runtime.base.verify_record(binding)
if (RUN / 'evidence/collection.json').exists():
    raise RuntimeError('Original attempt unexpectedly has an accepted collection')
write_json('diagnostic.json', {
    'schema': 1, 'kind': 'retained-geometry-semantic-diagnostic', 'createdAtUtc': runtime.base.now(),
    'diagnosticOnly': True, 'nativeQualification': False, 'retroactiveQualification': False,
    'originalRun': str(RUN), 'originalNativeExitCode': plan['launcherExitCode'],
    'originalCollectionAccepted': False, 'originalSemanticFailure': original_error,
    'originalFailureReproduction': record(HERE / 'original-semantic-failure.txt'),
    'target': plan['target'], 'inputFingerprint': plan['inputFingerprint'],
    'selectedCleanroomProof': {'archive': record(USERDEV), 'entry': PATCH,
        'patch': record(HERE / 'selected-TextureAtlasSprite.java.patch'),
        'patchedMinecraftArchive': record(MCP), 'patchedClassEntry': CLASS,
        'patchedClassBytes': len(native_class), 'patchedClassSha256': class_sha,
        'contract': 'Pinned patch removes 0.01-pixel UV insets; initSprite uses exact pixel-edge ratios.'},
    'checkerBounds': pixels['spriteBounds'], 'checkerPackedUv': checker_uv,
    'groundSourceContract': {'generator': '3;minecraft:bedrock,2*minecraft:dirt,minecraft:grass;1;',
        'seed': 472026, 'layer': 'CUTOUT_MIPPED', 'topY': 4, 'grid': [16, 16],
        'nativeTerrainAppearanceQualified': False},
    'groundCases': ground, 'correctedSemanticReplay': {'status': 'passed',
        'nativeCases': len(semantic['cases']), 'artifacts': len(data_records), 'captures': len(capture_records),
        'qualified': False, 'requiresFreshQualification': True},
    'bindings': bindings, 'nativeArtifacts': data_records, 'nativeCaptures': capture_records})
print(json.dumps({'diagnostic': str(HERE / 'diagnostic.json'), 'semanticStatus': 'passed',
                  'originalErrorReproduced': original_error, 'nativeQualification': False}))
