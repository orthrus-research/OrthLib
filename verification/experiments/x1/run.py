"""Isolated Java 26 preview ownership experiment; no Gradle or Minecraft invocation."""
from __future__ import annotations
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(ROOT / 'verification'))
from platform_target import load_target, target_identity, verify_jdk

def sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()

def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--run-id', required=True)
    args = parser.parse_args()
    if not args.run_id or any(c not in 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_' for c in args.run_id):
        parser.error('Use a fresh simple run name')
    work = HERE / '.work' / args.run_id
    work.mkdir(parents=True, exist_ok=False)
    target = load_target(ROOT)
    jdk = verify_jdk(Path(target['java']['defaultHome']), target)
    executable = Path(jdk['home']) / 'bin'
    inputs = {p.name: sha(p) for p in sorted(HERE.glob('*.java'))} | {'run.py': sha(Path(__file__))}
    stable, preview = work / 'stable', work / 'preview'
    stable.mkdir(); preview.mkdir()
    environment = os.environ.copy()
    for key in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS'):
        environment.pop(key, None)
    commands = [
        [str(executable / 'javac.exe'), '--release', '26', '-Xlint:all', '-d', str(stable),
         str(HERE / 'PreparationFixture.java'), str(HERE / 'OrdinaryPreparation.java')],
        [str(executable / 'javac.exe'), '--enable-preview', '--release', '26', '-Xlint:all', '-cp', str(stable),
         '-d', str(preview), str(HERE / 'StructuredPreparation.java')],
    ]
    compilations = []
    for command in commands:
        run = subprocess.run(command, env=environment, capture_output=True, text=True, timeout=30)
        compilations.append({'argv': command, 'exitCode': run.returncode, 'stdout': run.stdout, 'stderr': run.stderr})
        if run.returncode:
            print(run.stderr)
            raise RuntimeError('Experiment compilation failed')
    classes = []
    for directory in (stable, preview):
        for path in sorted(directory.glob('*.class')):
            data = path.read_bytes()
            major, minor = int.from_bytes(data[6:8], 'big'), int.from_bytes(data[4:6], 'big')
            assert major == 70
            assert minor == (65535 if directory == preview else 0)
            classes.append({'path': path.relative_to(work).as_posix(), 'sha256': sha(path), 'major': major, 'minor': minor})
    cases = [(engine, scenario, True, repeat) for engine in ('ordinary', 'structured')
             for scenario in ('success', 'failure', 'failure-reverse', 'timeout', 'interrupt', 'late') for repeat in range(3)]
    cases += [('structured', 'late', False, repeat) for repeat in range(3)]
    cases += [('structured', 'close-interrupt', True, repeat) for repeat in range(3)]
    cases += [(engine, 'stubborn', True, 0) for engine in ('ordinary', 'structured')]
    results = []
    for engine, scenario, safe, repeat in cases:
        command = [str(executable / 'java.exe'), '--illegal-final-field-mutation=deny']
        if engine == 'structured': command += ['--enable-preview']
        command += ['-cp', os.pathsep.join(map(str, (stable, preview))),
                    'StructuredPreparation' if engine == 'structured' else 'OrdinaryPreparation', scenario]
        if not safe: command += ['naive']
        started = time.monotonic()
        process = subprocess.Popen(command, env=environment, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                   text=True, creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
        killed = False
        try:
            stdout, stderr = process.communicate(timeout=2 if scenario == 'stubborn' else 8)
        except subprocess.TimeoutExpired:
            killed = True
            process.kill()
            stdout, stderr = process.communicate(timeout=5)
        assert process.poll() is not None, 'Worker process was not reaped'
        result = {'engine': engine, 'scenario': scenario, 'safeEscrow': safe, 'repeat': repeat,
                  'pid': process.pid, 'argv': command, 'exitCode': process.returncode,
                  'watchdogTerminated': killed, 'reaped': True, 'wallSeconds': time.monotonic() - started,
                  'stdout': stdout, 'stderr': stderr}
        if scenario == 'stubborn':
            assert killed and 'JOIN_TimeoutException' in stdout, result
            if engine == 'structured': assert 'BEFORE_CLOSE' in stdout and 'AFTER_CLOSE' not in stdout, result
            else: assert 'HOST_CANCEL_SENT' in stdout and 'OPERATION_RETURNED' in stdout, result
        else:
            assert not killed and process.returncode == 0, result
            receipt = json.loads(next(line for line in stdout.splitlines() if line.startswith('{')))
            assert receipt['remainingWorkers'] == 0
            if safe: assert receipt['liveBeforeFixtureCleanup'] == 0
            else: assert receipt['liveBeforeFixtureCleanup'] == receipt['fixtureCleanup'] == 1
            if engine == 'structured' and scenario == 'late': assert receipt['lateSubtaskState'] == 'UNAVAILABLE'
            result['receipt'] = receipt
        results.append(result)
        print(json.dumps({'engine': engine, 'scenario': scenario, 'repeat': repeat, 'watchdog': killed}), flush=True)
    after = {p.name: sha(p) for p in sorted(HERE.glob('*.java'))} | {'run.py': sha(Path(__file__))}
    assert after == inputs, 'Experiment sources changed during execution'
    record = {'schema': 1, 'experiment': 'X1', 'runId': args.run_id, 'capturedAtUtc': datetime.now(timezone.utc).isoformat(),
              'platform': target_identity(ROOT, target), 'jdk': jdk, 'sources': inputs,
              'compilations': compilations, 'classfiles': classes, 'cases': results,
              'semanticOraclesPassed': True, 'performanceClaim': False,
              'decision': 'Do not promote structured concurrency into the current synchronous program service; retain host-owned preparation and explicit result escrow. Scope cancellation alone does not own late payloads, and close is unbounded for interruption-ignoring children.',
              'productionChanged': False, 'nativeQualified': False, 'fullPackQualified': False}
    destination = HERE / 'results' / (args.run_id + '.json')
    destination.parent.mkdir(exist_ok=True)
    with destination.open('x', encoding='utf-8') as stream: stream.write(json.dumps(record, indent=2) + '\n')
    print(json.dumps({'receipt': str(destination), 'cases': len(results), 'semanticOraclesPassed': True}))

if __name__ == '__main__': main()
