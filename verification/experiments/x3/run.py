"""Build X3 in isolation; run JMH only after the coordinator grants a quiet window."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import platform
import subprocess
import sys
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
PLATFORM = json.loads((ROOT / 'verification/platform.json').read_text())
PROFILE = json.loads((HERE / 'profile.json').read_text())
sys.path.insert(0, str(HERE.parents[1]))
from platform_target import resolve_jdk  # noqa: E402
_JDK = []


def jdk() -> Path:
    """The platform JDK (resolve_jdk: set ORTHLIB_JAVA_HOME), resolved on first use."""
    if not _JDK:
        _JDK.append(Path(resolve_jdk(PLATFORM)['home']))
    return _JDK[0]


CACHE = Path.home() / '.gradle/caches/modules-2/files-2.1'
DEPENDENCIES = [
    ('org.openjdk.jmh', 'jmh-core', '1.37'),
    ('org.openjdk.jmh', 'jmh-generator-annprocess', '1.37'),
    ('net.sf.jopt-simple', 'jopt-simple', '5.0.4'),
    ('org.apache.commons', 'commons-math3', '3.6.1'),
]


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def inputs():
    files = [HERE / 'profile.json', HERE / 'run.py', ROOT / 'verification/platform.json']
    files += sorted((HERE / 'src').rglob('*.java'))
    return {str(p.relative_to(ROOT)): sha(p) for p in files}


def dependencies():
    result = []
    for group, artifact, version in DEPENDENCIES:
        candidates = list((CACHE / group / artifact / version).glob(f'*/{artifact}-{version}.jar'))
        if len(candidates) != 1:
            raise RuntimeError(f'Expected one cached {artifact}-{version}.jar, found {candidates}')
        result.append(candidates[0])
    return result


def command(args, log, timeout=120):
    started = datetime.now(timezone.utc).isoformat()
    with log.open('w', encoding='utf-8') as output:
        result = subprocess.run([str(arg) for arg in args], stdout=output, stderr=subprocess.STDOUT,
                                cwd=ROOT, timeout=timeout, text=True)
    record = {'args': [str(arg) for arg in args], 'startedAtUtc': started,
              'finishedAtUtc': datetime.now(timezone.utc).isoformat(),
              'exitCode': result.returncode, 'log': str(log.relative_to(ROOT)), 'logSha256': sha(log)}
    if result.returncode:
        raise RuntimeError(f'Command failed ({result.returncode}); inspect {log}')
    return record


def prepare(run):
    build = HERE / 'build' / run
    evidence = HERE / 'evidence' / run
    build.mkdir(parents=True, exist_ok=False)
    evidence.mkdir(parents=True, exist_ok=False)
    sources = inputs()
    deps = dependencies()
    classes = build / 'classes'
    generated = build / 'generated'
    classes.mkdir()
    generated.mkdir()
    java = jdk() / 'bin/java.exe'
    javac = jdk() / 'bin/javac.exe'
    commands = [command([java, '-version'], evidence / 'java-version.log')]
    version = (evidence / 'java-version.log').read_text()
    assert PLATFORM['java']['runtimeVersion'] in version and 'Temurin' in version, version
    commands.append(command([javac, '--release', '26', '-encoding', 'UTF-8', '-d', classes,
                             HERE / 'src/x3/Reference.java'], evidence / 'compile-reference.log'))
    cp = os.pathsep.join(map(str, [classes, *deps]))
    processor_path = os.pathsep.join(map(str, deps[:2]))
    preview_sources = sorted(p for p in (HERE / 'src').rglob('*.java') if p.name != 'Reference.java')
    assert any(p.name == 'LazyDataOracles.java' for p in preview_sources), 'Oracle source missing'
    commands.append(command([javac, '--enable-preview', '--release', '26', '-encoding', 'UTF-8',
                             '-cp', cp, '-processorpath', processor_path,
                             '-processor', 'org.openjdk.jmh.generators.BenchmarkProcessor',
                             '-s', generated, '-d', classes, *preview_sources], evidence / 'compile-preview.log'))
    artifact = build / 'x3-lazy-data.jar'
    commands.append(command([jdk() / 'bin/jar.exe', '--create', '--file', artifact, '-C', classes, '.'],
                            evidence / 'package.log'))
    runtime_cp = os.pathsep.join(map(str, [artifact, *deps]))
    flags = ['--enable-preview', '-Xms512m', '-Xmx512m', '-XX:+UseG1GC']
    for fork in range(3):
        commands.append(command([java, *flags, '-cp', runtime_cp, 'x3.LazyDataOracles'],
                                evidence / f'oracles-{fork}.json', timeout=90))
    versions = {}
    with zipfile.ZipFile(artifact) as archive:
        for name in archive.namelist():
            if name.endswith('.class'):
                data = archive.read(name)
                versions[name] = {'major': int.from_bytes(data[6:8], 'big'),
                                  'minor': int.from_bytes(data[4:6], 'big')}
    assert {v['major'] for v in versions.values()} == {70}
    assert versions['x3/Reference.class']['minor'] == 0
    assert versions['x3/LazyGeneration.class']['minor'] == 65535
    assert sources == inputs(), 'Experiment inputs changed during preparation'
    receipt = {'schema': 1, 'run': run, 'preparedAtUtc': datetime.now(timezone.utc).isoformat(),
               'sourceInputs': sources, 'javaHome': str(jdk()), 'javaVersion': version,
               'javaExecutableSha256': sha(java), 'javacExecutableSha256': sha(javac),
               'jdkReleaseSha256': sha(jdk() / 'release'),
               'host': {'system': platform.platform(), 'processor': platform.processor(),
                        'processorIdentifier': os.environ.get('PROCESSOR_IDENTIFIER'),
                        'logicalProcessors': os.cpu_count()},
               'dependencies': [{'path': str(p), 'sha256': sha(p)} for p in deps],
               'artifact': {'path': str(artifact.relative_to(ROOT)), 'sha256': sha(artifact)},
               'classfileVersions': versions, 'runtimeFlags': flags,
               'commands': commands, 'productionChanged': False,
               'measurementStatus': 'waiting for quiet window'}
    (evidence / 'prepare.json').write_text(json.dumps(receipt, indent=2) + '\n')
    print(json.dumps({'prepared': run, 'evidence': str(evidence), 'classfiles': len(versions)}))


def measure(run, quiet):
    assert quiet, 'Coordinator quiet-window grant is required before timing'
    evidence = HERE / 'evidence' / run
    receipt = json.loads((evidence / 'prepare.json').read_text())
    assert receipt['sourceInputs'] == inputs(), 'Prepared source changed; create a fresh run'
    artifact = ROOT / receipt['artifact']['path']
    assert sha(artifact) == receipt['artifact']['sha256']
    deps = [Path(row['path']) for row in receipt['dependencies']]
    assert all(sha(row['path']) == row['sha256'] for row in receipt['dependencies'])
    cp = os.pathsep.join(map(str, [artifact, *deps]))
    result = evidence / 'jmh.json'
    assert not result.exists(), 'Never overwrite benchmark evidence'
    flags = receipt['runtimeFlags']
    args = [jdk() / 'bin/java.exe', *flags, '-cp', cp, 'org.openjdk.jmh.Main', 'x3.LazyDataBenchmark',
            '-wi', '3', '-i', '5', '-w', '200ms', '-r', '300ms', '-f', '3', '-t', '1',
            '-bm', 'avgt', '-tu', 'ns', '-prof', 'gc', '-rf', 'json', '-rff', result,
            '-foe', 'true', '-jvmArgsAppend', ' '.join(flags)]
    record = command(args, evidence / 'jmh.log', timeout=1200)
    rows = json.loads(result.read_text())
    assert len(rows) == 30, f'Incomplete parameter matrix: {len(rows)}'
    assert receipt['sourceInputs'] == inputs(), 'Inputs changed during measurement'
    summary = {'schema': 1, 'run': run, 'quietWindowGranted': True, 'command': record,
               'jmhSha256': sha(result), 'rows': len(rows), 'productionChanged': False,
               'nativeQualified': False}
    (evidence / 'measurement.json').write_text(json.dumps(summary, indent=2) + '\n')
    print(json.dumps({'measured': run, 'rows': len(rows), 'evidence': str(evidence)}))


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('phase', choices=['prepare', 'measure'])
    parser.add_argument('--run', required=True)
    parser.add_argument('--quiet-window-granted', action='store_true')
    args = parser.parse_args()
    if args.phase == 'prepare':
        prepare(args.run)
    else:
        measure(args.run, args.quiet_window_granted)
