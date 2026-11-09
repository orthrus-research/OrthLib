"""Isolated X5 preparation/timing. The coordinator owns all JVM execution."""
from __future__ import annotations

import argparse
import ctypes
from datetime import datetime, timezone
import hashlib
import itertools
import json
import math
import os
from pathlib import Path
import platform
import random
import re
import shutil
import statistics
import subprocess
import sys
import time
from urllib.parse import urlparse
from urllib.request import url2pathname
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
sys.path.insert(0, str(ROOT / 'verification'))
from platform_target import resolve_jdk  # noqa: E402
PROFILE_PATH = HERE / 'profile.json'
INJECTIONS = ('JAVA_TOOL_OPTIONS', '_JAVA_OPTIONS', 'JDK_JAVA_OPTIONS', 'JDK_AOT_VM_OPTIONS', 'CLASSPATH')
MAIN = 'RuntimeStartupProbe'
ADMISSION_LOGGING = '-Xlog:aot=info,cds=info,aot+heap=info,class+load=info,class+path=info,gc=info'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def strict_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, 'Duplicate JSON key: ' + key)
        result[key] = value
    return result


def reject_constant(value):
    raise ValueError('Nonfinite JSON constant: ' + value)


def read_json(path):
    return json.loads(Path(path).read_text(encoding='utf-8'), object_pairs_hook=strict_object, parse_constant=reject_constant)


def write_json(path, value):
    with Path(path).open('x', encoding='utf-8', newline='\n') as output:
        json.dump(value, output, indent=2, allow_nan=False)
        output.write('\n')


def digest(data):
    return hashlib.sha256(data).hexdigest()


def bound_file(path):
    path = Path(path).resolve(strict=True)
    require(path.is_file(), 'Not a regular file: ' + str(path))
    before = path.stat()
    data = path.read_bytes()
    after = path.stat()
    require((before.st_size, before.st_mtime_ns) == (after.st_size, after.st_mtime_ns), 'File changed while hashing')
    return {'path': str(path), 'bytes': len(data), 'modifiedAtNs': after.st_mtime_ns, 'sha256': digest(data)}


def verify_bound(record):
    require(bound_file(record['path']) == record, 'Bound file changed: ' + record['path'])


def utc_now():
    return datetime.now(timezone.utc).isoformat()


def source_inventory():
    paths = [HERE / 'run.py', PROFILE_PATH, HERE / 'src/RuntimeStartupProbe.java',
             HERE / 'test_run.py', HERE / 'aot_conditions.md']
    return [bound_file(path) for path in paths]


def ensure_relative(root, name):
    path = (root / name).resolve(strict=True)
    require(path.is_relative_to(root.resolve()), 'Input escapes frozen candidate')
    return path


def validate_build(candidate, receipt_path, profile):
    candidate = Path(candidate).resolve(strict=True)
    require(candidate.parent == (ROOT / '.worktrees').resolve()
            and candidate.name in profile['allowedCandidates'], 'Select a registered frozen candidate')
    receipt_path = Path(receipt_path).resolve(strict=True)
    require(receipt_path.is_relative_to(candidate), 'Build receipt must belong to selected candidate')
    receipt = read_json(receipt_path)
    require(type(receipt.get('schema')) is int and receipt['schema'] == 1
            and receipt.get('kind') == 'orthlib-build' and receipt.get('status') == 'passed'
            and type(receipt.get('buildExitCode')) is int and receipt['buildExitCode'] == 0 and receipt.get('sourceUnchanged') is True
            and receipt.get('testsBoundToBuild') is True and receipt.get('errors') == []
            and receipt.get('forcedRerun') is True and receipt.get('buildCacheEnabled') is False,
            'Build receipt is not a fresh passed aggregate qualification')
    require(isinstance(receipt.get('tasks'), list) and all(type(task) is str for task in receipt['tasks'])
            and 'build' in receipt['tasks'], 'Aggregate build missing')
    require(Path(receipt['workingDirectory']).resolve() == candidate, 'Build working directory differs')
    target_path = candidate / 'verification/platform.json'
    target = read_json(target_path)
    require(target == receipt['target'] and target == read_json(ROOT / 'verification/platform.json'), 'Target differs')
    require(target['java']['runtimeVersion'] == profile['runtimeVersion'], 'Registered JDK changed')
    files = receipt['source']['files']
    require(receipt['sourceAfter'] == receipt['source'], 'Build source snapshots differ')
    require(digest(json.dumps(files, sort_keys=True, separators=(',', ':')).encode()) == receipt['source']['digest'],
            'Build source digest differs')
    names = sorted(set(subprocess.check_output(['git', '-C', str(candidate), 'ls-files', '--cached', '--others',
                                               '--exclude-standard'], text=True).splitlines()))
    current = {name: bound_file(ensure_relative(candidate, name))['sha256'] for name in names
               if not name.startswith(('docs/', 'evidence/')) and '__pycache__' not in name.split('/')
               and (candidate / name).is_file()}
    require(current == files, 'Frozen source inventory changed or contains unbound files')
    core_row = receipt['artifacts']['core']
    core = ensure_relative(candidate, core_row['path'])
    require(core_row.get('fresh') is True and core_row.get('executed') is True
            and bound_file(core)['sha256'] == core_row['sha256'] == profile['coreSha256']
            and core.stat().st_size == core_row['bytes'], 'Frozen core artifact differs')
    probes = [candidate / 'verification' / name for name in ('GeometryConsumerProbe.java', 'MeshConsumerProbe.java')]
    for path in probes:
        require(files.get(path.relative_to(candidate).as_posix()) == bound_file(path)['sha256'], 'Probe is not source-bound')
    return candidate, receipt, core, target, probes


def inspect_jar(path, core=False):
    require(Path(path).suffix == '.jar' and Path(path).is_file(), 'Runtime entries must be JAR files')
    with zipfile.ZipFile(path) as archive:
        names = archive.namelist()
        require(len(names) == len(set(names)), 'Duplicate JAR entries')
        manifest = archive.read('META-INF/MANIFEST.MF').decode('utf-8') if 'META-INF/MANIFEST.MF' in names else ''
        unfolded = re.sub(r'\r?\n ', '', manifest)
        require(not re.search(r'^Class-Path\s*:', unfolded, re.I | re.M), 'Manifest classpath is not admitted')
        classes = {name: archive.read(name) for name in names if name.endswith('.class')}
        require(classes, 'Empty class inventory')
        for name, data in classes.items():
            require(len(data) >= 10 and data[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x46',
                    'Expected ordinary Java 26 class: ' + name)
            if core:
                require(name.startswith('dev/orthlib/'), 'Foreign class in core')
                require(not any(token in data for token in
                                (b'net/minecraft/', b'net/minecraftforge/', b'org/lwjgl/', b'com/cleanroommc/')),
                        'Native dependency in core')
            else:
                require(re.fullmatch(r'(RuntimeStartupProbe|GeometryConsumerProbe|MeshConsumerProbe)(\$[^/]+)?\.class', name),
                        'Unexpected consumer class: ' + name)
        return {name: digest(data) for name, data in sorted(classes.items())}


def file_uri_matches(value, expected):
    if not isinstance(value, str):
        return False
    parsed = urlparse(value)
    return (parsed.scheme == 'file' and not parsed.netloc and not parsed.query and not parsed.fragment
            and Path(url2pathname(parsed.path)).resolve() == Path(expected).resolve())


def parse_probe_output(stdout, core, consumer, target):
    profile = read_json(PROFILE_PATH)
    if isinstance(stdout, bytes):
        stdout = stdout.decode('utf-8', errors='strict')
    lines = stdout.splitlines()
    require(len(lines) == 3, 'Expected exactly two consumer outputs and one condition output')
    geometry, mesh, conditions = [json.loads(line, object_pairs_hook=strict_object, parse_constant=reject_constant) for line in lines]
    require(all(isinstance(value, dict) for value in (geometry, mesh, conditions)), 'Expected JSON objects')
    require(geometry == {'checks': 8, 'java': target['java']['runtimeVersion']}
            and type(geometry['checks']) is int, 'Geometry inventory/runtime differs')
    require(set(mesh) == {'checks', 'javaRuntimeVersion', 'artifactCodeSource', 'nativeExecuted'}
            and mesh['checks'] == profile['meshChecks']
            and mesh['javaRuntimeVersion'] == target['java']['runtimeVersion']
            and mesh['nativeExecuted'] is False and file_uri_matches(mesh['artifactCodeSource'], core),
            'Mesh inventory/runtime/artifact differs')
    expected = {'kind': 'x5-runtime-conditions', 'javaRuntimeVersion': target['java']['runtimeVersion'],
                'collectors': profile['expectedCollectors'], 'activeJfrRecordings': 0,
                'vmOptions': profile['expectedVmOptions'],
                'availableProcessors': 2, 'maxHeapBytes': 268435456, 'nativeExecuted': False}
    require(set(conditions) == set(expected) | {'geometryCodeSource', 'meshCodeSource', 'consumerCodeSource'},
            'Runtime condition fields differ')
    require(all(conditions[key] == value and type(conditions[key]) is type(value) for key, value in expected.items()),
            'Runtime conditions differ')
    require(file_uri_matches(conditions['geometryCodeSource'], core)
            and file_uri_matches(conditions['meshCodeSource'], core)
            and file_uri_matches(conditions['consumerCodeSource'], consumer), 'Runtime code source differs')
    return {'geometry': geometry, 'mesh': mesh, 'conditions': conditions}


def validate_admission(text, arm, cache, profile):
    messages = []
    for line in text.splitlines():
        match = re.match(r'^(?:\[[^\]\r\n]+\])+\s?(.*)$', line)
        messages.append(match.group(1) if match else line)
    def shared(name):
        return any(re.fullmatch(re.escape(name) + r' source: shared objects file(?: \([^\r\n]*\))?', message)
                   for message in messages)
    require(shared('java.lang.Object'), 'Default/shared class witness absent')
    normalized = [message.replace('\\', '/') for message in messages]
    if arm == 'baseline':
        require('Opened shared archive file ' + profile['defaultArchive'] + '.' in normalized,
                'Selected JDK default archive was not opened')
        return {'archive': profile['defaultArchive'], 'kind': 'jdk-default-cds',
                'aotLinkingMessages': [message for message in messages if message.startswith('Using AOT-linked classes:')]}
    require(arm in ('mapped', 'streamed') and cache is not None, 'Unknown admission arm')
    require('Opened AOT cache ' + str(Path(cache).resolve()).replace('\\', '/') + '.' in normalized,
            'Selected custom cache was not opened')
    require('initial full module graph: enabled' in messages, 'Full module graph was not admitted')
    require('Using AOT-linked classes: true (static archive: has aot-linked classes)' in messages,
            'AOT-linked classes were not admitted')
    for name in profile['cachedClassWitnesses']:
        require(shared(name), 'Missing cached class witness: ' + name)
    mapped = any(message.startswith('Heap data mapped at ') for message in messages)
    streamed = any(message.startswith('Max bootstrapping memory: ') for message in messages)
    if arm == 'mapped':
        require(mapped and not streamed, 'Mapped format not proved')
    else:
        require(streamed and not mapped, 'Streamed format not proved')
    return {'archive': str(Path(cache).resolve()), 'kind': 'trained-' + arm,
            'aotLinkingMessages': [message for message in messages if message.startswith('Using AOT-linked classes:')],
            'sharedClassWitnesses': profile['cachedClassWitnesses']}


def logged_probe_output(stdout):
    """Only untimed VM diagnostic phases permit interleaved unified-log records."""
    return b'\n'.join(line for line in stdout.splitlines() if line.startswith(b'{')) + b'\n'


def validate_negative(text, case):
    require(not any(line.startswith('{') for line in text.splitlines()), 'Invalid cache executed the workload')
    if case == 'missing':
        require('Specified AOT cache not found (' in text, 'Missing cache was not the failure cause')
    elif case == 'corrupt':
        require('The AOT cache has a bad magic number:' in text, 'Corrupt cache was not the failure cause')
    elif case == 'changed-jar':
        require('This file is not the one used while building the AOT cache:' in text
                and 'size has changed' in text, 'Changed JAR was not the failure cause')
    else:
        raise ValueError('Unknown negative case')


def validate_training(text, configuration):
    require(type(configuration['bytes']) is int and configuration['bytes'] > 0, 'Empty training configuration')
    expected = ' AOTConfiguration recorded: ' + configuration['path'].replace('\\', '/')
    require(expected in text.replace('\\', '/').splitlines(), 'Training completion did not name the selected configuration')


def validate_assembly(text, cache):
    require(type(cache['bytes']) is int and cache['bytes'] > 0, 'Empty assembled cache')
    expected = 'AOTCache creation is complete: ' + cache['path'].replace('\\', '/') + ' ' + str(cache['bytes']) + ' bytes'
    require(expected in text.replace('\\', '/').splitlines(), 'Assembly cache path or byte length differs')


def train_and_assemble(prepared, directory, stem, environment, core, consumer):
    profile = prepared['profile']
    configuration = consumer.parent / (stem + '.aotconf')
    classpath = os.pathsep.join(map(str, (consumer, core)))
    staged = [bound_file(core), bound_file(consumer)]
    training, stdout, stderr = execute([prepared['java'], *profile['runtimeFlags'], '-XX:AOTMode=record',
                                  '-XX:AOTConfiguration=' + str(configuration), '-cp', classpath, MAIN],
                                 directory, stem + '-training', environment, profile['processTimeoutSeconds'])
    oracle = parse_probe_output(logged_probe_output(stdout), core, consumer, prepared['target'])
    result = {'configuration': bound_file(configuration), 'commands': [training], 'caches': {}, 'oracle': oracle,
              'classpath': classpath}
    validate_training((stdout + stderr).decode('utf-8'), result['configuration'])
    for record in staged:
        verify_bound(record)
    for arm in ('mapped', 'streamed'):
        for record in [*staged, result['configuration']]:
            verify_bound(record)
        cache = consumer.parent / (stem + '-' + arm + '.aot')
        assembly, stdout, stderr = execute([prepared['java'], *profile['runtimeFlags'],
            '-XX:+UnlockDiagnosticVMOptions', '-XX:' + ('+' if arm == 'streamed' else '-') + 'AOTStreamableObjects',
            '-XX:AOTMode=create', '-XX:AOTConfiguration=' + str(configuration), '-XX:AOTCache=' + str(cache),
            '-cp', classpath], directory, stem + '-assemble-' + arm, environment, profile['assemblyTimeoutSeconds'])
        cache_record = bound_file(cache)
        validate_assembly((stdout + stderr).decode('utf-8'), cache_record)
        for record in [*staged, result['configuration']]:
            verify_bound(record)
        result['commands'].append(assembly)
        result['caches'][arm] = cache_record
    return result


def clean_environment(jdk):
    environment = os.environ.copy()
    removed = {key: {'present': key in environment, 'valueSha256': digest(environment[key].encode()) if key in environment else None}
               for key in INJECTIONS}
    for key in INJECTIONS:
        environment.pop(key, None)
    environment['JAVA_HOME'] = str(jdk)
    environment['PATH'] = str(jdk / 'bin') + os.pathsep + environment.get('PATH', '')
    return environment, removed


def process_resources(process):
    require(os.name == 'nt', 'Registered resource measurement requires Windows')
    from ctypes import wintypes
    class Counters(ctypes.Structure):
        _fields_ = [('cb', wintypes.DWORD), ('PageFaultCount', wintypes.DWORD)] + [
            (name, ctypes.c_size_t) for name in ('PeakWorkingSetSize', 'WorkingSetSize', 'QuotaPeakPagedPoolUsage',
            'QuotaPagedPoolUsage', 'QuotaPeakNonPagedPoolUsage', 'QuotaNonPagedPoolUsage', 'PagefileUsage', 'PeakPagefileUsage')]
    kernel = ctypes.WinDLL('kernel32', use_last_error=True)
    psapi = ctypes.WinDLL('psapi', use_last_error=True)
    get_times = kernel.GetProcessTimes
    get_times.argtypes = [wintypes.HANDLE] + [ctypes.POINTER(wintypes.FILETIME)] * 4
    get_times.restype = wintypes.BOOL
    get_memory = psapi.GetProcessMemoryInfo
    get_memory.argtypes = [wintypes.HANDLE, ctypes.POINTER(Counters), wintypes.DWORD]
    get_memory.restype = wintypes.BOOL
    created, exited, kernel_time, user_time = (wintypes.FILETIME() for _ in range(4))
    counters = Counters()
    counters.cb = ctypes.sizeof(counters)
    handle = wintypes.HANDLE(int(process._handle))
    require(get_times(handle, ctypes.byref(created), ctypes.byref(exited), ctypes.byref(kernel_time), ctypes.byref(user_time)),
            'Windows process CPU query failed')
    require(get_memory(handle, ctypes.byref(counters), counters.cb), 'Windows peak working-set query failed')
    ticks = sum((value.dwHighDateTime << 32) | value.dwLowDateTime for value in (kernel_time, user_time))
    return {'cpuMs': ticks / 10000.0, 'peakWorkingSetBytes': counters.PeakWorkingSetSize}


def execute(argv, directory, stem, environment, timeout, expected_success=True, resources=False):
    stdout_path, stderr_path = directory / (stem + '.stdout'), directory / (stem + '.stderr')
    require(not stdout_path.exists() and not stderr_path.exists(), 'Command evidence already exists')
    started = utc_now()
    start = time.perf_counter_ns()
    process = subprocess.Popen([str(value) for value in argv], cwd=directory, env=environment,
                               stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                               creationflags=subprocess.CREATE_NO_WINDOW if os.name == 'nt' else 0)
    timed_out = False
    try:
        stdout, stderr = process.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        timed_out = True
        process.kill()
        stdout, stderr = process.communicate()
    elapsed_ms = (time.perf_counter_ns() - start) / 1_000_000
    stdout_path.write_bytes(stdout)
    stderr_path.write_bytes(stderr)
    metrics, metrics_error = {}, None
    if resources and not timed_out:
        try:
            metrics = process_resources(process)
        except Exception as failure:
            metrics_error = str(failure)
    record = {'argv': [str(value) for value in argv], 'cwd': str(directory), 'startedAtUtc': started,
              'finishedAtUtc': utc_now(), 'exitCode': process.returncode, 'timedOut': timed_out,
              'elapsedMs': elapsed_ms, **metrics, 'resourceError': metrics_error,
              'stdout': bound_file(stdout_path), 'stderr': bound_file(stderr_path)}
    write_json(directory / (stem + '.command.json'), record)
    require(not timed_out, 'Command exceeded the registered watchdog: ' + stem)
    require((process.returncode == 0) == expected_success, 'Unexpected command exit: ' + stem)
    require(metrics_error is None, 'Resource observation failed: ' + str(metrics_error))
    return record, stdout, stderr


def jdk_inventory(jdk):
    paths = [jdk / name for name in ('release', 'bin/java.exe', 'bin/javac.exe', 'bin/server/jvm.dll', 'lib/modules')]
    paths += sorted((jdk / 'bin/server').glob('*.jsa'))
    paths += sorted((jdk / 'lib/jfr').glob('*.jfc'))
    paths += sorted((jdk / 'bin').glob('*.dll'))
    return [bound_file(path) for path in paths]


def host_identity():
    return {'platform': platform.platform(), 'machine': platform.machine(), 'processor': platform.processor(),
            'processorIdentifier': os.environ.get('PROCESSOR_IDENTIFIER'), 'logicalProcessors': os.cpu_count()}


def runtime_command(prepared, arm, *, diagnostics=False, cache_override=None, classpath_override=None):
    require(arm in ('baseline', 'mapped', 'streamed'), 'Unknown runtime arm')
    flags = prepared['profile']['runtimeFlags'][:]
    if arm != 'baseline':
        flags += ['-XX:AOTMode=on', '-XX:AOTCache=' + str(cache_override or prepared['caches'][arm]['path'])]
    if diagnostics:
        flags.append(ADMISSION_LOGGING)
    return [prepared['java'], *flags, '-cp', classpath_override or prepared['classpath'], MAIN]


def make_schedule(profile):
    require(profile['arms'] == ['baseline', 'mapped', 'streamed'], 'Registered arm names/order changed')
    permutations = list(itertools.permutations(profile['arms']))
    require(type(profile['blocks']) is int and profile['blocks'] == 30 and len(permutations) == 6,
            'Registered schedule dimensions changed')
    schedule = permutations * 5
    random.Random(profile['scheduleSeed']).shuffle(schedule)
    return [list(block) for block in schedule]


def quantile(values, probability):
    ordered = sorted(values)
    position = (len(ordered) - 1) * probability
    lower = math.floor(position)
    return ordered[lower] + (ordered[math.ceil(position)] - ordered[lower]) * (position - lower)


def bootstrap_median(values, profile, offset=0):
    generator = random.Random(profile['bootstrapSeed'] + offset)
    draws = [statistics.median(generator.choices(values, k=len(values))) for _ in range(profile['bootstrapReplicates'])]
    tail = (1 - profile['confidence']) / 2
    return [quantile(draws, tail), quantile(draws, 1 - tail)]


def analyze_samples(samples, profile):
    schedule = make_schedule(profile)
    require(len(samples) == len(schedule) * 3, 'Incomplete measurement campaign')
    by_arm = {arm: [] for arm in profile['arms']}
    for index, row in enumerate(samples):
        block, order = divmod(index, 3)
        require(row.get('block') == block and type(row['block']) is int and row.get('order') == order
                and type(row['order']) is int and row.get('arm') == schedule[block][order], 'Sample order differs')
        require(row.get('valid') is True, 'Invalid sample cannot be omitted')
        for key in ('elapsedMs', 'cpuMs', 'peakWorkingSetBytes'):
            require(type(row.get(key)) in (int, float) and math.isfinite(row[key]) and row[key] > 0, 'Invalid metric: ' + key)
        by_arm[row['arm']].append(row)
    baseline = [row['elapsedMs'] for row in by_arm['baseline']]
    interval = bootstrap_median(baseline, profile)
    midpoint = statistics.median(baseline)
    width = (interval[1] - interval[0]) / (2 * midpoint)
    first, last = statistics.median(baseline[:10]), statistics.median(baseline[-10:])
    drift = abs(last - first) / first
    stable = width <= profile['maximumBaselineRelativeCiHalfWidth'] and drift <= profile['maximumBaselineFirstLastThirdDrift']
    comparisons = {}
    for offset, (reference, candidate) in enumerate((('baseline', 'mapped'), ('baseline', 'streamed'), ('mapped', 'streamed')), 1):
        before, after = by_arm[reference], by_arm[candidate]
        relative = [(a['elapsedMs'] - b['elapsedMs']) / a['elapsedMs'] for a, b in zip(before, after)]
        absolute = [a['elapsedMs'] - b['elapsedMs'] for a, b in zip(before, after)]
        ci = bootstrap_median(relative, profile, offset)
        cpu_ratio = statistics.median([b['cpuMs'] / a['cpuMs'] for a, b in zip(before, after)])
        memory_ratio = statistics.median([b['peakWorkingSetBytes'] / a['peakWorkingSetBytes'] for a, b in zip(before, after)])
        sufficient = (statistics.median(relative) >= profile['minimumMedianImprovementFraction']
                      and statistics.median(absolute) >= profile['minimumMedianImprovementMs'] and ci[0] > 0
                      and cpu_ratio <= 1 + profile['maximumMedianProcessCpuRegression']
                      and memory_ratio <= 1 + profile['maximumMedianPeakWorkingSetRegression'])
        comparisons[candidate + 'Vs' + reference.title()] = {
            'medianImprovementFraction': statistics.median(relative), 'medianImprovementMs': statistics.median(absolute),
            'pairedMedianImprovementCi95': ci, 'medianCpuRatio': cpu_ratio, 'medianPeakWorkingSetRatio': memory_ratio,
            'decision': 'timing-inconclusive-baseline' if not stable else
                        'local-workload-benefit' if sufficient else 'registered-benefit-not-demonstrated'}
    return {'baseline': {'medianMs': midpoint, 'medianCi95Ms': interval, 'relativeCiHalfWidth': width,
                         'firstLastThirdDrift': drift, 'stable': stable},
            'arms': {arm: {key: statistics.median([row[key] for row in rows])
                           for key in ('elapsedMs', 'cpuMs', 'peakWorkingSetBytes')} for arm, rows in by_arm.items()},
            'comparisons': comparisons, 'nativeQualified': False, 'jep522Attribution': False,
            'crossCollectorTested': False, 'consumerFlagsImposed': False}


def verify_prepared(prepared, full=False):
    require(prepared['profile'] == read_json(PROFILE_PATH), 'Registered profile changed')
    require(prepared['sourceInputs'] == source_inventory(), 'Experiment source changed')
    require(prepared['target'] == read_json(ROOT / 'verification/platform.json'), 'Prepared target differs')
    require(prepared['host'] == host_identity(), 'Measurement host changed')
    require(prepared['schedule'] == make_schedule(prepared['profile']), 'Prepared order differs')
    jdk = Path(prepared['java']).resolve().parents[1]  # the prepared run's JDK; jdkInputs binds its bytes
    require(Path(prepared['java']).resolve() == jdk / 'bin/java.exe', 'Prepared executable differs')
    require(prepared['jdkInputs'] == jdk_inventory(jdk), 'Prepared JDK inventory differs')
    build = HERE / 'evidence' / prepared['run'] / 'build'
    consumer, core = build / 'x5-consumers.jar', build / 'orthlib-core.jar'
    require(Path(prepared['consumer']['path']) == consumer and Path(prepared['core']['path']) == core,
            'Staged artifact paths differ')
    require(prepared['core']['sha256'] == prepared['profile']['coreSha256'], 'Staged core identity differs')
    require(prepared['classpath'] == os.pathsep.join(map(str, (consumer, core))), 'Ordered JAR-only classpath differs')
    require(set(prepared['caches']) == {'mapped', 'streamed'} and all(
            Path(prepared['caches'][arm]['path']) == build / ('positive-' + arm + '.aot') for arm in prepared['caches']),
            'Selected cache paths differ')
    require(Path(prepared['configuration']['path']) == build / 'positive.aotconf', 'Training configuration path differs')
    records = (prepared['frozenInputs'] + prepared['jdkInputs']
               + [prepared['consumer'], prepared['core'], prepared['configuration'], prepared['registeredDocument']]
               + list(prepared['caches'].values()))
    for record in records:
        verify_bound(record)
    if full:
        candidate, _, exported_core, target, probes = validate_build(
            prepared['candidate'], prepared['buildReceipt']['path'], prepared['profile'])
        expected = [bound_file(path) for path in [prepared['buildReceipt']['path'], exported_core,
                    candidate / 'verification/platform.json', *probes]]
        require(prepared['frozenInputs'] == expected and prepared['target'] == target, 'Frozen build binding differs')
        require(prepared['consumerClasses'] == inspect_jar(consumer) and prepared['coreClasses'] == inspect_jar(core, core=True),
                'Staged class inventory differs')


def prepare(args):
    profile = read_json(PROFILE_PATH)
    candidate, receipt, exported_core, target, probes = validate_build(args.candidate, args.build_receipt, profile)
    directory = HERE / 'evidence' / args.run
    directory.mkdir(parents=True, exist_ok=False)
    build = directory / 'build'
    build.mkdir()
    registered_document = directory / 'registered-document.md'
    shutil.copyfile(ROOT / 'docs/experiments/x5-runtime-startup.md', registered_document)
    classes, sources, empty = (build / name for name in ('classes', 'sources', 'empty-sourcepath'))
    for folder in (classes, sources, empty):
        folder.mkdir()
    core = build / 'orthlib-core.jar'
    shutil.copyfile(exported_core, core)
    core_classes = inspect_jar(core, core=True)
    require({'dev/orthlib/api/geometry/Point3.class', 'dev/orthlib/api/mesh/MeshDefinition.class'} <= core_classes.keys(),
            'Required exported classes missing')
    for probe in probes:
        shutil.copyfile(probe, sources / probe.name)
    shutil.copyfile(HERE / 'src/RuntimeStartupProbe.java', sources / 'RuntimeStartupProbe.java')
    jdk = Path(resolve_jdk(target)['home'])
    jdk_inputs = jdk_inventory(jdk)
    require(bound_file(jdk / 'bin/java.exe')['sha256'] == receipt['jdk']['javaExecutableSha256']
            and bound_file(jdk / 'bin/javac.exe')['sha256'] == receipt['jdk']['javacExecutableSha256'], 'JDK differs from build')
    environment, removed = clean_environment(jdk)
    prepared = {'schema': 1, 'status': 'preparing', 'run': args.run, 'candidate': str(candidate), 'profile': profile,
                'target': target, 'buildReceipt': bound_file(args.build_receipt), 'sourceInputs': source_inventory(),
                'frozenInputs': [bound_file(path) for path in [args.build_receipt, exported_core, candidate / 'verification/platform.json', *probes]],
                'jdkInputs': jdk_inputs, 'java': str(jdk / 'bin/java.exe'), 'environmentRemoved': removed,
                'host': host_identity(),
                'core': bound_file(core), 'coreClasses': core_classes, 'commands': [], 'caches': {},
                'registeredDocument': bound_file(registered_document),
                'schedule': make_schedule(profile), 'startedAtUtc': utc_now()}
    try:
        version, _, version_stderr = execute([prepared['java'], '-version'], directory, 'java-version', environment, 30)
        require(profile['runtimeVersion'] in version_stderr.decode() and 'Temurin' in version_stderr.decode(), 'Wrong exact Java runtime')
        prepared['commands'].append(version)
        compile_record, _, _ = execute([jdk / 'bin/javac.exe', '--release', '26', '-encoding', 'UTF-8', '-proc:none',
                                        '-sourcepath', empty, '-classpath', core, '-d', classes, *sorted(sources.glob('*.java'))],
                                       directory, 'compile', environment, 60)
        prepared['commands'].append(compile_record)
        consumer = build / 'x5-consumers.jar'
        with zipfile.ZipFile(consumer, 'x', compression=zipfile.ZIP_DEFLATED) as archive:
            archive.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\n\r\n')
            for path in sorted(classes.rglob('*.class')):
                archive.writestr(zipfile.ZipInfo(path.relative_to(classes).as_posix(), (2026, 11, 6, 0, 0, 0)), path.read_bytes())
        prepared['consumerClasses'] = inspect_jar(consumer)
        prepared['consumer'] = bound_file(consumer)
        prepared['classpath'] = os.pathsep.join(map(str, (consumer, core)))
        baseline, output, stderr = execute(runtime_command(prepared, 'baseline'), directory, 'baseline-oracle',
                                            environment, profile['processTimeoutSeconds'])
        prepared['oracle'] = parse_probe_output(output, core, consumer, target)
        prepared['outputSha256'] = digest(output)
        require(not stderr, 'Unexpected ordinary baseline diagnostics')
        prepared['commands'].append(baseline)
        positive = train_and_assemble(prepared, directory, 'positive', environment, core, consumer)
        require(positive['oracle'] == prepared['oracle'], 'Training workload differs from ordinary baseline')
        prepared['configuration'], prepared['caches'] = positive['configuration'], positive['caches']
        prepared['commands'].extend(positive['commands'])
        prepared['admissions'] = {}
        for arm in profile['arms']:
            record, stdout, stderr = execute(runtime_command(prepared, arm, diagnostics=True), directory,
                                             'admission-' + arm, environment, profile['processTimeoutSeconds'])
            combined = (stdout + stderr).decode('utf-8')
            probe_lines = logged_probe_output(stdout)
            require(parse_probe_output(probe_lines, core, consumer, target) == prepared['oracle'], 'Admission output changed')
            prepared['admissions'][arm] = validate_admission(combined, arm, prepared['caches'].get(arm, {}).get('path'), profile)
            prepared['commands'].append(record)
        # Admit a separate trained fixture before changing its JAR in place.
        negative_directory = build / 'negative-fixture'
        negative_directory.mkdir()
        changed, negative_core = negative_directory / consumer.name, negative_directory / core.name
        shutil.copyfile(consumer, changed)
        shutil.copyfile(core, negative_core)
        negative = train_and_assemble(prepared, directory, 'negative-fixture', environment, negative_core, changed)
        negative['consumerBefore'] = bound_file(changed)
        negative['core'] = bound_file(negative_core)
        for arm in ('mapped', 'streamed'):
            record, stdout, stderr = execute(runtime_command(prepared, arm, diagnostics=True,
                cache_override=negative['caches'][arm]['path'], classpath_override=negative['classpath']),
                directory, 'negative-fixture-admit-' + arm, environment, profile['processTimeoutSeconds'])
            require(parse_probe_output(logged_probe_output(stdout), negative_core, changed, target) == negative['oracle'],
                    'Negative fixture was not valid before modification')
            validate_admission((stdout + stderr).decode('utf-8'), arm, negative['caches'][arm]['path'], profile)
            negative['commands'].append(record)
        with zipfile.ZipFile(changed, 'a') as archive:
            archive.writestr('x5-invalidated.txt', 'deliberately changed artifact, same ordered classpath\n')
        negative['consumerAfter'] = bound_file(changed)
        require(negative['consumerBefore']['bytes'] != negative['consumerAfter']['bytes'], 'Negative JAR length did not change')
        inspect_jar(changed)
        prepared['negativeFixture'] = negative
        prepared['negativeTests'] = []
        for arm in ('mapped', 'streamed'):
            corrupt = build / ('corrupt-' + arm + '.aot')
            with Path(prepared['caches'][arm]['path']).open('rb') as source, corrupt.open('xb') as output:
                output.write(b'X5!!')
                source.read(4)
                shutil.copyfileobj(source, output)
            for name in ('missing', 'corrupt', 'changed-jar'):
                argv = runtime_command(prepared, arm, diagnostics=True,
                    cache_override=(build / 'absent.aot' if name == 'missing' else corrupt if name == 'corrupt'
                                    else negative['caches'][arm]['path']),
                    classpath_override=negative['classpath'] if name == 'changed-jar' else None)
                record, stdout, stderr = execute(argv, directory, 'negative-' + arm + '-' + name, environment,
                                                 profile['processTimeoutSeconds'], expected_success=False)
                combined = (stdout + stderr).decode('utf-8', errors='replace')
                validate_negative(combined, name)
                prepared['negativeTests'].append({'arm': arm, 'case': name, 'command': record})
        prepared['status'] = 'prepared'
        verify_prepared(prepared, full=True)
        write_json(directory / 'prepare.json', prepared)
        print(json.dumps({'prepared': args.run, 'directory': str(directory), 'timingLaunched': False, 'nativeQualified': False}))
    except Exception as failure:
        prepared['status'] = 'failed-preparation'
        prepared['error'] = str(failure)
        write_json(directory / 'failed-prepare.json', prepared)
        raise


def measure(args):
    require(args.quiet_window_granted, 'Coordinator quiet-window grant is required')
    directory = HERE / 'evidence' / args.run
    prepared = read_json(directory / 'prepare.json')
    require(prepared['status'] == 'prepared', 'Preparation did not pass')
    verify_prepared(prepared, full=True)
    measurement = directory / 'measurement'
    measurement.mkdir(exist_ok=False)
    environment, removed = clean_environment(Path(prepared['java']).parents[1])
    profile = prepared['profile']
    samples = []
    result = {'schema': 1, 'run': args.run, 'status': 'running', 'prepare': bound_file(directory / 'prepare.json'),
              'quietWindowGranted': True, 'environmentRemoved': removed, 'samples': samples, 'conditioning': []}
    try:
        for block in range(profile['conditioningBlocks']):
            for arm in profile['arms']:
                record, stdout, stderr = execute(runtime_command(prepared, arm), measurement,
                    f'conditioning-{block:02d}-{arm}', environment, profile['processTimeoutSeconds'], resources=True)
                require(digest(stdout) == prepared['outputSha256'], 'Conditioning checksum differs')
                parse_probe_output(stdout, prepared['core']['path'], prepared['consumer']['path'], prepared['target'])
                require(not stderr, 'Unexpected conditioning JVM diagnostics')
                result['conditioning'].append(record)
        for block, order in enumerate(make_schedule(profile)):
            # Re-reading all artifacts deliberately maintains the registered warm-filesystem condition.
            for bound in [prepared['core'], prepared['consumer'], *prepared['caches'].values()]:
                verify_bound(bound)
            for position, arm in enumerate(order):
                record, stdout, stderr = execute(runtime_command(prepared, arm), measurement,
                    f'block-{block:02d}-{position}-{arm}', environment, profile['processTimeoutSeconds'], resources=True)
                row = {'block': block, 'order': position, 'arm': arm, 'valid': False, **record}
                samples.append(row)
                require(digest(stdout) == prepared['outputSha256'], 'Timed output checksum differs')
                parse_probe_output(stdout, prepared['core']['path'], prepared['consumer']['path'], prepared['target'])
                require(not stderr, 'Unexpected timed JVM diagnostics')
                row['valid'] = True
            print(json.dumps({'blockCompleted': block + 1, 'totalBlocks': profile['blocks']}), flush=True)
        verify_prepared(prepared, full=True)
        result['analysis'] = analyze_samples(samples, profile)
        result['status'] = 'completed'
        write_json(measurement / 'result.json', result)
        print(json.dumps({'completed': args.run, 'samples': len(samples), 'analysis': result['analysis']}))
    except Exception as failure:
        result['status'] = 'failed-campaign'
        result['error'] = str(failure)
        write_json(measurement / 'failed-result.json', result)
        raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('phase', choices=('prepare', 'measure'))
    parser.add_argument('--run', required=True)
    parser.add_argument('--candidate', type=Path)
    parser.add_argument('--build-receipt', type=Path)
    parser.add_argument('--quiet-window-granted', action='store_true')
    args = parser.parse_args()
    require(re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_-]{0,79}', args.run), 'Use a fresh bounded run identifier')
    require(os.name == 'nt', 'This campaign is registered for Windows')
    if args.phase == 'prepare':
        require(args.candidate and args.build_receipt, 'Preparation requires frozen candidate and build receipt')
        prepare(args)
    else:
        require(not args.candidate and not args.build_receipt, 'Measurement uses prepared immutable inputs')
        measure(args)


if __name__ == '__main__':
    main()
