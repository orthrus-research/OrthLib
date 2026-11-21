"""Run the ray-admission consumers against exact standalone and embedded exports.

This launches only pinned Java 26 tools. Minecraft/native qualification remains
separate. Each run owns a fresh evidence directory in the frozen candidate.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
from urllib.parse import urlparse
from urllib.request import url2pathname
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'verification'))
from evidence_inputs import source_digest, source_inputs
from platform_target import load_target, resolve_jdk, validate_classfile, validate_runtime_properties

_EXE = '.exe' if os.name == 'nt' else ''  # the JDK's launchers carry .exe only on Windows

INJECTIONS = ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_AOT_VM_OPTIONS', 'CLASSPATH')
PROBES = {'geometry': 'GeometryConsumerProbe', 'ray': 'RayAdmissionProbe'}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def strict_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, 'Duplicate JSON key: ' + key)
        result[key] = value
    return result


def parse_json(text):
    def reject(value):
        raise ValueError('Nonfinite JSON: ' + value)
    return json.loads(text, object_pairs_hook=strict_object, parse_constant=reject)


def read(path):
    return parse_json(Path(path).read_text(encoding='utf-8'))


def describe(path):
    path = Path(path).resolve(strict=True)
    before = path.stat()
    data = path.read_bytes()
    after = path.stat()
    require((before.st_size, before.st_mtime_ns) == (after.st_size, after.st_mtime_ns),
            'Input changed while reading: ' + str(path))
    return {'path': str(path), 'bytes': len(data), 'sha256': hashlib.sha256(data).hexdigest()}


def verify(record):
    require(describe(record['path']) == {key: record[key] for key in ('path', 'bytes', 'sha256')},
            'Bound input changed: ' + record['path'])


def file_uri(value):
    parsed = urlparse(value)
    require(parsed.scheme == 'file' and not parsed.netloc and not parsed.query and not parsed.fragment,
            'Expected a local file code source')
    return Path(url2pathname(parsed.path)).resolve(strict=True)


def execute(stage, argv, directory, environment, commands, timeout=60):
    stdout_path = directory / (stage + '.stdout')
    stderr_path = directory / (stage + '.stderr')
    require(not stdout_path.exists() and not stderr_path.exists(), 'Command evidence already exists')
    record = {'stage': stage, 'argv': list(map(str, argv)), 'cwd': str(directory),
              'startedAtUtc': datetime.now(timezone.utc).isoformat()}
    commands.append(record)
    process = subprocess.Popen(record['argv'], cwd=directory, env=environment, stdin=subprocess.DEVNULL,
                               stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                               creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
    timed_out = False
    try:
        stdout, stderr = process.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        timed_out = True
        process.kill()
        stdout, stderr = process.communicate()
    stdout_path.write_bytes(stdout)
    stderr_path.write_bytes(stderr)
    record.update(exitCode=process.returncode, timedOut=timed_out,
                  finishedAtUtc=datetime.now(timezone.utc).isoformat(),
                  stdout=describe(stdout_path), stderr=describe(stderr_path))
    require(not timed_out and process.returncode == 0, 'Command failed or timed out: ' + stage)
    return stdout.decode('utf-8'), stderr.decode('utf-8')


def inspect_archive(path, target):
    with zipfile.ZipFile(path) as archive:
        require(len(archive.namelist()) == len(set(archive.namelist())), 'Duplicate archive entry')
        manifest = archive.read('META-INF/MANIFEST.MF').decode('utf-8')
        require(not re.search(r'^Class-Path\s*:', re.sub(r'\r?\n ', '', manifest), re.I | re.M),
                'Manifest classpath must be absent')
        classes = {name: archive.read(name) for name in archive.namelist() if name.endswith('.class')}
        require(bool(classes), 'Archive has no classes')
        for value in classes.values():
            validate_classfile(value, target)
        return classes


def validate_output(name, stdout, artifact, target):
    value = parse_json(stdout)
    if name == 'geometry':
        require(value == {'checks': 8, 'java': target['java']['runtimeVersion']}
                and type(value['checks']) is int, 'Geometry output inventory differs')
    else:
        expected = {'checks': 73, 'permutations': 24, 'directCrossings': 24, 'rejectedRays': 24,
                    'acceptedSubnormalDirections': 24, 'javaRuntimeVersion': target['java']['runtimeVersion'],
                    'nativeExecuted': False}
        require(set(value) == set(expected) | {'artifactCodeSource'}, 'Ray output fields differ')
        for key, wanted in expected.items():
            require(type(value[key]) is type(wanted) and value[key] == wanted, 'Ray output differs: ' + key)
        require(file_uri(value['artifactCodeSource']) == artifact, 'Ray loaded another artifact')
    return value


def inspect_loads(path, main, artifact, classes):
    entries = re.findall(r'\[class,load\]\s+(\S+)\s+source:\s*(.*)', path.read_text(encoding='utf-8'))
    loaded = {}
    for name, origin in entries:
        loaded.setdefault(name, set()).add(origin.strip())
    require(main in loaded and 'dev.orthlib.api.geometry.Segment3' in loaded,
            'Missing consumer or Segment3 class-load witness')
    forbidden = [name for name in loaded if name.startswith(('net.minecraft.', 'net.minecraftforge.',
        'com.cleanroommc.', 'org.lwjgl.', 'dev.orthlib.client.', 'dev.orthlib.minecraft.'))
        or name == 'dev.orthlib.OrthLib']
    require(not forbidden, 'Native or loader class loaded: ' + str(forbidden))
    geometry = sorted(name for name in loaded if name.startswith('dev.orthlib.api.geometry.'))
    for name in geometry:
        require({file_uri(value) for value in loaded[name]} == {artifact}, 'Geometry class source differs: ' + name)
    for name in loaded:
        if any(name == probe or name.startswith(probe + '$') for probe in PROBES.values()):
            require({file_uri(value) for value in loaded[name]} == {classes}, 'Consumer class source differs')
    return {**describe(path), 'loadedClassCount': len(loaded), 'artifactGeometryClasses': geometry,
            'noNativeClassesLoaded': True}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--candidate-build', type=Path, required=True)
    parser.add_argument('--run-id', required=True)
    args = parser.parse_args()
    require(re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_-]{0,79}', args.run_id), 'Use a bounded fresh run identifier')
    build_path = args.candidate_build.resolve(strict=True)
    build = read(build_path)
    candidate = Path(build['workingDirectory']).resolve(strict=True)
    require(build_path.is_relative_to(candidate), 'Build receipt is outside candidate')
    require(build.get('kind') == 'orthlib-build' and build.get('status') == 'passed'
            and build.get('buildExitCode') == 0 and build.get('sourceUnchanged') is True
            and build.get('testsBoundToBuild') is True and build.get('sourceAfter') == build.get('source')
            and build.get('forcedRerun') is True and build.get('buildCacheEnabled') is False
            and 'build' in build.get('tasks', []), 'Expected a fresh passed aggregate build')
    target = load_target(candidate)
    require(target == build['target'] == load_target(ROOT), 'Candidate and runner target differ')
    initial_source = source_inputs(candidate)
    require(initial_source == build['source']['files'] and source_digest(initial_source) == build['source']['digest'],
            'Candidate source differs from build')
    directory = candidate / 'evidence/ray-probes' / args.run_id
    directory.mkdir(parents=True, exist_ok=False)
    result = {'schema': 1, 'kind': 'orthlib-ray-admission-exported-regression', 'runId': args.run_id,
              'status': 'failed', 'candidateBuild': describe(build_path), 'target': target,
              'candidateSourceDigest': build['source']['digest'], 'startedAtUtc': datetime.now(timezone.utc).isoformat(),
              'sourceInputs': [], 'commands': [], 'lanes': {}, 'nativeExecuted': False,
              'productionSourceOutputDirectoriesOnClasspath': False, 'fullPackQualified': False}
    try:
        source_paths = [candidate / 'verification' / (main + '.java') for main in PROBES.values()]
        for path in source_paths:
            require(initial_source.get(path.relative_to(candidate).as_posix()) == describe(path)['sha256'],
                    'Consumer source is not bound to build')
        result['sourceInputs'] = [describe(path) for path in source_paths + [Path(__file__),
            ROOT / 'verification/evidence_inputs.py', ROOT / 'verification/platform_target.py',
            candidate / 'verification/platform.json']]
        artifacts = {}
        for role in ('core', 'runtime', 'development'):
            row = build['artifacts'][role]
            path = (candidate / row['path']).resolve(strict=True)
            require(path.is_relative_to(candidate) and row.get('fresh') is True and row.get('executed') is True,
                    'Artifact was not freshly built inside candidate')
            artifacts[role] = describe(path)
            require(artifacts[role]['sha256'] == row['sha256'] and artifacts[role]['bytes'] == row['bytes'],
                    'Artifact differs from build')
        result['candidateArtifact'] = artifacts['core']
        result['candidateArtifacts'] = artifacts
        core_classes = inspect_archive(Path(artifacts['core']['path']), target)
        development_classes = inspect_archive(Path(artifacts['development']['path']), target)
        inspect_archive(Path(artifacts['runtime']['path']), target)
        require(all(development_classes.get(name) == value for name, value in core_classes.items()),
                'Development embedded core classes differ from standalone export')
        result['identicalDevelopmentEmbeddedCoreClasses'] = len(core_classes)
        result['installedSrgByteEqualityClaimed'] = False
        result['mappingBoundary'] = ('Core and development embedded classes have identical bytes. '
            'The installable SRG artifact is remapped; its separately executed lane and '
            'per-mapping baseline delta establish its qualification.')
        jdk = Path(resolve_jdk(target)['home'])
        java, javac = jdk / f'bin/java{_EXE}', jdk / f'bin/javac{_EXE}'
        result['jdkExecutables'] = {'java': describe(java), 'javac': describe(javac)}
        require(result['jdkExecutables']['java']['sha256'] == build['jdk']['javaExecutableSha256']
                and result['jdkExecutables']['javac']['sha256'] == build['jdk']['javacExecutableSha256'],
                'JDK executable differs from build')
        environment = os.environ.copy()
        result['environmentRemoved'] = {key: key in environment for key in INJECTIONS}
        for key in INJECTIONS:
            environment.pop(key, None)
        environment['JAVA_HOME'] = str(jdk)
        environment['PATH'] = str(jdk / 'bin') + os.pathsep + environment.get('PATH', '')
        stdout, stderr = execute('jdk-properties', [java, '-XshowSettings:properties', '-version'],
                                 directory, environment, result['commands'], 30)
        properties = dict(re.findall(r'^\s*(java\.(?:version|runtime\.version|vendor))\s*=\s*(.*?)\s*$',
                                     stdout + stderr, re.M))
        validate_runtime_properties(properties, target)
        stdout, stderr = execute('javac-version', [javac, '-version'], directory, environment, result['commands'], 30)
        compiler = (stdout + stderr).strip()
        require(compiler == 'javac ' + properties['java.version'], 'Compiler version differs')
        result['jdk'] = {'home': str(jdk), 'properties': properties, 'compiler': compiler,
            'javaExecutableSha256': result['jdkExecutables']['java']['sha256'],
            'javacExecutableSha256': result['jdkExecutables']['javac']['sha256']}
        require(result['jdk'] == build['jdk'], 'Observed JDK differs from build')
        for role in ('core', 'runtime'):
            artifact_record = artifacts[role]
            lane_dir = directory / role
            lane_dir.mkdir()
            classes, empty = lane_dir / 'classes', lane_dir / 'empty-sourcepath'
            classes.mkdir()
            empty.mkdir()
            artifact = Path(artifact_record['path'])
            lane = {'artifact': artifact_record, 'commands': [], 'outputs': {}, 'classLoadLogs': []}
            result['lanes'][role] = lane
            argv = [javac, '--release', '26', '-encoding', 'UTF-8', '-proc:none', '-sourcepath', empty,
                    '-classpath', artifact, '-d', classes, *source_paths]
            stdout, stderr = execute('compile', argv, lane_dir, environment, lane['commands'])
            require(not stdout and not stderr, 'Unexpected compiler diagnostics')
            compiled = sorted(classes.rglob('*.class'))
            require(compiled, 'No compiled consumers')
            for path in compiled:
                require(re.fullmatch(r'(GeometryConsumerProbe|RayAdmissionProbe)(\$[^/]+)?\.class',
                                    path.relative_to(classes).as_posix()), 'Unexpected compiled class')
                validate_classfile(path.read_bytes(), target)
            lane['consumerClasses'] = [describe(path) for path in compiled]
            for name, main_class in PROBES.items():
                log = lane_dir / (name + '-class-load.log')
                argv = [java, '--illegal-final-field-mutation=deny',
                    '-Xlog:class+load=info:file=' + log.name + ':time,level,tags:filecount=0',
                    '-classpath', os.pathsep.join((str(classes), str(artifact))), main_class]
                stdout, stderr = execute(name, argv, lane_dir, environment, lane['commands'], 30)
                require(not stderr, 'Unexpected runtime diagnostics')
                lane['outputs'][name] = validate_output(name, stdout, artifact, target)
                lane['classLoadLogs'].append({'stage': name, **inspect_loads(log, main_class, artifact, classes)})
        for record in result['sourceInputs'] + list(artifacts.values()) + list(result['jdkExecutables'].values()) + [result['candidateBuild']]:
            verify(record)
        for lane in result['lanes'].values():
            for record in lane['consumerClasses']:
                verify(record)
        require(source_inputs(candidate) == initial_source, 'Candidate sources changed during execution')
        result['status'] = 'passed'
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError, zipfile.BadZipFile) as failure:
        result['error'] = type(failure).__name__ + ': ' + str(failure)
    result['finishedAtUtc'] = datetime.now(timezone.utc).isoformat()
    with (directory / 'receipt.json').open('x', encoding='utf-8') as output:
        json.dump(result, output, indent=2, allow_nan=False)
        output.write('\n')
    print(json.dumps({'status': result['status'], 'receipt': str(directory / 'receipt.json'),
                      'lanes': list(result['lanes']), 'error': result.get('error')}))
    return 0 if result['status'] == 'passed' else 1


if __name__ == '__main__':
    raise SystemExit(main())
