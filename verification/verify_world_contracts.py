"""Build and verify the isolated world-contract slice; no Minecraft process is launched."""
import sys

if sys.flags.optimize:
    sys.exit('Refusing to run under python -O: every verification check must stay active')

import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import xml.etree.ElementTree as ET
import zipfile

from evidence_inputs import source_digest, source_inputs

# The Java release comes from the single target lock, verification/platform.json.
JAVA_RELEASE = json.loads((Path(__file__).resolve().parent / 'platform.json').read_text(encoding='utf-8'))['java']['major']
CLASS_FILE_MAJOR = JAVA_RELEASE + 44
WORLD_PACKAGE = 'dev/orthlib/api/world/'
FOREIGN_PACKAGES = ('net/minecraft/', 'net/minecraftforge/', 'org/lwjgl/')
FOREIGN_LINKS = tuple(p.encode() for p in FOREIGN_PACKAGES) + (b'cubicchunks/',)


def require(condition, message='World contract verification failed'):
    if not condition:
        raise RuntimeError(message)


def git(*args):
    return subprocess.check_output(['git', *args], cwd=root, text=True).strip()


def jdk_tool(name):
    java_home = os.environ.get('JAVA_HOME')
    tool = shutil.which(name, path=str(Path(java_home) / 'bin')) if java_home else shutil.which(name)
    require(tool, f'{name} not found in ' + (f'JAVA_HOME={java_home}' if java_home else 'PATH (JAVA_HOME is unset)'))
    return tool


def redact(text):
    """Replace the checkout root so recorded logs and their hashes are location-independent."""
    for form in sorted({str(root), root.as_posix()}, key=len, reverse=True):
        text = re.sub(re.escape(form), '<root>', text, flags=re.IGNORECASE)
    return text


root = Path(__file__).resolve().parents[1]
java, javac = jdk_tool('java'), jdk_tool('javac')
head_commit = git('rev-parse', 'HEAD')
changed_paths = git('status', '--porcelain', '--untracked-files=all').splitlines()
before = source_inputs(root)
command = [str(root / 'gradlew.bat'), 'build', '--rerun-tasks', '--no-build-cache',
           '--console=plain', '--max-workers=4']
build = subprocess.run(command, cwd=root, capture_output=True, text=True, timeout=600)
log = redact(build.stdout + build.stderr)
if build.returncode or 'BUILD SUCCESSFUL' not in log:
    failure_log = root / 'build/verification/world-contracts-build-failure.log'
    failure_log.parent.mkdir(parents=True, exist_ok=True)
    failure_log.write_text(log, encoding='utf-8', newline='\n')
    raise RuntimeError(f'Gradle build failed (exit {build.returncode}); see {failure_log.relative_to(root)}')
require(source_inputs(root) == before, 'Source inputs changed during build')

suites = []
for module in ('core', '.', 'testkit'):
    reports = list((root / module / 'build/test-results/test').glob('TEST-*.xml'))
    require(reports, f'No test reports for {module}')
    for path in reports:
        suite = ET.parse(path).getroot()
        require(all(int(suite.attrib[key]) == 0 for key in ('failures', 'errors', 'skipped')),
                f'Unclean test suite {suite.attrib["name"]}')
        suites.append({'name': suite.attrib['name'], 'tests': int(suite.attrib['tests']), 'module': module})
world_test_dir = root / 'core/src/test/java' / WORLD_PACKAGE
expected_world_suites = {WORLD_PACKAGE.replace('/', '.') + p.stem for p in world_test_dir.glob('*Test.java')}
world_suites = [s for s in suites if s['name'].startswith(WORLD_PACKAGE.replace('/', '.'))]
require(expected_world_suites, f'No world test sources under {world_test_dir.relative_to(root)}')
require({s['name'] for s in world_suites} == expected_world_suites, f'World suites {world_suites}')
world_tests = sum(s['tests'] for s in world_suites)
require(world_tests > 0, 'World suites ran no tests')

version = next(line.split('=', 1)[1] for line in (root / 'gradle.properties').read_text().splitlines()
               if line.startswith('mod_version='))
core = root / f'core/build/libs/orthlib-core-{version}.jar'
runtime = root / f'build/libs/orthlib-{version}.jar'
compiled_dir = root / 'core/build/classes/java/main'
compiled_world = sorted(p.relative_to(compiled_dir).as_posix() for p in (compiled_dir / WORLD_PACKAGE).rglob('*.class'))
require(compiled_world, 'No compiled world classes')
artifacts = {}
for name, archive in [('core', core), ('runtime', runtime)]:
    with zipfile.ZipFile(archive) as jar:
        classes = sorted(n for n in jar.namelist() if n.startswith(WORLD_PACKAGE) and n.endswith('.class'))
        require(classes == compiled_world, f'{name} world classes {classes} != compiled {compiled_world}')
        if name == 'core':
            require(not any(n.startswith(FOREIGN_PACKAGES) for n in jar.namelist()),
                    'Core JAR bundles Minecraft, Forge or LWJGL classes')
        for entry in classes:
            data = jar.read(entry)
            require(int.from_bytes(data[6:8], 'big') == CLASS_FILE_MAJOR, f'{entry}: expected Java {JAVA_RELEASE} class file')
            require(all(link not in data for link in FOREIGN_LINKS), f'{entry} links a foreign runtime')
    artifacts[name] = {'path': str(archive.relative_to(root)).replace('\\', '/'),
                       'sha256': hashlib.sha256(archive.read_bytes()).hexdigest(), 'world_class_count': len(classes)}

probe = root / 'verification/WorldBoundsConsumerProbe.java'
consumer_checks = len(re.findall(r'^\s*require\(', probe.read_text(encoding='utf-8'), re.MULTILINE))
require(consumer_checks > 0, 'Consumer probe performs no checks')
output = root / 'build/verification/world-consumer'
output.mkdir(parents=True, exist_ok=True)
compile_result = subprocess.run([javac, '--release', str(JAVA_RELEASE), '-Xlint:all', '-encoding', 'UTF-8',
    '-cp', str(core), '-d', str(output), str(probe)],
    capture_output=True, text=True, timeout=60)
require(compile_result.returncode == 0, compile_result.stdout + compile_result.stderr)
require(not compile_result.stderr, compile_result.stderr)
executed = subprocess.run([java, '-cp', str(output) + os.pathsep + str(core),
    'WorldBoundsConsumerProbe'], capture_output=True, text=True, timeout=60)
require(executed.returncode == 0 and executed.stdout.strip() == f'ORTHLIB_WORLD_CONSUMER_OK {consumer_checks}',
        executed.stdout + executed.stderr)
require(not executed.stderr, executed.stderr)
require(source_inputs(root) == before, 'Source inputs changed during consumer checks')
for artifact in artifacts.values():
    require(hashlib.sha256((root / artifact['path']).read_bytes()).hexdigest() == artifact['sha256'],
            f'{artifact["path"]} changed during verification')

# Evidence is written only after every check has passed, so a failed run never replaces it.
log_bytes = log.encode('utf-8')
receipt = {
    'passed': True,
    'head_commit': head_commit,
    'working_tree': {'state': 'dirty' if changed_paths else 'clean', 'changed_paths': changed_paths},
    'branch': git('branch', '--show-current'),
    'source': {'digest': source_digest(before), 'files': before},
    'verifier_jdk': {
        'resolved_from': 'JAVA_HOME' if os.environ.get('JAVA_HOME') else 'PATH',
        'java_version': subprocess.check_output([java, '-version'], stderr=subprocess.STDOUT, text=True).strip(),
        'scope': 'JDK used by this verifier for the consumer probe; not necessarily the Gradle toolchain JDK',
    },
    'build_command': ['gradlew.bat'] + command[1:],
    'build_log_redaction': 'checkout root replaced with <root> before writing and hashing',
    'build_log_sha256': hashlib.sha256(log_bytes).hexdigest(),
    'tests': {'total': sum(s['tests'] for s in suites), 'world': world_tests, 'failures': 0, 'errors': 0,
              'skipped': 0, 'suites': suites},
    'artifacts': artifacts,
    'exported_core_consumer': {'checks': consumer_checks, 'classpath': ['compiled consumer', artifacts['core']['path']],
        'minecraft_or_external_runtime_dependencies': False},
    'minecraft_launched': False,
    'cubature_adapter_qualified': False,
    'native_runtime_or_full_pack_qualified': False,
}
(root / 'evidence/world-contracts-build.log').write_bytes(log_bytes)
(root / 'evidence/world-contracts.json').write_text(json.dumps(receipt, indent=2) + '\n', encoding='utf-8', newline='\n')
print(json.dumps({'passed': True, 'tests': receipt['tests']['total'], 'world_tests': world_tests,
                  'consumer_checks': consumer_checks, 'working_tree': receipt['working_tree']['state'],
                  'source_digest': receipt['source']['digest']}, indent=2))
