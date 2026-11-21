"""Isolated Java 26 Vector API/JMH experiment; no Gradle or Minecraft invocation."""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import math
import os
from pathlib import Path
import platform
import shutil
import subprocess
import sys
import time
import urllib.request

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(ROOT / 'verification'))
from platform_target import load_target, resolve_jdk, target_identity, verify_jdk

_EXE = '.exe' if os.name == 'nt' else ''  # the JDK's launchers carry .exe only on Windows

DEPENDENCIES = [
    ('org/openjdk/jmh/jmh-core/1.37/jmh-core-1.37.jar', 'jmh-core'),
    ('org/openjdk/jmh/jmh-generator-annprocess/1.37/jmh-generator-annprocess-1.37.jar', 'jmh-processor'),
    ('net/sf/jopt-simple/jopt-simple/5.0.4/jopt-simple-5.0.4.jar', 'jopt-simple'),
    ('org/apache/commons/commons-math3/3.6.1/commons-math3-3.6.1.jar', 'commons-math3'),
    ('org/jspecify/jspecify/1.0.0/jspecify-1.0.0.jar', 'jspecify'),
]
PROFILE = ROOT / 'docs/experiments/x2-vector-kernels.md'


def timestamp():
    return datetime.now(timezone.utc).isoformat()


def read(path):
    return json.loads(path.read_text(encoding='utf-8'))


def write(path, value):
    path.write_text(json.dumps(value, indent=2, allow_nan=False) + '\n', encoding='utf-8')


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def identity(path):
    return {'path': str(path.resolve()), 'bytes': path.stat().st_size, 'sha256': sha(path)}


def sources():
    paths = sorted([HERE / 'run.py', *HERE.glob('*.java')])
    return {str(path.relative_to(ROOT)): sha(path) for path in paths}


def environment(jdk):
    env = os.environ.copy()
    for key in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS'):
        env.pop(key, None)
    env['JAVA_HOME'] = jdk['home']
    env['PATH'] = str(Path(jdk['home']) / 'bin') + os.pathsep + env.get('PATH', '')
    return env


def execute(argv, log, env):
    started = time.monotonic()
    with log.open('xb') as stream:
        process = subprocess.run(argv, cwd=ROOT, env=env, stdin=subprocess.DEVNULL,
            stdout=stream, stderr=subprocess.STDOUT, check=False,
            creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
    if process.returncode:
        raise RuntimeError(f'Process returned {process.returncode}; retained log: {log}')
    return {'argv': argv, 'exitCode': process.returncode, 'seconds': time.monotonic() - started, 'log': identity(log)}


def prepare(args, run):
    run.mkdir(parents=True, exist_ok=False)
    (run / 'deps').mkdir()
    (run / 'classes').mkdir()
    target = load_target(ROOT)
    jdk = resolve_jdk(target)
    core = args.core_jar.resolve(strict=True)
    shutil.copyfile(core, run / 'deps' / core.name)
    core_copy = run / 'deps' / core.name
    dependencies = []
    for relative, name in DEPENDENCIES:
        url = 'https://repo.maven.apache.org/maven2/' + relative
        request = urllib.request.Request(url, headers={'User-Agent': 'OrthLib-X2'})
        with urllib.request.urlopen(request, timeout=30) as response:
            content = response.read()
        with urllib.request.urlopen(url + '.sha1', timeout=30) as response:
            expected = response.read().decode().strip().split()[0]
        if hashlib.sha1(content).hexdigest() != expected:
            raise ValueError(f'Published checksum mismatch: {url}')
        path = run / 'deps' / Path(relative).name
        path.write_bytes(content)
        dependencies.append({'name': name, 'url': url, 'publishedSha1': expected, **identity(path)})
    shutil.copyfile(PROFILE, run / 'registered-profile.md')
    snapshot = sources()
    classpath = os.pathsep.join([str(core_copy), *(entry['path'] for entry in dependencies)])
    java = str(Path(jdk['home']) / f'bin/java{_EXE}')
    javac = str(Path(jdk['home']) / f'bin/javac{_EXE}')
    flags = ['--release', '26', '--add-modules', 'jdk.incubator.vector', '-Xlint:all,-processing',
             '-cp', classpath, '-processorpath', classpath,
             '-processor', 'org.openjdk.jmh.generators.BenchmarkProcessor', '-d', str(run / 'classes')]
    compilation = execute([javac, *flags, *(str(path) for path in sorted(HERE.glob('*.java')))], run / 'compile.log', environment(jdk))
    runtime_classpath = str(run / 'classes') + os.pathsep + classpath
    enumeration = execute([java, '--add-modules=jdk.incubator.vector', '-cp', runtime_classpath,
                           'org.openjdk.jmh.Main', '-l'], run / 'benchmarks.log', environment(jdk))
    listed = (run / 'benchmarks.log').read_text()
    if not all('dev.orthlib.experiment.x2.TransformBench.' + name in listed for name in ('scalar', 'vector')):
        raise ValueError('Generated JMH benchmarks were not discoverable')
    parity_run = execute([java, '--add-modules=jdk.incubator.vector', '--illegal-final-field-mutation=deny',
                          '-cp', runtime_classpath, 'dev.orthlib.experiment.x2.Parity'], run / 'parity.log', environment(jdk))
    rows = [json.loads(line) for line in (run / 'parity.log').read_text().splitlines() if line.startswith('{')]
    if len(rows) != 1 or rows[0].get('status') != 'passed' or sources() != snapshot:
        raise ValueError('Parity or source freeze failed')
    host = {'platform': platform.platform(), 'processor': platform.processor(), 'logicalCpus': os.cpu_count()}
    if os.name == 'nt':
        result = subprocess.run(['powershell', '-NoProfile', '-Command',
            'Get-CimInstance Win32_Processor | Select-Object Name,NumberOfCores,NumberOfLogicalProcessors | ConvertTo-Json -Compress'],
            text=True, capture_output=True, check=True)
        host['cpu'] = json.loads(result.stdout)
    manifest = {'schema': 1, 'experiment': 'X2', 'state': 'prepared', 'preparedAtUtc': timestamp(),
                'platform': target_identity(ROOT, target), 'jdk': jdk, 'host': host,
                'sourceInputs': snapshot, 'profile': identity(run / 'registered-profile.md'),
                'coreOrigin': identity(core), 'coreCopy': identity(core_copy), 'dependencies': dependencies,
                'compilation': compilation, 'benchmarkEnumeration': enumeration, 'parity': rows[0], 'parityRun': parity_run,
                'classpath': runtime_classpath, 'classes': [identity(path) for path in sorted((run / 'classes').rglob('*')) if path.is_file()],
                'productionChanged': False, 'installedQualification': False}
    write(run / 'manifest.json', manifest)
    print(json.dumps({'state': 'prepared', 'run': str(run), 'parity': rows[0], 'host': host}), flush=True)


def verify(run):
    manifest = read(run / 'manifest.json')
    target = load_target(ROOT)
    if manifest['platform'] != target_identity(ROOT, target) or verify_jdk(Path(manifest['jdk']['home']), target) != manifest['jdk']:
        raise ValueError('Exact platform/JDK changed')
    if sources() != manifest['sourceInputs']:
        raise ValueError('Experiment source changed after preparation')
    for record in [manifest['coreCopy'], manifest['profile'], *manifest['dependencies'], *manifest['classes']]:
        if sha(Path(record['path'])) != record['sha256']:
            raise ValueError('Recorded input changed: ' + record['path'])
    if 'calibration' in manifest:
        recorded = manifest['calibration']
        if sha(Path(recorded['path'])) != recorded['sha256']:
            raise ValueError('Frozen calibration rule changed')
        calibration = read(Path(recorded['path']))
        if sha(Path(calibration['results']['path'])) != calibration['results']['sha256']:
            raise ValueError('Calibration measurements changed')
    if 'measurementResults' in manifest:
        record = manifest['measurementResults']
        if sha(Path(record['path'])) != record['sha256']:
            raise ValueError('Comparison measurements changed')
    return manifest


def jmh(manifest, run, phase):
    java = str(Path(manifest['jdk']['home']) / f'bin/java{_EXE}')
    argv = [java, '--add-modules=jdk.incubator.vector', '-cp', manifest['classpath'], 'org.openjdk.jmh.Main',
            r'.*TransformBench\.scalar' if phase == 'calibration' else r'.*TransformBench\.(scalar|vector)',
            '-f', '3', '-wi', '3', '-i', '5', '-w', '300ms', '-r', '300ms', '-t', '1',
            '-prof', 'gc', '-foe', 'true', '-rf', 'json', '-rff', str(run / (phase + '.json')),
            '-jvm', java, '-jvmArgsAppend', '--add-modules=jdk.incubator.vector -Xms256m -Xmx256m --illegal-final-field-mutation=deny']
    if phase == 'calibration': argv += ['-p', 'count=7,257,65536']
    return execute(argv, run / (phase + '.log'), environment(manifest['jdk']))


def metric_checks(rows):
    problems = []
    for row in rows:
        metric = row['primaryMetric']
        if len(metric['rawData']) != 3 or any(len(fork) != 5 for fork in metric['rawData']):
            problems.append('Incomplete fork/iteration inventory')
        if not math.isfinite(metric['score']) or not math.isfinite(metric['scoreError']) or metric['score'] <= 0:
            problems.append('Invalid measurement')
        if any(not math.isfinite(value) or value <= 0 for fork in metric['rawData'] for value in fork):
            problems.append('Invalid raw measurement')
        confidence = metric['scoreConfidence']
        if len(confidence) != 2 or any(not math.isfinite(value) for value in confidence) or not confidence[0] <= metric['score'] <= confidence[1]:
            problems.append('Invalid confidence interval')
        allocation = row['secondaryMetrics']['gc.alloc.rate.norm']['score']
        if not math.isfinite(allocation) or allocation < 0:
            problems.append('Invalid allocation measurement')
    return problems


def verify_rows(rows, phase):
    methods = ('scalar',) if phase == 'calibration' else ('scalar', 'vector')
    counts = (7, 257, 65536) if phase == 'calibration' else (1, 7, 64, 257, 4096, 65536)
    expected = {('dev.orthlib.experiment.x2.TransformBench.' + method, count, distribution)
                for method in methods for count in counts for distribution in ('ordinary', 'adverse')}
    observed = [(row['benchmark'], int(row['params']['count']), row['params']['distribution']) for row in rows]
    if len(observed) != len(expected) or set(observed) != expected:
        raise ValueError('Benchmark row inventory differs from the registered workload')
    problems = metric_checks(rows)
    if problems: raise ValueError('Invalid measurement evidence: ' + '; '.join(problems))


def iteration_drift(metric):
    return max(abs(fork[-1] - fork[0]) / (sum(fork) / len(fork)) for fork in metric['rawData'])


def calibrate(run):
    manifest = verify(run)
    if manifest['state'] != 'prepared': raise ValueError('Calibration requires a fresh prepared run')
    execution = jmh(manifest, run, 'calibration')
    verify(run)
    rows = read(run / 'calibration.json')
    verify_rows(rows, 'calibration')
    problems = []
    noise, drift = 0.0, 0.0
    for row in rows:
        metric = row['primaryMetric']
        noise = max(noise, metric['scoreError'] / metric['score'])
        drift = max(drift, iteration_drift(metric))
    if noise > .20: problems.append('Calibration confidence noise exceeds registered limit')
    if drift > .15: problems.append('Calibration measured-iteration drift exceeds registered limit')
    result = {'status': 'stable' if not problems else 'inconclusive', 'frozenBeforeComparisonAtUtc': timestamp(),
              'maximumRelativeConfidenceHalfWidth': noise, 'maximumMeasuredIterationDrift': drift,
              'requiredClearBenefit': max(.15, 2 * noise), 'problems': problems, 'execution': execution,
              'results': identity(run / 'calibration.json')}
    write(run / 'calibrated-rule.json', result)
    manifest['state'] = 'calibrated'
    manifest['calibration'] = identity(run / 'calibrated-rule.json')
    write(run / 'manifest.json', manifest)
    print(json.dumps(result), flush=True)


def measure(run):
    manifest = verify(run)
    if manifest['state'] != 'calibrated': raise ValueError('Comparison requires frozen calibration first')
    if sha(Path(manifest['calibration']['path'])) != manifest['calibration']['sha256']:
        raise ValueError('Calibrated selection rule changed')
    execution = jmh(manifest, run, 'comparison')
    verify(run)
    rows = read(run / 'comparison.json')
    verify_rows(rows, 'comparison')
    manifest['state'] = 'measured'
    manifest['measurement'] = execution
    manifest['measurementResults'] = identity(run / 'comparison.json')
    write(run / 'manifest.json', manifest)
    print(json.dumps({'state': 'measured', 'rows': len(rows), 'run': str(run)}), flush=True)


def report(run):
    manifest = verify(run)
    if manifest['state'] != 'measured': raise ValueError('Report requires completed comparison')
    calibration = read(run / 'calibrated-rule.json')
    rows = read(run / 'comparison.json')
    verify_rows(rows, 'comparison')
    groups = {}
    for row in rows:
        groups.setdefault((int(row['params']['count']), row['params']['distribution']), {})[row['benchmark'].rsplit('.', 1)[1]] = row
    summaries, failures = [], list(calibration['problems'])
    for (count, distribution), methods in sorted(groups.items()):
        scalar, vector = methods['scalar']['primaryMetric'], methods['vector']['primaryMetric']
        primary = count in (257, 4096)
        tiny = count in (1, 7)
        clear = vector['scoreConfidence'][1] <= scalar['scoreConfidence'][0] * (1 - calibration['requiredClearBenefit'])
        tiny_safe = vector['scoreConfidence'][1] <= scalar['scoreConfidence'][0] * 1.10
        adverse_regression = vector['scoreConfidence'][0] > scalar['scoreConfidence'][1] * 1.10
        allocation = {name: methods[name]['secondaryMetrics']['gc.alloc.rate.norm']['score'] for name in ('scalar', 'vector')}
        if any(not math.isfinite(value) for value in allocation.values()):
            raise ValueError('Allocation measurements are incomplete')
        if primary and not clear: failures.append(f'{count}/{distribution}: no registered clear primary benefit')
        if tiny and not tiny_safe: failures.append(f'{count}/{distribution}: tiny-case no-regression gate not proved')
        if adverse_regression: failures.append(f'{count}/{distribution}: separated regression exceeds 10%')
        # GC-profiler scaffolding may report fractional bytes; one byte/batch is
        # already too much for this allocation-free hot-kernel promotion gate.
        if max(allocation.values()) > 1: failures.append(f'{count}/{distribution}: hot allocation above one byte/batch')
        maximum_drift = max(iteration_drift(scalar), iteration_drift(vector))
        if maximum_drift > .15: failures.append(f'{count}/{distribution}: measured-iteration drift exceeds registered limit')
        summaries.append({'count': count, 'distribution': distribution, 'scalarNsPerBatch': scalar['score'],
            'vectorNsPerBatch': vector['score'], 'confidenceLevel': 0.999,
            'scalarConfidenceInterval': scalar['scoreConfidence'], 'vectorConfidenceInterval': vector['scoreConfidence'],
            'speedup': scalar['score'] / vector['score'], 'scalarNsPerPoint': scalar['score'] / count,
            'vectorNsPerPoint': vector['score'] / count, 'allocationBytesPerBatch': allocation,
            'clearPrimaryBenefit': clear if primary else None, 'tinyRegressionGate': tiny_safe if tiny else None,
            'separatedRegressionOverTenPercent': adverse_regression, 'maximumMeasuredIterationDrift': maximum_drift,
            'retainedArrayPayloadBytes': 48 * count + 96})
    result = {'schema': 1, 'experiment': 'X2', 'decision': 'retain_scalar_production',
              'kernelPromotionGate': 'passed' if not failures else 'not_proved', 'gateFailures': failures,
              'productionAdoption': False, 'parity': manifest['parity'], 'calibration': calibration,
              'results': summaries, 'maximumRetainedArrayPayloadBytes': 48 * 65536 + 96,
              'limits': ['One Windows x64 hybrid CPU; no cross-CPU claim', 'Warm reusable arrays only',
                         'Timed kernels exclude API admission, object allocation, inverse preparation and native execution',
                         'No current admitted production batch consumer or installed incubator qualification'],
              'finishedAtUtc': timestamp()}
    write(run / 'decision.json', result)
    manifest['state'] = 'reported'
    manifest['decision'] = identity(run / 'decision.json')
    write(run / 'manifest.json', manifest)
    print(json.dumps(result), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('phase', choices=('prepare', 'calibrate', 'measure', 'report'))
    parser.add_argument('--run-id', required=True)
    parser.add_argument('--core-jar', type=Path)
    args = parser.parse_args()
    if not args.run_id or any(c not in 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_' for c in args.run_id):
        parser.error('Use a simple fresh run identifier')
    run = HERE / 'runs' / args.run_id
    if args.phase == 'prepare':
        if args.core_jar is None: parser.error('prepare requires --core-jar')
        prepare(args, run)
    elif args.phase == 'calibrate': calibrate(run)
    elif args.phase == 'measure': measure(run)
    else: report(run)


if __name__ == '__main__': main()
