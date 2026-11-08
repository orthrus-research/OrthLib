"""Wrap the frozen measurement runner with before/after identity verification."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import subprocess
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def audit(run, phase):
    evidence = HERE / 'evidence' / run
    prepared = json.loads((evidence / 'prepare.json').read_text())
    jdk = Path(prepared['javaHome'])
    expected = {ROOT / path: digest for path, digest in prepared['sourceInputs'].items()}
    expected[ROOT / prepared['artifact']['path']] = prepared['artifact']['sha256']
    expected.update({Path(row['path']): row['sha256'] for row in prepared['dependencies']})
    expected[jdk / 'bin/java.exe'] = prepared['javaExecutableSha256']
    expected[jdk / 'bin/javac.exe'] = prepared['javacExecutableSha256']
    expected[jdk / 'release'] = prepared['jdkReleaseSha256']
    observed = {str(path): sha(path) for path in expected}
    drift = [str(path) for path, digest in expected.items() if observed[str(path)] != digest]
    runtime = {str(path): sha(path) for path in [jdk / 'lib/modules', jdk / 'bin/server/jvm.dll']}
    if phase == 'after':
        before = json.loads((evidence / 'identity-before.json').read_text())
        drift += [path for path, digest in runtime.items() if before['runtimeLibraries'][path] != digest]
    result = {'schema': 1, 'phase': phase, 'atUtc': datetime.now(timezone.utc).isoformat(),
              'auditScriptSha256': sha(Path(__file__)), 'expectedInputs': observed,
              'runtimeLibraries': runtime, 'drift': drift, 'passed': not drift}
    with (evidence / f'identity-{phase}.json').open('x', encoding='utf-8') as output:
        output.write(json.dumps(result, indent=2) + '\n')
    assert not drift, f'Identity changed: {drift}'


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--run', required=True)
    args = parser.parse_args()
    audit(args.run, 'before')
    result = subprocess.run([sys.executable, str(HERE / 'run.py'), 'measure', '--run', args.run,
                             '--quiet-window-granted'], cwd=ROOT)
    audit(args.run, 'after')
    raise SystemExit(result.returncode)
