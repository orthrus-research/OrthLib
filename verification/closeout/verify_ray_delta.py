"""Read-only verification of the Segment3 ray-admission qualification delta."""
from __future__ import annotations

import argparse
import copy
import hashlib
import json
from pathlib import Path
import re
import sys
from urllib.parse import urlparse
from urllib.request import url2pathname
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'verification'))
from platform_target import load_target  # noqa: E402

OLD_ROOT = '8a789b7eb5f969939f542bdc3a35675a71bcd8ba411baa824c7380f46fc1d390'
OLD_SIDECAR = 'f5a0022f6ec43603b4ceb367cd7ad6890b7102877c2d5d4dc95970e7d8e8099e'
APPROVED_SECTIONS = {
    'operationClaims': 'ae39f44cf949a4a28902966da3c0ce862e773f6fed88cae90806abd52ea03493',
    'members': '0f3defc21aef6779cf853ec5045562460041bcd6024853cdeb60b9f1c82baf82',
    'occurrences': 'b07639e0e5eccf54cb62340a9c1802c32f46bb2b21f225333fb431bd5fee8763',
    'coverageGroups': 'b2fd09abfffdb54d04c0d77c4c11409ab3ad0865401fcea6cc988224b66fa85d',
    'gapFamilies': 'a4945f4cf7184e1c357920e5b8a7c7624aea07d73ebf012fb547bb8a1b06bd47'}
SEGMENT_CLASS = 'dev/orthlib/api/geometry/Segment3.class'
SEGMENT_SOURCE = 'dev/orthlib/api/geometry/Segment3.java'
PRODUCTION_SOURCE = 'core/src/main/java/' + SEGMENT_SOURCE
SUPPORT_PREFIX = 'src/coverageProbe/java/dev/orthlib/verification/coverage/support/'
DEFAULT_BASELINES = {'support': ROOT / 'evidence/rendering-coverage/qualification-20261106/profiles/support/native/collection.json',
    **{name: ROOT / f'evidence/mesh/qualification-20261106/regression/mesh-{name}-01/collection.json'
       for name in ('server', 'programs', 'mui', 'base')}}


def require(condition, detail):
    if not condition:
        raise ValueError(detail)


def strict_object(pairs):
    result = {}
    for key, value in pairs:
        require(key not in result, 'Duplicate JSON key: ' + key)
        result[key] = value
    return result


def read_json(path):
    def reject(value):
        raise ValueError('Nonfinite JSON number: ' + value)
    return json.loads(Path(path).read_text(encoding='utf-8'), object_pairs_hook=strict_object,
                      parse_constant=reject)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def describe(path):
    path = Path(path).resolve(strict=True)
    before = path.stat()
    data = path.read_bytes()
    after = path.stat()
    require((before.st_size, before.st_mtime_ns) == (after.st_size, after.st_mtime_ns), 'File changed while reading: ' + str(path))
    return {'path': str(path), 'bytes': len(data), 'sha256': digest(data)}


class Bindings:
    def __init__(self):
        self.records = {}

    def file(self, record, base=ROOT):
        require(isinstance(record, dict) and isinstance(record.get('path'), str)
                and isinstance(record.get('sha256'), str), 'Missing file binding')
        path = Path(record['path'])
        path = (path if path.is_absolute() else base / path).resolve(strict=True)
        key = str(path)
        if key not in self.records:
            self.records[key] = describe(path)
        actual = self.records[key]
        require(actual['sha256'] == record['sha256'], 'File hash differs: ' + key)
        if 'bytes' in record:
            require(type(record['bytes']) is int and actual['bytes'] == record['bytes'], 'File size differs: ' + key)
        return path

    def tree(self, value, base=ROOT):
        if isinstance(value, dict):
            if isinstance(value.get('path'), str) and isinstance(value.get('sha256'), str):
                self.file(value, base)
            for child in value.values():
                self.tree(child, base)
        elif isinstance(value, list):
            for child in value:
                self.tree(child, base)


def archive(path):
    with zipfile.ZipFile(path) as source:
        names = source.namelist()
        require(len(names) == len(set(names)), 'Duplicate archive entries: ' + str(path))
        return {name: source.read(name) for name in names}


def archive_delta(old_path, new_path, allowed):
    old, new = archive(old_path), archive(new_path)
    require(old.keys() == new.keys(), 'Archive entry set changed: ' + str(new_path))
    changed = {name for name in old if old[name] != new[name]}
    require(changed == {allowed}, 'Unexpected archive changes: ' + str(sorted(changed)))
    return new[allowed], {'entries': len(old), 'unchangedEntries': len(old) - 1, 'changedEntries': [allowed]}


def validate_build(path, bound):
    path = Path(path).resolve(strict=True)
    bound.file(describe(path))
    build = read_json(path)
    base = Path(build['workingDirectory']).resolve(strict=True)
    require(path.is_relative_to(base), 'Build receipt escapes its workspace')
    require(build.get('kind') == 'orthlib-build' and build.get('schema') == 1
            and build.get('status') == 'passed' and build.get('buildExitCode') == 0
            and build.get('errors') == [] and build.get('sourceUnchanged') is True
            and build.get('testsBoundToBuild') is True and build.get('forcedRerun') is True
            and build.get('buildCacheEnabled') is False and 'build' in build.get('tasks', []),
            'Build is not a fresh passed aggregate receipt')
    require(build['source'] == build['sourceAfter'], 'Build source snapshots differ')
    files = build['source']['files']
    require(digest(json.dumps(files, sort_keys=True, separators=(',', ':')).encode()) == build['source']['digest'],
            'Build source digest differs')
    for name, value in files.items():
        source = (base / name).resolve(strict=True)
        require(source.is_relative_to(base), 'Source escapes build workspace')
        bound.file({'path': str(source), 'sha256': value})
    require(load_target(base) == build['target'], 'Build target differs from the set the build names')
    bound.tree(build['artifacts'], base)
    bound.tree(build['tests'], base)
    bound.file(build['log'], base)
    artifacts = {}
    for role, record in build['artifacts'].items():
        require(record.get('fresh') is True and record.get('executed') is True, 'Artifact was not freshly built: ' + role)
        artifacts[role] = bound.file(record, base)
    require(set(build['tests']) == {'core', 'common_client', 'testkit', 'mui'}, 'Aggregate suite inventory differs')
    for name, suite in build['tests'].items():
        require(suite.get('executed') is True and suite['tests'] > 0
                and all(suite[key] == 0 for key in ('failures', 'errors', 'skipped')), 'Failed or skipped suite: ' + name)
        actual = dict.fromkeys(('tests', 'failures', 'errors', 'skipped'), 0)
        for report in suite['reports']:
            xml = ET.parse(bound.file(report, base)).getroot()
            require(xml.tag == 'testsuite', 'Unexpected test report format')
            for key in actual:
                actual[key] += int(xml.attrib[key])
        require(all(suite[key] == actual[key] for key in actual), 'Test report totals differ: ' + name)
    return build, base, artifacts


def validate_sources(old, new):
    roots = ('core/src/main/', 'src/main/', 'src/mui/', 'src/cubature/', 'testkit/src/main/')
    configurations = {'.gitignore', 'build.gradle', 'core/build.gradle', 'testkit/build.gradle',
        'settings.gradle', 'gradle.properties', 'gradle/wrapper/gradle-wrapper.properties'}
    select = lambda source: {k: v for k, v in source.items() if k.startswith(roots) or k in configurations}
    before, after = select(old['source']['files']), select(new['source']['files'])
    require(before.keys() == after.keys(), 'Production/configuration source inventory changed')
    changed = [name for name in before if before[name] != after[name]]
    require(changed == [PRODUCTION_SOURCE], 'Unexpected production/configuration source delta: ' + str(changed))
    return {'checkedFiles': len(before), 'changedProductionSources': changed}


def uri_matches(value, path):
    parsed = urlparse(value)
    return parsed.scheme == 'file' and not parsed.netloc and not parsed.query and not parsed.fragment \
        and Path(url2pathname(parsed.path)).resolve() == Path(path).resolve()


def validate_standalone(path, build_path, build, artifacts, bound):
    bound.file(describe(path))
    receipt = read_json(path)
    require(receipt.get('schema') == 1 and receipt.get('kind') == 'orthlib-ray-admission-exported-regression'
            and receipt.get('status') == 'passed', 'Standalone regression did not pass')
    require(bound.file(receipt['candidateBuild']) == Path(build_path).resolve(), 'Standalone build identity differs')
    require(receipt['target'] == build['target'] and receipt['jdk'] == build['jdk'], 'Standalone target/JDK differs')
    require(receipt['candidateSourceDigest'] == build['source']['digest'], 'Standalone source snapshot differs')
    require(all(receipt.get(key) is False for key in ('nativeExecuted', 'productionSourceOutputDirectoriesOnClasspath', 'fullPackQualified')),
            'Standalone receipt expands qualification or classpath scope')
    require([c['stage'] for c in receipt['commands']] == ['jdk-properties', 'javac-version']
            and all(c['exitCode'] == 0 and c.get('timedOut', False) is False for c in receipt['commands']),
            'Standalone JDK observations missing or failed')
    bound.tree(receipt)
    require(set(receipt['lanes']) == {'core', 'runtime'}, 'Standalone artifact lanes differ')
    source_by_name = {Path(r['path']).name: r for r in receipt['sourceInputs']}
    for name in ('GeometryConsumerProbe.java', 'RayAdmissionProbe.java'):
        require(name in source_by_name and source_by_name[name]['sha256'] == build['source']['files']['verification/' + name],
                'Standalone probe is not bound to candidate source: ' + name)
    for role, lane in receipt['lanes'].items():
        artifact = bound.file(lane['artifact'])
        require(artifact == artifacts[role], 'Standalone artifact path differs: ' + role)
        require(lane['outputs']['geometry'] == {'checks': 8, 'java': build['target']['java']['runtimeVersion']},
                'Geometry consumer output differs')
        expected = {'checks': 73, 'permutations': 24, 'directCrossings': 24, 'rejectedRays': 24,
            'acceptedSubnormalDirections': 24, 'javaRuntimeVersion': build['target']['java']['runtimeVersion'],
            'nativeExecuted': False}
        ray = lane['outputs']['ray']
        require(set(ray) == set(expected) | {'artifactCodeSource'}
                and all(type(ray[k]) is type(v) and ray[k] == v for k, v in expected.items())
                and uri_matches(ray['artifactCodeSource'], artifact), 'Ray regression inventory or artifact differs')
        require([c['stage'] for c in lane['commands']] == ['compile', 'geometry', 'ray'], 'Standalone command inventory differs')
        for command in lane['commands']:
            require(command['exitCode'] == 0 and command.get('timedOut', False) is False, 'Standalone command failed')
            require(bound.file(command['stderr']).stat().st_size == 0, 'Unexpected standalone diagnostics')
            if command['stage'] != 'compile':
                require(read_json(bound.file(command['stdout'])) == lane['outputs'][command['stage']],
                        'Standalone stdout differs from reported output')
        require({row['stage'] for row in lane['classLoadLogs']} == {'geometry', 'ray'}, 'Missing standalone class-load evidence')
        for log in lane['classLoadLogs']:
            require(log['noNativeClassesLoaded'] is True and log['loadedClassCount'] > 0
                    and log['artifactGeometryClasses'], 'Standalone class-load origin audit incomplete')
            text = bound.file(log).read_text(encoding='utf-8')
            require(not re.search(r'\]\s+(?:net\.minecraft\.|net\.minecraftforge\.|com\.cleanroommc\.|org\.lwjgl\.|dev\.orthlib\.client\.|dev\.orthlib\.minecraft\.|dev\.orthlib\.OrthLib(?: |\$))', text),
                    'Native/client class loaded by standalone probe')
            matches = re.findall(r'\]\s+(dev\.orthlib\.api\.geometry\.[^ ]+) source: ([^\r\n]+)', text)
            require(matches and all(uri_matches(uri, artifact) for _, uri in matches), 'Geometry classes loaded from another artifact')
            if log['stage'] == 'ray':
                require(any(name == 'dev.orthlib.api.geometry.Segment3' for name, _ in matches), 'Ray probe did not load Segment3')
    return {'lanes': ['core', 'runtime'], 'geometryChecksPerLane': 8, 'rayChecksPerLane': 73,
            'permutationsPerLane': 24, 'nativeExecuted': False}


def check_receipt(receipt, expected_names, run_id, fingerprint, target):
    require(receipt.get('status') == 'passed' and receipt.get('errors') == []
            and receipt['runId'] == run_id and receipt['inputFingerprint'] == fingerprint,
            'Native receipt identity or status differs')
    require(set(receipt['checks']) == expected_names and all(v.get('passed') is True for v in receipt['checks'].values()),
            'Native check names or results differ')
    require(receipt['javaRuntimeVersion'] == target['java']['runtimeVersion']
            and receipt['javaVendor'] == target['java']['vendor'], 'Native receipt JDK differs')
    for key in ('ownerMigrationQualified', 'cclRemovalQualified', 'fullPackQualified', 'humanVisualAcceptance', 'physicalInput'):
        require(receipt.get(key, False) is False, 'Native receipt expands unqualified scope: ' + key)


def validate_native(name, current_path, prior_path, build, artifacts, bound):
    bound.file(describe(current_path))
    bound.file(describe(prior_path))
    current, prior = read_json(current_path), read_json(prior_path)
    require(current.get('status') == prior.get('status') == 'passed', 'Native collection did not pass: ' + name)
    require(current['runId'] != prior['runId'] and current['inputFingerprint'] != prior['inputFingerprint'],
            'Old native run reused: ' + name)
    require(current['profile'] == prior['profile'] and current['scenario'] == prior['scenario'], 'Native profile/scenario changed: ' + name)
    identity = build['platform']
    require(current.get('target', current.get('platform')) == prior.get('target', prior.get('platform')) == identity,
            'Native collection target differs: ' + name)
    for key in ('ownerMigrationQualified', 'cclRemovalQualified', 'completeR3MatrixQualified',
                'fullPackQualified', 'humanVisualAcceptance', 'physicalInput'):
        require(current.get(key, False) is False, 'Native collection expands unqualified scope: ' + key)
    require(current.get('installableArtifactRuntimeQualified') is True, 'Installed artifact not qualified: ' + name)
    bound.tree(current)
    bound.tree(prior)
    plan = read_json(bound.file(current['launch']))
    old_plan = read_json(bound.file(prior['launch']))
    require(plan['state'] == 'exited' and plan['launcherExitCode'] == 0 and plan['runId'] == current['runId']
            and plan['inputFingerprint'] == current['inputFingerprint'], 'Native launcher failed or mismatched')
    require(plan.get('platform', plan.get('target')) == identity, 'Native launch target differs')
    # The launcher binds initial configuration, which Minecraft may rewrite.
    # Post-run immutable inputs follow the native collector's same boundary.
    for key in ('runtimeManifest', 'sourceArchive', 'argumentFile', 'candidateArtifacts',
                'installedArtifacts', 'runtimeInputs', 'classpath'):
        bound.tree(plan[key])
    sources = plan['sourceInputs']
    source_zip = archive(bound.file(current['sourceArchive']))
    require(set(source_zip) == set(sources) and all(digest(source_zip[k]) == v for k, v in sources.items()),
            'Native source archive differs from launch source inventory')
    require(sources.get(PRODUCTION_SOURCE) == build['source']['files'][PRODUCTION_SOURCE], 'Native source archive predates ray fix')
    require(plan['sourceArchive'] == current['sourceArchive'], 'Launch/archive binding differs')
    current_artifacts = {v['role']: v for v in current['candidateArtifacts']}
    prior_artifacts = {v['role']: v for v in prior['candidateArtifacts']}
    require(len(current_artifacts) == len(current['candidateArtifacts']) and current_artifacts.keys() == prior_artifacts.keys(),
            'Native candidate role inventory differs')
    require(current_artifacts['orthlib']['sha256'] == digest(artifacts['runtime'].read_bytes())
            and prior_artifacts['orthlib']['sha256'] == OLD_ROOT, 'Native root artifact differs')
    for role, record in current_artifacts.items():
        if role == 'orthlib':
            continue
        expected = build['artifacts']['coverage_probe']['sha256'] if name == 'support' and role == 'probe' else prior_artifacts[role]['sha256']
        require(record['sha256'] == expected, 'Native fixture/dependency changed: ' + name + '/' + role)
    installed = {v['role']: v for v in current['installedArtifacts']}
    require(installed.keys() == current_artifacts.keys()
            and all(installed[k]['sha256'] == current_artifacts[k]['sha256'] for k in installed), 'Installed artifact bytes differ')
    require(plan['candidateArtifacts'] == current['candidateArtifacts']
            and plan['installedArtifacts'] == current['installedArtifacts'], 'Launcher artifacts differ from collection')
    receipt, old_receipt = read_json(bound.file(current['receipt'])), read_json(bound.file(prior['receipt']))
    check_receipt(receipt, set(old_receipt['checks']), current['runId'], current['inputFingerprint'], build['target'])
    require(current['assertions'] == len(receipt['checks']), 'Collection assertion count differs')
    require(current['log']['fatalFailureMarkers'] == 0, 'Runtime fatal marker reported')
    text = bound.file(current['log']).read_text(encoding='utf-8', errors='replace')
    require(not re.search(r'Exception in thread|A fatal error has been detected|\[[^\]\r\n]*/FATAL\]', text), 'Fatal runtime log')
    for key in ('classLoads', 'nativeLoads'):
        require(isinstance(current.get(key), dict) and current[key], 'Missing native class/library evidence')
    if name == 'support':
        require(current['group'] == 'support' and current['nativeCases'] == prior['nativeCases'], 'Support case inventory differs')
        support_sources = {k: v for k, v in old_plan['sourceInputs'].items() if k.startswith(SUPPORT_PREFIX)}
        require({k for k in sources if k.startswith(SUPPORT_PREFIX)} == set(support_sources)
                and all(sources[k] == v == build['source']['files'][k] for k, v in support_sources.items()),
                'Support scenario or picking oracle source changed')
        snapshot = read_json(bound.file(current['buildReceipt']))
        require(snapshot == build, 'Support collection is not bound to candidate aggregate build')
    return {'runId': current['runId'], 'assertions': current['assertions'], 'collection': describe(current_path),
            'newRootExecuted': True, 'samePriorCheckInventory': True}


def verify(args):
    bound = Bindings()
    verifier = describe(__file__)
    bound.file(verifier)
    old, _, old_artifacts = validate_build(args.baseline_build, bound)
    new, _, artifacts = validate_build(args.candidate_build, bound)
    require(old['target'] == new['target'] and old['platform'] == new['platform'] and old['jdk'] == new['jdk'],
            'Candidate platform/JDK differs from qualified baseline')
    require(old['artifacts']['runtime']['sha256'] == OLD_ROOT, 'Unexpected historical production root')
    require(new['runId'] != old['runId'], 'Candidate build reused baseline identity')
    require(all(new['tests'][k]['tests'] >= old['tests'][k]['tests'] for k in old['tests']), 'Aggregate test coverage shrank')
    source_delta = validate_sources(old, new)
    class_bytes, jar_changes = {}, {}
    for role in ('core', 'runtime', 'development'):
        entry, detail = archive_delta(old_artifacts[role], artifacts[role], SEGMENT_CLASS)
        require(entry[:8] == b'\xca\xfe\xba\xbe\x00\x00\x00\x46', 'Segment3 is not ordinary Java 26 bytecode')
        class_bytes[role], jar_changes[role] = entry, detail
    require(class_bytes['core'] == class_bytes['development'], 'Development-embedded Segment3 differs from standalone core')
    core_classes = {k: v for k, v in archive(artifacts['core']).items() if k.endswith('.class')}
    development = archive(artifacts['development'])
    require(all(development.get(k) == v for k, v in core_classes.items()), 'Development-embedded core classes differ')
    source_bytes = None
    for role in ('sources', 'core_sources'):
        entry, detail = archive_delta(old_artifacts[role], artifacts[role], SEGMENT_SOURCE)
        require(source_bytes is None or source_bytes == entry, 'Embedded Segment3 source differs from standalone core')
        require(digest(entry) == new['source']['files'][PRODUCTION_SOURCE], 'Source artifact is not bound to compiled source')
        source_bytes, jar_changes[role] = entry, detail
    unchanged = ('testkit', 'testkit_sources', 'mui', 'mui_development', 'mui_sources')
    for role in unchanged:
        require(old['artifacts'][role]['sha256'] == new['artifacts'][role]['sha256'], 'Unrelated artifact changed: ' + role)
    require(old['artifacts']['coverage_probe']['sha256'] == new['artifacts']['coverage_probe']['sha256'],
            'Coverage probe differs from candidate14 baseline')
    standalone = validate_standalone(args.standalone_receipt, args.candidate_build, new, artifacts, bound)
    native = {name: validate_native(name, getattr(args, name), getattr(args, 'baseline_' + name), new, artifacts, bound)
              for name in DEFAULT_BASELINES}
    sidecar_record = describe(args.semantic_sidecar)
    bound.file(sidecar_record)
    baseline_sidecar_record = describe(args.baseline_semantic_sidecar)
    bound.file(baseline_sidecar_record)
    require(baseline_sidecar_record['sha256'] == OLD_SIDECAR, 'Historical semantic sidecar archive differs')
    baseline_sidecar = read_json(args.baseline_semantic_sidecar)
    sidecar = read_json(args.semantic_sidecar)
    compared_old, compared_new = copy.deepcopy(baseline_sidecar), copy.deepcopy(sidecar)
    context_changes = []
    for group, name in (('contextDocuments', 'finalReconciliationReport'), ('inputs', 'finalClosure')):
        before, after = compared_old[group][name], compared_new[group][name]
        require(set(before) == set(after) and before['path'] == after['path'], 'Context binding structure/path changed')
        require(all(before[k] == after[k] for k in before if k not in ('sha256', 'bytes')), 'Unexpected context binding change')
        bound.file(after)
        if before != after:
            context_changes.append(group + '.' + name)
        compared_new[group][name] = before
    require(compared_old == compared_new, 'Semantic sidecar changed outside the explicit context-binding allowlist')
    require(sidecar['productionArtifactSha256'] == OLD_ROOT and sidecar['qualification']['libraryScopeComplete'] is True,
            'Historical semantic scope differs')
    require(sidecar['semanticApproval']['status'] == 'approved-shared-scope'
            and all(sidecar['qualification'][key] is False for key in ('ownerMigrationQualified', 'cclRemovalQualified',
                'addonAbiQualified', 'fullPackQualified', 'humanVisualAcceptance')), 'Historical semantic scope expanded')
    require(sidecar['semanticApproval']['sectionSha256'] == APPROVED_SECTIONS, 'Approved semantic section inventory changed')
    for name, expected in APPROVED_SECTIONS.items():
        require(digest(json.dumps(sidecar[name], sort_keys=True, separators=(',', ':'), ensure_ascii=True).encode()) == expected,
                'Previously approved semantic section changed: ' + name)
    for record in bound.records.values():
        require(describe(record['path']) == record, 'Bound input changed during verification: ' + record['path'])
    return {'schema': 1, 'kind': 'orthlib-ray-admission-delta-qualification', 'status': 'passed',
        'baselineBuild': describe(args.baseline_build), 'candidateBuild': describe(args.candidate_build),
        'standaloneReceipt': describe(args.standalone_receipt), 'verifier': verifier, 'target': new['target'],
        'sourceDelta': source_delta, 'artifactDeltas': jar_changes, 'unchangedArtifacts': list(unchanged),
        'candidateRoot': describe(artifacts['runtime']), 'candidateCore': describe(artifacts['core']),
        'standalone': standalone, 'nativeRegressions': native, 'semanticSidecar': sidecar_record,
        'historicalSemanticSidecar': baseline_sidecar_record, 'updatedContextBindings': context_changes,
        'boundFiles': len(bound.records), 'verifiedFiles': [bound.records[k] for k in sorted(bound.records)],
        'semanticApprovalUnchanged': True,
        'identicalDevelopmentEmbeddedCoreClasses': len(core_classes),
        'mappingBoundary': 'SRG runtime and MCP development are compared only with their own prior mapping; remapping changes class bytes. Standalone core equals the development embedded core, not the SRG runtime bytes.',
        'qualificationScope': 'One Segment3 ray-factory admission correction; no other production class or source changes. Five new exact-root native regressions plus both exported-artifact lanes. Other semantic evidence retains its original artifact identity and only unchanged implementation is inherited.',
        'x5TimingRequalified': False, 'wholeNativeMatrixReexecuted': False,
        'ownerMigrationQualified': False, 'cclRemovalQualified': False, 'fullPackQualified': False,
        'humanVisualAcceptance': False, 'physicalInput': False}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline-build', type=Path, default=ROOT / '.worktrees/qualification-coverage-14/evidence/p0/coverage-build-14/build.json')
    parser.add_argument('--candidate-build', type=Path, required=True)
    parser.add_argument('--standalone-receipt', type=Path, required=True)
    parser.add_argument('--semantic-sidecar', type=Path, default=ROOT / 'verification/rendering/r3-final-reconciliation.json')
    parser.add_argument('--baseline-semantic-sidecar', type=Path, default=ROOT / 'evidence/closeout-20261107/r3-final-reconciliation.before.json')
    for name, path in DEFAULT_BASELINES.items():
        parser.add_argument('--' + name, type=Path, required=True)
        parser.add_argument('--baseline-' + name, type=Path, default=path)
    args = parser.parse_args()
    try:
        result = verify(args)
    except (OSError, ValueError, KeyError, TypeError, AssertionError, ET.ParseError, zipfile.BadZipFile) as error:
        print(json.dumps({'schema': 1, 'kind': 'orthlib-ray-admission-delta-qualification', 'status': 'failed',
                          'error': str(error)}, indent=2))
        return 1
    print(json.dumps(result, indent=2))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
