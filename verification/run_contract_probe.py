"""Compile exported APIs and exercise a source-bound handoff in two fresh JVMs."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import uuid
from evidence_inputs import source_inputs, source_digest

root = Path(__file__).resolve().parents[1]
classpath = (root / 'build/contract-probe-classpath.txt').read_text().strip()
archives = [Path(p) for p in classpath.split(os.pathsep)]
assert archives and all(p.is_file() and p.suffix == '.jar' for p in archives), 'Only exported jars are permitted'
artifact_receipt = json.loads((root / 'evidence/reusable-contracts-artifacts.json').read_text())
assert artifact_receipt['passed']
source = artifact_receipt['source']['digest']
for kind in ('mod_mcp', 'core', 'testkit'):
    record = artifact_receipt['artifacts'][kind]
    export = (root / record['path']).resolve()
    assert export in [p.resolve() for p in archives], f'Missing exported {kind} jar'
    assert hashlib.sha256(export.read_bytes()).hexdigest() == record['sha256'], f'Inspected {kind} artifact changed'
dependencies = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in archives}
assert len(dependencies) == len(archives), 'Ambiguous archive names'
dependency_digest = hashlib.sha256(json.dumps(dependencies, sort_keys=True).encode()).hexdigest()
runtime = root / artifact_receipt['artifacts']['mod']['path']
runtime_hash = artifact_receipt['artifacts']['mod']['sha256']
resources = {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
             for p in sorted((root / 'src/main/resources').rglob('*')) if p.is_file()}
resource_digest = hashlib.sha256(json.dumps(resources, sort_keys=True).encode()).hexdigest()


def require_unchanged():
    current = source_inputs(root)
    assert current == artifact_receipt['source']['files'] and source_digest(current) == source, 'Source set or content changed'
    assert (root / 'build/contract-probe-classpath.txt').read_text().strip() == classpath, 'Classpath changed'
    assert {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in archives} == dependencies, 'Artifact or dependency changed'
    assert hashlib.sha256(runtime.read_bytes()).hexdigest() == runtime_hash, 'Runtime artifact changed'
    assert {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in sorted((root / 'src/main/resources').rglob('*')) if p.is_file()} == resources, 'Resources changed'


require_unchanged()
jdk = Path(os.environ['JAVA_HOME']) / 'bin'
output = root / 'build/verification/contracts' / str(uuid.uuid4())
output.mkdir(parents=True)
compiled = subprocess.run([str(jdk / 'javac'), '--release', '25', '-encoding', 'UTF-8', '-cp', classpath,
                           '-d', str(output), str(root / 'verification/ContractConsumerProbe.java')],
                          capture_output=True, text=True)
if compiled.returncode:
    raise RuntimeError('Consumer compilation failed:\n' + compiled.stdout + compiled.stderr)
require_unchanged()
checkpoint = output / 'checkpoint.bin'
receipts = []
for phase in ('prepare', 'resume'):
    require_unchanged()
    result = subprocess.run([str(jdk / 'java'), '-cp', str(output) + os.pathsep + classpath,
                             'ContractConsumerProbe', phase, str(checkpoint), source,
                             dependency_digest, resource_digest], capture_output=True, text=True, timeout=60)
    (output / f'{phase}.log').write_text(result.stdout + result.stderr)
    if result.returncode:
        raise RuntimeError(f'{phase} failed: {result.stdout}\n{result.stderr}')
    require_unchanged()
    receipt = next(line.split() for line in result.stdout.splitlines() if line.startswith('ORTHLIB_CONSUMER_OK'))
    receipts.append({'phase': receipt[1], 'checks': int(receipt[2]), 'process': receipt[3]})
assert receipts[0]['process'] != receipts[1]['process']
core = root / artifact_receipt['artifacts']['core']['path']
testkit = root / artifact_receipt['artifacts']['testkit']['path']
gson = [p for p in archives if p.name.startswith('gson-')]
assert len(gson) == 1, 'Expected one declared Gson artifact'
standalone_classpath = os.pathsep.join(str(p) for p in [core, testkit, gson[0]])
require_unchanged()
compiled = subprocess.run([str(jdk / 'javac'), '--release', '25', '-encoding', 'UTF-8', '-cp', standalone_classpath,
                           '-d', str(output), str(root / 'verification/RuntimeCoreProbe.java')], capture_output=True, text=True)
if compiled.returncode:
    raise RuntimeError('Runtime core consumer compilation failed:\n' + compiled.stdout + compiled.stderr)
require_unchanged()
runtime_classpath = os.pathsep.join(str(p) for p in [output, runtime, testkit, gson[0]])
executed = subprocess.run([str(jdk / 'java'), '-cp', runtime_classpath, 'RuntimeCoreProbe', str(runtime)],
                          capture_output=True, text=True, timeout=60)
(output / 'runtime-core.log').write_text(executed.stdout + executed.stderr)
if executed.returncode:
    raise RuntimeError('Runtime core consumer failed:\n' + executed.stdout + executed.stderr)
require_unchanged()
runtime_checks = int(next(line.split()[1] for line in executed.stdout.splitlines() if line.startswith('ORTHLIB_RUNTIME_CORE_OK')))
evidence = {'passed': True, 'source_digest': source, 'dependencies': dependencies,
          'runtime_sha256': runtime_hash, 'consumer_mapping': 'MCP exported jar',
          'runtime_core_checks': runtime_checks, 'runtime_core_has_minecraft_or_standalone_core': False,
          'dependency_digest': dependency_digest, 'resources': resources, 'resource_digest': resource_digest,
          'checkpoint_sha256': hashlib.sha256(checkpoint.read_bytes()).hexdigest(), 'receipts': receipts,
          'minecraft_launched': False, 'native_persistence_qualified': False}
(root / 'evidence/reusable-contracts-consumer.json').write_text(json.dumps(evidence, indent=2) + '\n')
print(json.dumps({'passed': True, 'receipts': receipts}, indent=2))
