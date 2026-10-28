"""Inspect the built artifact and test receipts; does not launch Minecraft."""

import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET
import zipfile
from evidence_inputs import source_inputs, source_digest


root = Path(__file__).resolve().parents[1]
version = next(line.split('=', 1)[1] for line in (root / 'gradle.properties').read_text().splitlines()
               if line.startswith('mod_version='))
artifacts = {
    'mod': root / f'build/libs/orthlib-{version}.jar',
    'mod_mcp': root / f'build/libs/orthlib-{version}-mcp.jar',
    'core': root / f'core/build/libs/orthlib-core-{version}.jar',
    'sources': root / f'build/libs/orthlib-{version}-sources.jar',
    'testkit': root / f'testkit/build/libs/orthlib-testkit-{version}.jar',
}
results = {}
errors = []
core_classes = set()
for kind, path in artifacts.items():
    data = path.read_bytes()
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        classes = {name: archive.read(name) for name in names if name.endswith('.class')}
        majors = sorted({int.from_bytes(data[6:8], 'big') for data in classes.values()})
        results[kind] = {
            'path': str(path.relative_to(root)), 'bytes': len(data),
            'sha256': hashlib.sha256(data).hexdigest(), 'classes': len(classes), 'classfile_majors': majors,
        }
        if kind in ('mod', 'mod_mcp', 'core', 'testkit') and majors != [69]:
            errors.append(f'{kind}: unexpected classfile major {majors}')
        if kind in ('core', 'testkit'):
            if kind == 'core':
                core_classes = set(classes)
            forbidden = (b'net/minecraft/', b'net/minecraftforge/', b'com/cleanroommc/',
                         b'org/lwjgl/', b'com/supersymmetry/', b'gregtech/', b'com/cleanroommc/modularui/')
            violations = [name for name, bytecode in classes.items() if any(p in bytecode for p in forbidden)]
            results[kind]['forbidden_linkage'] = violations
            errors.extend(violations)
        if kind in ('mod', 'mod_mcp'):
            manifest = archive.read('META-INF/MANIFEST.MF').decode()
            results[kind]['manifest'] = manifest
            results[kind]['metadata'] = json.loads(archive.read('mcmod.info'))
            if 'ModType: CRL' not in manifest:
                errors.append('ModType: CRL missing')
            if any(p in classes['dev/orthlib/OrthLib.class'] for p in
                   (b'net/minecraft/client/', b'dev/orthlib/client/')):
                errors.append('Common mod entrypoint references client classes')
            if not all(n.endswith('/') or n.startswith(('dev/orthlib/', 'META-INF/')) or
                       n in ('mcmod.info', 'fernflower_abstract_parameter_names.txt') for n in names):
                errors.append('Unexpected packaged content')
        if kind in ('mod', 'mod_mcp', 'core', 'sources'):
            leaked = [name for name in names if name.startswith('dev/orthlib/testkit/') or
                      name.endswith(('Test.class', 'Probe.class', 'CheckpointChild.class'))]
            results[kind]['development_leaks'] = leaked
            errors.extend(leaked)

with zipfile.ZipFile(artifacts['mod']) as archive:
    missing = sorted(core_classes.difference(archive.namelist()))
    results['mod']['missing_core_classes'] = missing
    errors.extend(missing)
    for family in ('change', 'quantity', 'ownership', 'diagnostics', 'editing', 'scheduling',
                   'rules', 'transform', 'validation'):
        if not any(n.startswith(f'dev/orthlib/api/{family}/') for n in core_classes):
            errors.append(f'Missing contract family: {family}')
    if 'dev/orthlib/minecraft/nbt/NbtDecoder.class' not in archive.namelist():
        errors.append('Missing common NBT adapter')

# The mod's reobfuscation pass rewrites classfiles. Compare exact core bytes before
# that transform, in the exported MCP consumer jar used by the JVM probe.
with zipfile.ZipFile(artifacts['mod_mcp']) as archive, zipfile.ZipFile(artifacts['core']) as standalone:
    different = sorted(name for name in core_classes if name not in archive.namelist()
                       or archive.read(name) != standalone.read(name))
    results['mod_mcp']['different_core_classes'] = different
    errors.extend(different)

tests = {}
for module, base in [('core', root / 'core'), ('common_and_client', root), ('testkit', root / 'testkit')]:
    suites = [ET.parse(p).getroot() for p in (base / 'build/test-results/test').glob('TEST-*.xml')]
    counts = {field: sum(int(s.attrib.get(field, 0)) for s in suites)
              for field in ('tests', 'failures', 'errors', 'skipped')}
    tests[module] = counts
    if not counts['tests'] or any(counts[f] for f in ('failures', 'errors', 'skipped')):
        errors.append(f'{module}: incomplete or failed test run')

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--signal', type=Path, required=True, help='Signal checkout used as the external data fixture')
signal_path = parser.parse_args().signal
signal = {
    'head': subprocess.check_output(['git', '-C', str(signal_path), 'rev-parse', 'HEAD'], text=True).strip(),
    'status': subprocess.check_output(['git', '-C', str(signal_path), 'status', '--porcelain'], text=True).strip(),
}
result = {
    'artifacts': results, 'tests': tests, 'signal': signal,
    'cleanroom': '0.7.12-alpha', 'cleanroom_gradle': '0.22.1', 'java_release': 25,
    'minecraft_launched': False, 'full_pack_qualified': False,
    'errors': errors, 'passed': not errors,
}
inputs = source_inputs(root)
result['source'] = {
    'files': inputs,
    'digest': source_digest(inputs),
}
(root / 'evidence/reusable-contracts-artifacts.json').write_text(json.dumps(result, indent=2) + '\n')
print(json.dumps({'passed': not errors, 'tests': tests, 'artifacts': results, 'errors': errors}, indent=2))
raise SystemExit(bool(errors))
