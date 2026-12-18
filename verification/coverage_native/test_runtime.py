from copy import deepcopy
import importlib.util
import json
from pathlib import Path
import struct
import sys
import tempfile
import unittest
from unittest.mock import patch
from types import SimpleNamespace
import zipfile
import zlib

SPEC = importlib.util.spec_from_file_location('orthlib_coverage_runtime_test', Path(__file__).with_name('runtime.py'))
runtime = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = runtime
SPEC.loader.exec_module(runtime)


def acceptance():
    return {'schema': 1, 'name': 'coverage-geometry', 'group': 'geometry', 'enabled': True,
            'artifactClassifier': 'coverage-probe', 'extensions': [], 'activeProcessorCount': 2,
            'checks': [*runtime.COMMON_CHECKS, 'coverage_geometry_scene'], 'cases': ['one', 'two'],
            'screenshots': ['screenshots/geometry-world.png', 'screenshots/main-menu.png'],
            'captureShapes': {'screenshots/geometry-world.png': [960, 540], 'screenshots/main-menu.png': [960, 540]},
            'artifacts': ['data/geometry-values.json'],
            'requiredClasses': ['dev.orthlib.verification.coverage.geometry.GeometryScenario'],
            'matrixGroups': ['R3-01'], 'scope': 'Two explicitly bounded native fixture cases; no full matrix or owner migration.'}


def png_bytes():
    def chunk(kind, data):
        return struct.pack('>I', len(data)) + kind + data + struct.pack('>I', zlib.crc32(kind + data) & 0xffffffff)
    return (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', 1, 1, 8, 6, 0, 0, 0))
            + chunk(b'IDAT', zlib.compress(b'\x00\x10\x20\x30\xff')) + chunk(b'IEND', b''))


class CoverageRuntimeTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix='orthlib-coverage-test-')
        self.root = Path(self.temporary.name).resolve()
        self.target = runtime.base.load_target(runtime.ROOT)
        self.acceptance = acceptance()
        self.plan = {'runId': 'fixture', 'scenario': 'client', 'group': 'geometry',
                     'inputFingerprint': 'a' * 64, 'target': runtime.base.target_identity(runtime.ROOT, self.target),
                     'bootstrap': 'official-cleanroom-foundation-client', 'launcherPid': 123,
                     'gameDirectory': str(self.root / 'client'),
                     'expectedWorldDirectory': str(self.root / 'client/saves/orthlib-coverage-fixture'),
                     'installedArtifacts': [{'role': 'orthlib', 'path': str(self.root / 'root.jar')},
                                            {'role': 'probe', 'path': str(self.root / 'probe.jar')}]}
        sources = {row['role']: row['path'] for row in self.plan['installedArtifacts']}
        self.receipt = {'schema': 1, 'runId': 'fixture', 'scenario': 'client', 'inputFingerprint': 'a' * 64,
                        'targetId': self.target['id'], 'platform': self.plan['target'], 'status': 'passed', 'errors': [],
                        'java': self.target['java']['runtimeVersion'].split('+')[0],
                        'javaRuntimeVersion': self.target['java']['runtimeVersion'], 'javaVendor': self.target['java']['vendor'],
                        'cleanroom': self.target['cleanroom']['version'], 'lwjgl': self.target['lwjgl']['version'],
                        'declarations': {'mapping': 'SRG', 'bootstrap': self.plan['bootstrap']},
                        'observed': {'pid': 123, 'workingDirectory': self.plan['gameDirectory'], 'group': 'geometry',
                                     'worldDirectory': self.plan['expectedWorldDirectory'], 'deobfuscatedEnvironment': False,
                                     'worldLoaded': True, 'worldRetired': True, 'returnedToMainMenu': True,
                                     'clientThreadId': 11, 'clientTicks': 100, 'renderedFrames': 120, 'lastPhase': 'RETURNED',
                                     'shutdown': {'serverThreadId': 12, 'serverStoppedBeforeWorldRelease': True,
                                                  'clientDrainThreadId': 11, 'channelOpenAfterDrain': False,
                                                  'channelClosedAtFrame': 100, 'worldReleasedAtFrame': 101},
                                     'framebuffer': {'width': 960, 'height': 540},
                                     'lwjglRuntimeVersion': self.target['lwjgl']['version'] + '-snapshot',
                                     'codeSources': sources, 'modSources': dict(sources), 'scenario': {'test': 1}},
                        'checks': {name: {'passed': True} for name in self.acceptance['checks']},
                        'screenshots': list(self.acceptance['screenshots']), 'artifacts': list(self.acceptance['artifacts']),
                        'fullPackQualified': False, 'humanVisualAcceptance': False, 'physicalInput': False}

    def tearDown(self):
        self.temporary.cleanup()

    def validate(self, receipt=None):
        return runtime.validate_receipt(self.plan, self.receipt if receipt is None else receipt, self.target, self.acceptance)

    def test_registered_profile_requires_exact_group_inventory(self):
        self.assertEqual(self.acceptance, runtime.validate_profile(self.acceptance, 'geometry'))
        mutations = [('enabled', False), ('group', 'items'), ('extensions', ['geometry']),
                     ('checks', list(runtime.COMMON_CHECKS)), ('cases', ['one', 'one']),
                     ('screenshots', ['screenshots/main-menu.png']), ('matrixGroups', ['R3-17']),
                     ('requiredClasses', ['net.minecraft.client.Minecraft'])]
        for field, value in mutations:
            changed = deepcopy(self.acceptance); changed[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                runtime.validate_profile(changed, 'geometry')

    def test_profile_checks_cannot_be_replaced_by_another_group(self):
        changed = deepcopy(self.acceptance)
        changed['checks'][-1] = 'coverage_items_scene'
        with self.assertRaises(ValueError): runtime.validate_profile(changed, 'geometry')
        changed = deepcopy(self.acceptance)
        changed['checks'][0] = 'coverage_root_loaded_extra'
        with self.assertRaises(ValueError): runtime.validate_profile(changed, 'geometry')

    def test_profile_bounds_total_capture_memory(self):
        changed = deepcopy(self.acceptance)
        for index in range(5):
            name = 'screenshots/geometry-big' + str(index) + '.png'
            changed['screenshots'].insert(0, name)
            changed['captureShapes'][name] = [4096, 4096]
        with self.assertRaises(ValueError): runtime.validate_profile(changed, 'geometry')

    def test_native_route_class_requirements_are_explicit_and_separate_from_probe_namespace(self):
        changed = deepcopy(self.acceptance)
        changed['requiredClasses'].extend(sorted(runtime.NATIVE_REQUIRED_CLASSES))
        runtime.validate_profile(changed, 'geometry')
        path = self.root / 'route-classes.log'
        fixed = ['dev.orthlib.OrthLib', 'dev.orthlib.verification.coverage.CoverageProbeMod',
                 'dev.orthlib.verification.coverage.CoverageContext']
        names = [*fixed, *changed['requiredClasses']]
        path.write_text('\n'.join('[class,load] ' + name + ' source: fixture.jar' for name in names))
        runtime.inspect_class_loads(path, changed)
        path.write_text('\n'.join('[class,load] ' + name + ' source: fixture.jar' for name in names[:-1]))
        with self.assertRaises(ValueError): runtime.inspect_class_loads(path, changed)
        for name in ('net.minecraft.client.Minecraft', 'dev.orthlib.client.Foreign', 'foreign.NativeRoute'):
            invalid = deepcopy(changed); invalid['requiredClasses'].append(name)
            with self.subTest(name=name), self.assertRaises(ValueError): runtime.validate_profile(invalid, 'geometry')

    def test_json_rejects_duplicate_nonfinite_and_oversize_inputs(self):
        path = self.root / 'data.json'
        for text in ('{"x":1,"x":2}', '{"x":NaN}', '{"x":Infinity}', '{"x":1e999}', '{'):
            path.write_text(text)
            with self.subTest(text=text), self.assertRaises(ValueError): runtime.read_json(path)
        path.write_text('{"x":1}')
        self.assertEqual({'x': 1}, runtime.read_json(path))
        with self.assertRaises(ValueError): runtime.read_json(path, maximum=3)

    def test_complete_native_identity_envelope_is_admitted(self):
        self.assertEqual({'test': 1}, self.validate())

    def test_exact_checks_captures_and_data_cannot_be_omitted_or_added(self):
        for field in ('checks', 'screenshots', 'artifacts'):
            for alteration in ('missing', 'extra'):
                changed = deepcopy(self.receipt)
                if field == 'checks':
                    if alteration == 'missing': changed[field].pop(next(iter(changed[field])))
                    else: changed[field]['coverage_geometry_unregistered'] = {'passed': True}
                elif alteration == 'missing': changed[field].pop()
                else: changed[field].append(changed[field][0])
                with self.subTest(field=field, alteration=alteration), self.assertRaises(ValueError): self.validate(changed)
        changed = deepcopy(self.receipt); changed['checks']['coverage_geometry_scene']['passed'] = False
        with self.assertRaises(ValueError): self.validate(changed)

    def test_native_process_world_and_group_cannot_be_relabelled(self):
        changes = [('pid', 124), ('group', 'items'), ('workingDirectory', str(self.root / 'foreign')),
                   ('worldDirectory', str(self.root / 'foreign-world')), ('deobfuscatedEnvironment', True),
                   ('worldLoaded', False), ('worldRetired', False), ('returnedToMainMenu', False),
                   ('clientThreadId', 0), ('clientTicks', True), ('renderedFrames', 0), ('lastPhase', 'SCENE'),
                   ('framebuffer', {'width': 1, 'height': 1})]
        for field, value in changes:
            changed = deepcopy(self.receipt); changed['observed'][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(changed)

    def test_world_release_requires_native_stop_channel_close_and_queue_drain(self):
        for field, value in (('serverThreadId',11),('serverStoppedBeforeWorldRelease',False),
                             ('clientDrainThreadId',12),('channelOpenAfterDrain',True),
                             ('channelClosedAtFrame',101),('worldReleasedAtFrame',120)):
            changed=deepcopy(self.receipt); changed['observed']['shutdown'][field]=value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(changed)
        changed=deepcopy(self.receipt); del changed['observed']['shutdown']
        with self.assertRaises(ValueError): self.validate(changed)

    def test_actual_code_mod_sources_must_match_both_installed_artifacts(self):
        for field in ('codeSources', 'modSources'):
            for role in ('orthlib', 'probe'):
                changed = deepcopy(self.receipt); changed['observed'][field][role] = str(self.root / 'foreign.jar')
                with self.subTest(field=field, role=role), self.assertRaises(ValueError): self.validate(changed)

    def test_group_receipt_cannot_claim_owner_or_complete_matrix_qualification(self):
        for field in ('fullPackQualified', 'humanVisualAcceptance', 'physicalInput', 'ownerMigrationQualified',
                      'completeR3MatrixQualified', 'cclRemovalQualified'):
            changed = deepcopy(self.receipt); changed[field] = True
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(changed)

    def test_malformed_receipt_objects_fail_cleanly(self):
        with self.assertRaises(ValueError): self.validate([])
        for field in ('observed', 'declarations', 'checks'):
            changed = deepcopy(self.receipt); changed[field] = []
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(changed)

    def test_build_receipt_binds_exact_current_source_target_jdk_and_artifacts(self):
        sources = {'a.java': 'a' * 64}
        source = {'files': sources, 'digest': runtime.base.source_digest(sources)}
        candidates = [{'role': 'orthlib', 'sha256': 'b' * 64, 'bytes': 10}, {'role': 'probe', 'sha256': 'c' * 64, 'bytes': 20}]
        jdk = {'home': 'test', 'compiler': 'javac 26'}
        receipt = {'schema': 1, 'kind': 'orthlib-build', 'profile': 'coverage', 'status': 'passed', 'buildExitCode': 0,
                   'sourceUnchanged': True, 'testsBoundToBuild': True, 'source': source, 'sourceAfter': source,
                   'platform': self.plan['target'], 'jdk': jdk,
                   'artifacts': {'runtime': {'sha256': 'b' * 64, 'bytes': 10, 'fresh': True, 'executed': True},
                                 'coverage_probe': {'sha256': 'c' * 64, 'bytes': 20, 'fresh': True, 'executed': True}}}
        runtime.validate_build(receipt, self.plan['target'], jdk, sources, candidates)
        for field, value in (('profile', 'all'), ('status', 'failed'), ('buildExitCode', 1), ('sourceUnchanged', False),
                             ('testsBoundToBuild', False), ('sourceAfter', {}), ('jdk', {})):
            changed = deepcopy(receipt); changed[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                runtime.validate_build(changed, self.plan['target'], jdk, sources, candidates)
        for key in ('runtime', 'coverage_probe'):
            changed = deepcopy(receipt); changed['artifacts'][key]['fresh'] = False
            with self.subTest(key=key), self.assertRaises(ValueError):
                runtime.validate_build(changed, self.plan['target'], jdk, sources, candidates)
        with self.assertRaises(ValueError): runtime.validate_build(receipt, self.plan['target'], jdk, {}, candidates)
        changed = deepcopy(candidates); changed[1]['sha256'] = 'd' * 64
        with self.assertRaises(ValueError): runtime.validate_build(receipt, self.plan['target'], jdk, sources, changed)

    def write_outputs(self):
        profile = deepcopy(self.acceptance)
        for name in profile['screenshots']:
            path = self.root / 'evidence' / name; path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(png_bytes()); profile['captureShapes'][name] = [1, 1]
        path = self.root / 'evidence' / profile['artifacts'][0]
        path.parent.mkdir(); path.write_text('{"nativeCases":["one","two"]}')
        return profile

    def test_artifact_inventory_and_decoded_pixels_are_independent(self):
        profile = self.write_outputs()
        artifacts, images, records, captures = runtime.inspect_outputs(self.root, profile)
        self.assertEqual(['one', 'two'], artifacts['data/geometry-values.json']['nativeCases'])
        self.assertEqual((16, 32, 48, 255), images['screenshots/geometry-world.png'].pixel(0, 0))
        self.assertEqual((1, 2), (len(records), len(captures)))

    def test_extra_omitted_malformed_or_wrong_shape_output_rejects(self):
        profile = self.write_outputs()
        extra = self.root / 'evidence/data/extra.json'; extra.write_text('{}')
        with self.assertRaises(ValueError): runtime.inspect_outputs(self.root, profile)
        extra.unlink()
        target = self.root / 'evidence/screenshots/geometry-world.png'
        target.write_bytes(b'not a PNG')
        with self.assertRaises(ValueError): runtime.inspect_outputs(self.root, profile)
        target.write_bytes(png_bytes()); profile['captureShapes']['screenshots/geometry-world.png'] = [2, 1]
        with self.assertRaises(ValueError): runtime.inspect_outputs(self.root, profile)
        target.unlink()
        with self.assertRaises(ValueError): runtime.inspect_outputs(self.root, profile)

    def test_evidence_paths_cannot_escape(self):
        foreign = self.root / 'foreign.json'; foreign.write_text('{}')
        (self.root / 'evidence').mkdir()
        for name in ('../foreign.json', str(foreign)):
            with self.subTest(name=name), self.assertRaises(ValueError): runtime.evidence_file(self.root, name)

    def test_probe_namespace_and_metadata_are_exclusive(self):
        probe = self.root / 'probe.jar'
        def write(extra=None, modid='orthlib_coverage_probe'):
            with zipfile.ZipFile(probe, 'w') as archive:
                archive.writestr('dev/orthlib/verification/coverage/CoverageProbeMod.class', b'fixture')
                archive.writestr('dev/orthlib/verification/r3/GeometryCases.class', b'fixture')
                archive.writestr('mcmod.info', json.dumps([{'modid': modid}]))
                if extra: archive.writestr(extra, b'foreign')
        write(); runtime.inspect_probe(probe)
        for extra in ('dev/orthlib/OrthLib.class', 'dev/orthlib/verification/mesh/MeshProbeMod.class',
                      'net/minecraft/client/renderer/chunk/RenderChunk.class', 'foreign/Foo.class'):
            write(extra)
            with self.subTest(extra=extra), self.assertRaises(ValueError): runtime.inspect_probe(probe)
        write(modid='orthlib_mesh_probe')
        with self.assertRaises(ValueError): runtime.inspect_probe(probe)

    def test_class_log_requires_selected_fixture_and_excludes_optional_owners(self):
        path = self.root / 'classes.log'
        names = ['dev.orthlib.OrthLib', 'dev.orthlib.verification.coverage.CoverageProbeMod',
                 'dev.orthlib.verification.coverage.CoverageContext', *self.acceptance['requiredClasses']]
        def write(values): path.write_text('\n'.join('[class,load] ' + name + ' source: fixture.jar' for name in values))
        write(names); runtime.inspect_class_loads(path, self.acceptance)
        write(names[:-1])
        with self.assertRaises(ValueError): runtime.inspect_class_loads(path, self.acceptance)
        for extra in ('com.cleanroommc.modularui.Widget', 'gregtech.SomeOwner', 'codechicken.lib.CCL',
                      'io.github.opencubicchunks.SomeOwner'):
            write([*names, extra])
            with self.subTest(extra=extra), self.assertRaises(ValueError): runtime.inspect_class_loads(path, self.acceptance)

    def launch_fixture(self):
        run = self.root / 'launch-fixture'; (run / 'evidence').mkdir(parents=True)
        library = {'path': str(self.root / 'native.jar'), 'bytes': 10, 'sha256': 'd' * 64}
        cache = {'schema': 1, 'target': self.plan['target'], 'userdev': False, 'mainClass': runtime.base.MAIN_CLASS,
                 'libraries': [library], 'nativeInputs': [], 'officialMetadata': library, 'referenceManifest': library,
                 'assetIndexInput': library, 'assetObjects': [], 'nativeDirectory': str(self.root / 'natives'),
                 'assetsDirectory': str(self.root / 'assets'), 'assetIndex': '1.12'}
        candidates = [{'role': 'orthlib', 'path': str(self.root / 'root.jar'), 'bytes': 11, 'sha256': 'b' * 64},
                      {'role': 'probe', 'path': str(self.root / 'coverage-probe.jar'), 'bytes': 12, 'sha256': 'c' * 64}]
        installed = [{**row, 'path': str(run / 'client/mods' / Path(row['path']).name)} for row in candidates]
        plan = {'group': 'geometry', 'target': self.plan['target'], 'capabilityProfile': self.acceptance,
                'qualificationScope': self.acceptance['scope'], 'bootstrap': self.plan['bootstrap'], 'timeoutSeconds': 600,
                'argumentFile': {'path': str(run / 'evidence/java.args')}, 'java': {'home': str(self.root / 'jdk')},
                'candidateArtifacts': candidates, 'installedArtifacts': installed, 'classpath': [library],
                'runtimeInputs': runtime.base.immutable_runtime_inputs(cache, 'client'),
                'sourceInputs': {'a.java': 'a' * 64}, 'runtimeManifest': {'path': str(self.root / 'runtime.json'), 'bytes': 1, 'sha256': 'e' * 64},
                'configuration': [{'path': str(run / 'client/config/forge_early.cfg')}, {'path': str(run / 'client/options.txt')}]}
        plan['argv'] = [str(self.root / f'jdk/bin/java{runtime._EXE}'), '@' + str(run / 'evidence/java.args')]
        plan['inputFingerprint'] = runtime.base.source_digest({'source': plan['sourceInputs'], 'target': plan['target'],
            'installed': installed, 'runtime': plan['runtimeManifest'], 'configuration': plan['configuration'], 'profile': self.acceptance})
        (run / 'evidence/java.args').write_text(runtime.expected_arguments(run, plan, cache, self.target), encoding='utf-8')
        return run, plan, cache

    def test_launch_reconstruction_binds_all_execution_inputs(self):
        run, plan, cache = self.launch_fixture()
        runtime.validate_launch_binding(run, plan, self.acceptance, cache, self.target)
        mutations = [lambda p: p.pop('capabilityProfile'), lambda p: p['argv'].__setitem__(0, 'foreign-java.exe'),
                     lambda p: p['argv'].__setitem__(1, '@foreign.args'), lambda p: p.__setitem__('inputFingerprint', '0' * 64),
                     lambda p: p['installedArtifacts'][0].__setitem__('sha256', '0' * 64),
                     lambda p: p['installedArtifacts'][0].__setitem__('path', str(self.root / 'foreign.jar')),
                     lambda p: p.__setitem__('classpath', []), lambda p: p.__setitem__('runtimeInputs', []),
                     lambda p: p.__setitem__('configuration', []), lambda p: p.__setitem__('timeoutSeconds', 901)]
        for index, mutate in enumerate(mutations):
            changed = deepcopy(plan); mutate(changed)
            with self.subTest(index=index), self.assertRaises(ValueError):
                runtime.validate_launch_binding(run, changed, self.acceptance, cache, self.target)
        args_path = run / 'evidence/java.args'
        args_path.write_text(args_path.read_text().replace('"960"', '"640"'))
        with self.assertRaises(ValueError): runtime.validate_launch_binding(run, plan, self.acceptance, cache, self.target)

    def test_captured_log_text_remains_bound_to_its_original_bytes(self):
        path = self.root / 'log.txt'; path.write_text('original native log')
        captured = runtime.CapturedText(path, 100)
        path.write_text('replacement')
        self.assertEqual('original native log', captured.read_text())
        with self.assertRaises(ValueError): runtime.base.verify_record(captured.record)
        with self.assertRaises(ValueError): runtime.CapturedText(path, 3)

    def test_collection_rejects_receipt_launch_or_log_mutation_during_oracle(self):
        run = self.root / 'collect-fixture'; (run / 'evidence').mkdir(parents=True)
        game = run / 'client'; world = game / 'saves/world'; world.mkdir(parents=True)
        (world / 'level.dat').write_bytes(b'world')
        plan = {'state': 'exited', 'launcherExitCode': 0, 'group': 'geometry', 'profile': 'coverage-geometry',
                'gameDirectory': str(game), 'expectedWorldDirectory': str(world), 'runtimeInputs': [],
                'target': self.plan['target'], 'inputFingerprint': 'a' * 64, 'buildReceiptSnapshot': {},
                'sourceArchive': {}, 'candidateArtifacts': [], 'installedArtifacts': [], 'runtimeManifest': {}}
        paths = [run / 'launch.json', run / 'evidence/receipt.json', run / 'process.log',
                 game / 'class-load.log', game / 'native-libraries.log']
        for mutation in [None, *range(len(paths)), 'owner']:
            paths[0].write_text(json.dumps(plan)); paths[1].write_text(json.dumps(self.receipt))
            for path in paths[2:]: path.write_text('stable captured log')
            output = run / 'evidence/collection.json'
            if output.exists(): output.unlink()
            def validate(*ignored):
                if type(mutation) is int: paths[mutation].write_text('changed after validation')
                owner = self.receipt['observed']['clientThreadId'] + (1 if mutation == 'owner' else 0)
                return {'cases': self.acceptance['cases'], 'clientThreadId': owner}
            with (patch.object(runtime.base, 'run_path', return_value=run),
                  patch.object(runtime, 'verify_plan'), patch.object(runtime, 'profile', return_value=self.acceptance),
                  patch.object(runtime, 'validate_receipt', return_value={}),
                  patch.object(runtime, 'inspect_outputs', return_value=({}, {}, [], [])),
                  patch.object(runtime, 'module', return_value=SimpleNamespace(validate=validate)),
                  patch.object(runtime.base, 'loaded_runtime_sources', return_value={}),
                  patch.object(runtime.base, 'inspect_runtime_log', return_value={'fatalFailureMarkers': 0}),
                  patch.object(runtime, 'inspect_class_loads', return_value={}),
                  patch.object(runtime.base, 'inspect_native_loads', return_value={'loadedLibraries': []})):
                if mutation is None:
                    runtime.collect(SimpleNamespace(run_id='collect-fixture'))
                    result = json.loads(output.read_text())
                    self.assertEqual('passed', result['status'])
                    self.assertEqual(runtime.base.describe(paths[2]), {key: result['log'][key] for key in ('path', 'bytes', 'sha256')})
                else:
                    with self.subTest(mutation=mutation), self.assertRaises(ValueError):
                        runtime.collect(SimpleNamespace(run_id='collect-fixture'))
                    self.assertFalse(output.exists())


if __name__ == '__main__':
    unittest.main()
