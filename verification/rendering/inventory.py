"""Fresh CCL source obligations plus explicitly historical binary references.

Consumer inputs are read only. The JDK compiler parses source without dependency
attribution; the Class-File API scans bytecode without loading consumer classes.
"""
from __future__ import annotations

import argparse
from collections import Counter
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'verification'))
from platform_target import load_target, target_identity, verify_jdk


def sha(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def describe(path: Path) -> dict:
    return {'path': str(path.resolve()), 'bytes': path.stat().st_size, 'sha256': sha(path)}


def git(root: Path, *args: str) -> str:
    return subprocess.check_output(['git', '-C', str(root), *args], text=True).strip()


def sources(root: Path) -> dict[str, str]:
    files = sorted((root / 'src/main/java').rglob('*.java'))
    if len(files) > 20000:
        raise ValueError('Consumer source inventory exceeds the registered 20,000-file bound')
    return {path.relative_to(root).as_posix(): sha(path) for path in files}


def disposition(target: str) -> dict:
    """Proposed responsibility; no automated classification constitutes accepted behavior parity."""
    if 'ModDescriptionEnhancer' in target:
        return {'disposition': 'deletion', 'capability': 'D1',
                'requiredBehavior': 'Remove the donor supporter-description mutation in the consumer migration.',
                'proposedTarget': 'Consumer deletion; no OrthLib replacement', 'fixture': 'Final owner source/metadata scan and CCL-absent run'}
    if '.shader.' in target:
        return {'disposition': 'OrthLib capability', 'capability': 'R1',
                'requiredBehavior': 'Explicit program creation/use/replacement/reload/retirement and per-use uniform initialization.',
                'proposedTarget': 'OrthLib program-resource API; consumer owns shader sources/effects/FBOs',
                'fixture': 'R1 GUI shader and full-image workflows'}
    if '.raytracer.' in target:
        return {'disposition': 'OrthLib capability', 'capability': 'G1',
                'requiredBehavior': 'Deterministic indexed local hit geometry with typed payload; consumer retains cover priority.',
                'proposedTarget': 'OrthLib local-picking API plus native vector/face conversion', 'fixture': 'G1 finite/inside/tie/adverse numeric oracles'}
    if any(part in target for part in ('.render.block.', '.render.item.', 'TransformUtils')):
        return {'disposition': 'unresolved', 'capability': 'R0/R3',
                'requiredBehavior': 'Preserve dynamic world/item dispatch, transforms, damage and material routing through a proven native seam.',
                'proposedTarget': 'Evaluate shipped model/TESR/item APIs; missing interception capability must be documented',
                'fixture': 'R0 borrowed block/item/damage/cover fixture; R3 consumer obligation matrix'}
    if '.lighting.' in target or any(part in target for part in ('.render.CCRenderState', '.render.BlockRenderer', '.render.CCQuad', '.render.pipeline.', '.vec.uv.')):
        return {'disposition': 'OrthLib capability', 'capability': 'R2/R3',
                'requiredBehavior': 'Bounded mesh emission with caller-owned sink, transform/UV/color semantics and native AO/lightmap behavior.',
                'proposedTarget': 'OrthLib validated mesh execution through R0-proven native seam',
                'fixture': 'R2 scalar reference and native face; R3 normals/UV/light/tint/emissive/cover/damage matrix'}
    if '.vec.' in target:
        return {'disposition': 'unresolved', 'capability': 'G1/R2',
                'requiredBehavior': 'Preserve required geometry/transform precision, orientation and singular/boundary behavior.',
                'proposedTarget': 'Native Vec3d/AxisAlignedBB or minimal OrthLib contract, selected per callsite',
                'fixture': 'G1 numeric oracles and R2 transform parity'}
    if '.colour.' in target:
        return {'disposition': 'consumer helper', 'capability': 'R3',
                'requiredBehavior': 'Preserve channel order, alpha and multiplication/rounding at this caller.',
                'proposedTarget': 'Small consumer conversion or native vertex color setter; promote only shared semantics',
                'fixture': 'Exact packed-channel and rounding tests'}
    if '.texture.' in target or '.particle.' in target:
        return {'disposition': 'native API', 'capability': 'R3',
                'requiredBehavior': 'Preserve texture lookup/reload generation or particle appearance without replacing native ownership.',
                'proposedTarget': 'Shipped texture manager/atlas or particle manager APIs, confirmed per callsite',
                'fixture': 'Native appearance/reload/borrowed-texture lifetime checks'}
    return {'disposition': 'unresolved', 'capability': 'R0',
            'requiredBehavior': 'Inspect exact member semantics before selecting an owner or implementation.',
            'proposedTarget': 'Unresolved', 'fixture': 'Required callsite review'}


def side_policy(path: str, target: str) -> str:
    if '/client/' in path or any(part in target for part in ('.render.', '.lighting.', '.texture.')):
        return 'Client; CPU native rebuild callbacks require admitted read/sink lifetime; GL work requires current context thread'
    return 'Common or caller-selected; verify actual side and owner-thread policy before migration'


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--consumer', type=Path, required=True)
    parser.add_argument('--run-id', required=True)
    args = parser.parse_args()
    if not re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_-]{0,79}', args.run_id):
        parser.error('Use a simple fresh run identifier')
    output = ROOT / 'evidence/rendering-obligations' / args.run_id
    output.mkdir(parents=True, exist_ok=False)
    handoff_path = ROOT / '.local/handoffs/ccl-replacement-20261106/inventory.json'
    handoff = json.loads(handoff_path.read_text())
    consumer = args.consumer.resolve(strict=True)
    target = load_target(ROOT)
    jdk = verify_jdk(Path(target['java']['defaultHome']), target)
    before = sources(consumer)
    head = git(consumer, 'rev-parse', 'HEAD')
    status = git(consumer, 'status', '--porcelain=v1')
    ccl = Path(handoff['ccl_artifact']['path'])
    candidate = Path(handoff['candidate']['path'])
    if sha(ccl) != handoff['ccl_artifact']['sha256'] or sha(candidate) != handoff['candidate']['sha256']:
        raise ValueError('Historical binary input drift; select/review a new explicit inventory')
    scanner = Path(__file__).with_name('ReferenceScanner.java')
    command = [str(Path(jdk['home']) / 'bin/java.exe'), '--source', '26', str(scanner),
               str(consumer), str(ccl), str(candidate), str(output / 'parsed-references.json')]
    run = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, timeout=180)
    (output / 'scanner.log').write_text(run.stdout + run.stderr, encoding='utf-8')
    if run.returncode != 0:
        raise ValueError(f'Java source/Class-File inventory failed: {run.stderr}')
    parsed = json.loads((output / 'parsed-references.json').read_text())
    after = sources(consumer)
    if before != after or head != git(consumer, 'rev-parse', 'HEAD'):
        raise ValueError('Consumer sources changed while scanning; failed evidence retained, use a fresh run')
    rows = []
    imported_files = []
    for unit in parsed['source']:
        imported_files.append({'path': unit['path'], 'sha256': before[unit['path']], 'imports': unit['imports']})
        for ref in unit['references']:
            for dependency in ref['targets']:
                row = {'id': f'S{len(rows)+1:05}', 'lane': 'current-source', 'file': unit['path'],
                       'fileSha256': before[unit['path']], **{k: v for k, v in ref.items() if k != 'targets'},
                       'dependency': dependency, **disposition(dependency), 'proofStatus': 'incomplete',
                       'scopeStatus': 'Proposed owner classification; implementation/parity not established',
                       'inputOutput': 'See exact source expression and enclosing signature; semantic contract review pending',
                       'sideThreadPolicy': side_policy(unit['path'], dependency), 'acceptanceProfile': 'docs/acceptance/r0-rendering.md'}
                rows.append(row)
    binary_rows = []
    for ref in parsed['binary']['references']:
        dependency = ref['target']
        binary_rows.append({'id': f'B{len(binary_rows)+1:05}', 'lane': 'historical-binary', **ref,
                           **disposition(dependency), 'proofStatus': 'incomplete',
                           'scopeStatus': 'Historical artifact reference; not proof of current source or executed reachability',
                           'acceptanceProfile': 'docs/acceptance/r0-rendering.md'})
    metadata = []
    metadata_paths = list((consumer / 'src/main/resources').rglob('*')) + [consumer / name for name in
        ('build.gradle', 'dependencies.gradle', 'gradle.properties', 'settings.gradle')]
    for path in sorted(set(metadata_paths)):
        if not path.is_file() or path.suffix not in ('.json', '.info', '.properties', '.gradle', '.cfg', '.toml'):
            continue
        raw = path.read_bytes()
        text = raw.decode('utf-8', errors='replace')
        matches = [{'line': line, 'text': value.strip()} for line, value in enumerate(text.splitlines(), 1)
                   if re.search(r'codechicken|\bccl\b', value, re.I)]
        if matches: metadata.append({'file': path.relative_to(consumer).as_posix(), 'sha256': hashlib.sha256(raw).hexdigest(), 'mentions': matches,
                                    'disposition': 'unresolved', 'proofStatus': 'incomplete',
                                    'requiredBehavior': 'Owner migration must remove or intentionally account for dependency/metadata reference'})
    if any(sha(consumer / row['file']) != row['sha256'] for row in metadata):
        raise ValueError('Consumer metadata changed during inventory; retry with a fresh identifier')
    frozen = {row['path']: row['sha256'] for row in handoff['source_inputs']}
    changed = [row['path'] for row in imported_files if str(consumer / row['path']) in frozen
               and frozen[str(consumer / row['path'])] != row['sha256']]
    newly_covered = [row['path'] for row in imported_files if str(consumer / row['path']) not in frozen]
    result = {'schema': 1, 'runId': args.run_id, 'capturedAtUtc': datetime.now(timezone.utc).isoformat(),
              'consumer': {'root': str(consumer), 'head': head, 'dirty': bool(status), 'status': status,
                           'allJavaSourceHashes': before, 'sourceInputsUnchangedDuringScan': True},
              'target': target_identity(ROOT, target), 'jdk': jdk, 'scanner': describe(scanner),
              'handoff': describe(handoff_path), 'cclArtifact': describe(ccl), 'historicalConsumerArtifact': describe(candidate),
              'binaryBinding': 'Historical exact handoff artifact, not rebuilt or bound to the current dirty source tree',
              'method': 'Java26 javac parse-only AST and Class-File API. Raw class models stay in one worker; detached summaries only.',
              'limits': ['Source names/receivers are lexical candidates, not dependency-attributed Java symbols.',
                         'Indirect inherited receivers, external reflection and dynamic class construction require owner review.',
                         'Constant-pool and instruction references do not prove execution or necessity.',
                         'Dispositions are proposed responsibilities; every proofStatus remains incomplete until its own fixture passes.',
                         'Historical binary evidence cannot close current-source addon signature or CCL-absence gates.'],
              'sourceInputs': imported_files, 'changedSourceFilesSinceHandoff': changed,
              'newlyCoveredSourceFilesBeyondHandoffImports': newly_covered,
              'sourceObligations': rows, 'historicalBinaryObligations': binary_rows, 'metadataObligations': metadata,
              'counts': {'scannedJavaFiles': len(before), 'selectedSourceFiles': len(imported_files),
                         'sourceObligationRows': len(rows), 'binaryScannedClasses': parsed['binary']['scannedClasses'],
                         'historicalBinaryRows': len(binary_rows), 'metadataFiles': len(metadata),
                         'sourceDispositions': dict(Counter(row['disposition'] for row in rows)),
                         'historicalBinaryDispositions': dict(Counter(row['disposition'] for row in binary_rows))},
              'allRequirementsComplete': False, 'nativeQualification': 'Separate R0 fixture, not performed by inventory',
              'fullPackQualified': False}
    (output / 'obligations.json').write_text(json.dumps(result, indent=2) + '\n', encoding='utf-8')
    primary = ('MetaTileEntityRenderer.java', 'PipeRenderer.java', 'ShaderTexture.java', 'Shaders.java', 'CoverRayTracer.java')
    report = ['# Rendering and CCL behavior obligations', '', f"Consumer HEAD: `{head}`; dirty source hashes retained.", '',
              'This inventory assigns proposed responsibilities. All parity/implementation gates remain incomplete.', '',
              '| Lane | Rows |', '| --- | --- |', f'| Current source | {len(rows)} |',
              f'| Historical binary | {len(binary_rows)} |', f'| Metadata files | {len(metadata)} |', '',
              '## Primary workflow references', '', '| Source | Member | CCL targets |', '| --- | --- | --- |']
    grouped = {}
    for row in rows:
        if row['file'].endswith(primary) and row['kind'] != 'import':
            grouped.setdefault((row['file'], row['enclosingMember']), set()).add(row['dependency'])
    for (path, member), dependencies in sorted(grouped.items()):
        report.append(f"| `{path}` | `{member.replace('|', '&#124;')}` | {', '.join('`' + dep + '`' for dep in sorted(dependencies))} |")
    report += ['', '## Evidence boundaries', '', *['- ' + limit for limit in result['limits']], '',
               'Use `obligations.json` for each source line, receiver/member candidate, original expression, file hash,',
               'proposed owner, semantic obligation and required fixture. `parsed-references.json` retains detached',
               'parser output before policy classification. No consumer source, build or installation was modified.', '']
    (output / 'README.md').write_text('\n'.join(report), encoding='utf-8')
    print(json.dumps({'output': str(output), 'counts': result['counts'], 'changedSourceFilesSinceHandoff': len(changed),
                      'newlyCoveredSourceFiles': len(newly_covered)}, indent=2))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
