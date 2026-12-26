import argparse
from copy import deepcopy
import importlib.util
import json
from pathlib import Path
import struct
import tempfile
import unittest
from unittest.mock import patch
import zipfile
import zlib
from test_native_costs import costs_fixture

SPEC = importlib.util.spec_from_file_location('orthlib_mesh_runtime_test', Path(__file__).with_name('runtime.py'))
runtime = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(runtime)


class MeshToolsTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix='orthlib-mesh-tools-')
        self.root = Path(self.directory.name).resolve()
        self.target = runtime.base.load_target(runtime.ROOT)
        self.plan = {'runId': 'fixture', 'scenario': 'client', 'inputFingerprint': 'a' * 64,
                     'target': runtime.base.target_identity(runtime.ROOT, self.target),
                     'bootstrap': 'official-cleanroom-foundation-client', 'launcherPid': 100,
                     'gameDirectory': str(self.root / 'client'),
                     'expectedWorldDirectory': str(self.root / 'client/saves/orthlib-mesh-fixture'),
                     'installedArtifacts': [{'role': 'orthlib', 'path': str(self.root / 'client/mods/root.jar')},
                                            {'role': 'probe', 'path': str(self.root / 'client/mods/probe.jar')}]}
        sources = {entry['role']: entry['path'] for entry in self.plan['installedArtifacts']}
        self.receipt = {'schema': 1, 'runId': 'fixture', 'scenario': 'client', 'inputFingerprint': 'a' * 64,
                        'targetId': self.target['id'], 'platform': self.plan['target'], 'status': 'passed', 'errors': [],
                        'java': self.target['java']['runtimeVersion'].split('+')[0],
                        'javaRuntimeVersion': self.target['java']['runtimeVersion'], 'javaVendor': self.target['java']['vendor'],
                        'cleanroom': self.target['cleanroom']['version'], 'lwjgl': self.target['lwjgl']['version'],
                        'declarations': {'mapping': 'SRG', 'bootstrap': self.plan['bootstrap']},
                        'observed': {'pid': 100, 'workingDirectory': self.plan['gameDirectory'],
                                     'deobfuscatedEnvironment': False, 'codeSources': sources, 'modSources': sources,
                                     'lwjglRuntimeVersion': '3.4.3-snapshot',
                                     'worldLoaded': True, 'returnedToMainMenu': True,
                                     'worldDirectory': self.plan['expectedWorldDirectory'],
                                     'clientThreadId': 10, 'workerThreadId': 11,
                                     'capturedRequestId': 1, 'currentRequestId': 2, 'publishedRequestId': 2,
                                     'stalePreparations': 3, 'stalePublications': 0,
                                     'createdVbos': 2, 'deletedVbos': 2, 'liveVbos': 0,
                                     'atlasGenerationBefore': 0, 'atlasGenerationAfter': 1,
                                     'liveBlockReads': 10, 'liveLightReads': 20, 'uploadedBytes': 672},
                        'checks': {name: {'passed': True} for name in runtime.profile()['checks']},
                        'screenshots': runtime.profile()['screenshots'], 'fullPackQualified': False,
                        'humanVisualAcceptance': False}
        attempts = []
        for request in range(1, 8):
            published = request in (1, 3, 5)
            generation = 1 if request <= 4 else 2
            row = {'request': request, 'worldIncarnation': 1, 'atlasGeneration': generation,
                   'captureThread': 10, 'workerThread': 11 if request % 2 else 12,
                   'publicationThread': 10 if published else 0,
                   'publicationRequest': request if published else 0,
                   'publicationIncarnation': 1 if published else 0,
                   'publicationGeneration': generation if published else 0,
                   'held': request in (2, 4, 7), 'cpuComplete': True, 'returned': True, 'published': published,
                   'blockReads': 5000, 'lightReads': 64, 'ownerReads': 0, 'otherReads': 0,
                   'modelCalls': 21, 'machineCalls': 7, 'overlayCalls': 7, 'plateCalls': 7,
                   'rejectedSelections': 0, 'workerGlContextAbsent': True,
                   'directInitial': self.direct('Written'), 'directAfterInvalidation': None,
                   'exceptionCleanup': self.direct('Exception') if request == 1 else None,
                   'exceptionRecovery': self.direct('Written') if request == 1 else None,
                   'aoColorDifferences': 4 if request == 1 else 0}
            if request in (2, 4, 7):
                reason = {2: 'REQUEST_CHANGED', 4: 'ATLAS_CHANGED', 7: 'WORLD_CHANGED'}[request]
                row['directAfterInvalidation'] = self.direct('Rejected', reason)
            elif request == 6:
                row['directAfterInvalidation'] = self.direct('Invalidated', 'REQUEST_CHANGED')
            attempts.append(row)
        self.receipt['observed'].update(attempts=attempts, ownedWorkerThreadIds=[11, 12],
            capturedRequestId=2, currentRequestId=5, publishedRequestId=5, retiredRequestId=7,
            atlasGenerationBefore=1, atlasGenerationAfter=2, createdVbos=4, deletedVbos=4,
            machineBodyQuads=6, overlayQuads=1, plateQuads=6, directWrittenVertices=24,
            aoColorDifferences=4, liveBlockReads=5000, liveLightReads=64, litVertices=32,
            nativeModelCalls=21, nativeMachineCalls=7, nativeOverlayCalls=7, nativePlateCalls=7,
            nativeMachineVertices=24, nativePlateVertices=24, nativeOverlayBytes=112,
            plansCreated=6, plansRetired=6, livePlans=0)
        costs_fixture(self.receipt['observed'])

    @staticmethod
    def direct(kind, reason=''):
        written = kind in ('Written', 'Invalidated')
        return {'kind': kind, 'reason': reason, 'vertices': 24 if written else 0,
                'beforeVertices': 4, 'afterVertices': 28 if written else 4,
                'beforeBytes': 112, 'afterBytes': 784 if written else 112,
                'sentinelUnchanged': True, 'allBytesUnchanged': not written, 'hostFinalized': True,
                'hostReset': True, 'callbackFired': kind in ('Exception', 'Invalidated'),
                'injectedCaught': kind == 'Exception', 'actualNativeTaskFinished': kind in ('Rejected', 'Invalidated')}

    def tearDown(self):
        self.directory.cleanup()

    def validate(self, receipt=None):
        return runtime.validate_receipt(self.plan, receipt or self.receipt, self.target)

    def test_complete_receipt_admitted_with_numeric_lifecycle(self):
        summary = self.validate()
        self.assertEqual(3, summary['stalePreparations'])
        self.assertEqual(0, summary['liveVbos'])
        self.assertNotEqual(summary['clientThreadId'], summary['workerThreadId'])

    def test_check_inventory_must_be_exact_and_all_passed(self):
        for change in ('missing', 'extra', 'failed'):
            receipt = deepcopy(self.receipt)
            if change == 'missing': receipt['checks'].pop('mesh_world_retired')
            elif change == 'extra': receipt['checks']['unexpected'] = {'passed': True}
            else: receipt['checks']['mesh_uploaded_vbo']['passed'] = False
            with self.subTest(change=change), self.assertRaises(ValueError): self.validate(receipt)

    def test_wrong_process_world_or_code_source_is_rejected(self):
        for field, value in [('pid', 101), ('worldDirectory', str(self.root / 'foreign-world')),
                             ('workingDirectory', str(self.root / 'foreign')), ('deobfuscatedEnvironment', True)]:
            receipt = deepcopy(self.receipt)
            receipt['observed'][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(receipt)
        receipt = deepcopy(self.receipt)
        receipt['observed']['codeSources']['probe'] = str(self.root / 'other.jar')
        with self.assertRaises(ValueError): self.validate(receipt)

    def test_stale_and_retirement_observations_cannot_be_excused_by_checks(self):
        invalid = [('capturedRequestId', 5), ('publishedRequestId', 1), ('stalePreparations', 2),
                   ('stalePublications', 1), ('deletedVbos', 1), ('liveVbos', 1), ('createdVbos', 0),
                   ('workerThreadId', 10), ('atlasGenerationAfter', 0), ('liveBlockReads', 0),
                   ('liveLightReads', 0), ('uploadedBytes', 0), ('worldLoaded', False), ('returnedToMainMenu', False)]
        for field, value in invalid:
            receipt = deepcopy(self.receipt)
            receipt['observed'][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(receipt)

    def test_seven_attempt_inventory_and_summary_reconciliation(self):
        for change in ('missing', 'extra', 'reordered', 'duplicate', 'foreign-worker', 'summary', 'retired'):
            receipt = deepcopy(self.receipt)
            rows = receipt['observed']['attempts']
            if change == 'missing': rows.pop()
            elif change == 'extra': rows.append(deepcopy(rows[0]))
            elif change == 'reordered': rows.reverse()
            elif change == 'duplicate': rows[1] = deepcopy(rows[0])
            elif change == 'foreign-worker': receipt['observed']['ownedWorkerThreadIds'] = [13, 14]
            elif change == 'summary': receipt['observed']['nativeMachineCalls'] += 1
            else: receipt['observed']['retiredRequestId'] = 6
            with self.subTest(change=change), self.assertRaises(ValueError): self.validate(receipt)

    def test_native_attempt_thread_callback_and_lifecycle_evidence(self):
        invalid = [('request', 2), ('worldIncarnation', 2), ('atlasGeneration', 2), ('captureThread', 11),
                   ('workerThread', 13), ('publicationThread', 11), ('publicationRequest', 2),
                   ('publicationIncarnation', 2), ('publicationGeneration', 2), ('held', True),
                   ('cpuComplete', False), ('returned', False), ('published', False), ('blockReads', 0),
                   ('lightReads', 0), ('ownerReads', 900_000), ('otherReads', 1), ('modelCalls', 22),
                   ('machineCalls', 0), ('overlayCalls', 0), ('plateCalls', 0), ('rejectedSelections', 1),
                   ('workerGlContextAbsent', False), ('directInitial', None), ('exceptionCleanup', None),
                   ('aoColorDifferences', 0)]
        for field, value in invalid:
            receipt = deepcopy(self.receipt)
            receipt['observed']['attempts'][0][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(receipt)

    def test_each_stale_native_attempt_requires_its_actual_direct_result(self):
        for request in (2, 4, 6, 7):
            receipt = deepcopy(self.receipt)
            receipt['observed']['attempts'][request - 1]['directAfterInvalidation'] = None
            with self.subTest(request=request), self.assertRaises(ValueError): self.validate(receipt)
        for request in (2, 4, 7):
            receipt = deepcopy(self.receipt)
            receipt['observed']['attempts'][request - 1]['published'] = True
            with self.subTest(request=request), self.assertRaises(ValueError): self.validate(receipt)
        receipt = deepcopy(self.receipt)
        receipt['observed']['attempts'][3]['directAfterInvalidation']['reason'] = 'REQUEST_CHANGED'
        with self.assertRaises(ValueError): self.validate(receipt)

    def test_direct_borrowed_buffer_and_invalidation_outcomes(self):
        invalid = [('vertices', 0), ('afterVertices', 27), ('beforeBytes', 0), ('afterBytes', 783),
                   ('sentinelUnchanged', False), ('allBytesUnchanged', True), ('hostFinalized', False),
                   ('hostReset', False), ('callbackFired', False), ('actualNativeTaskFinished', False)]
        for field, value in invalid:
            receipt = deepcopy(self.receipt)
            receipt['observed']['attempts'][5]['directAfterInvalidation'][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(receipt)
        receipt = deepcopy(self.receipt)
        receipt['observed']['attempts'][1]['directAfterInvalidation']['afterVertices'] = 5
        with self.assertRaises(ValueError): self.validate(receipt)

    def test_exception_cleanup_allows_partial_output_but_preserves_host_ownership(self):
        receipt = deepcopy(self.receipt)
        exception = receipt['observed']['attempts'][0]['exceptionCleanup']
        exception.update(afterVertices=8, afterBytes=224, allBytesUnchanged=False)
        costs_fixture(receipt['observed'])
        self.validate(receipt)
        exception['injectedCaught'] = False
        with self.assertRaises(ValueError): self.validate(receipt)

    def test_exception_guard_recovery_requires_a_following_success(self):
        receipt = deepcopy(self.receipt)
        receipt['observed']['attempts'][0]['exceptionRecovery'] = None
        with self.assertRaises(ValueError): self.validate(receipt)
        receipt = deepcopy(self.receipt)
        receipt['observed']['attempts'][0]['exceptionRecovery'] = self.direct('Rejected', 'REQUEST_CHANGED')
        with self.assertRaises(ValueError): self.validate(receipt)
        receipt = deepcopy(self.receipt)
        receipt['observed']['attempts'][1]['exceptionRecovery'] = self.direct('Written')
        with self.assertRaises(ValueError): self.validate(receipt)

    def test_plan_retirement_and_booleans_are_independent_numeric_evidence(self):
        for field, value in [('plansCreated', 0), ('plansCreated', 7), ('plansRetired', 3), ('livePlans', 1),
                             ('directWrittenVertices', 23), ('nativeModelCalls', True), ('litVertices', 0),
                             ('machineBodyQuads', 5), ('overlayQuads', 0), ('plateQuads', 5)]:
            receipt = deepcopy(self.receipt)
            receipt['observed'][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(receipt)
        for field in ('request', 'workerThread', 'modelCalls', 'publicationThread', 'aoColorDifferences'):
            receipt = deepcopy(self.receipt)
            receipt['observed']['attempts'][0][field] = True
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(receipt)

    def test_native_uploaded_machine_plate_and_overlay_counts_are_exact(self):
        for field, expected in [('nativeMachineVertices', 24), ('nativePlateVertices', 24),
                                ('nativeOverlayBytes', 112)]:
            for value in (None, True, 0, expected - 1, expected + 1):
                receipt = deepcopy(self.receipt)
                receipt['observed'][field] = value
                with self.subTest(field=field, value=value), self.assertRaises(ValueError): self.validate(receipt)
    def test_boolean_values_are_not_admitted_as_numeric_evidence(self):
        for field in ('clientThreadId', 'workerThreadId', 'capturedRequestId', 'currentRequestId', 'publishedRequestId',
                      'stalePreparations', 'stalePublications', 'createdVbos', 'deletedVbos', 'liveVbos',
                      'atlasGenerationBefore', 'atlasGenerationAfter', 'liveBlockReads', 'liveLightReads', 'uploadedBytes'):
            receipt = deepcopy(self.receipt)
            receipt['observed'][field] = True
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(receipt)

    def test_missing_capture_or_overstated_scope_is_rejected(self):
        receipt = deepcopy(self.receipt)
        receipt['screenshots'] = receipt['screenshots'][:1]
        with self.assertRaises(ValueError): self.validate(receipt)
        receipt = deepcopy(self.receipt)
        receipt['fullPackQualified'] = True
        with self.assertRaises(ValueError): self.validate(receipt)

    def test_failed_process_cannot_collect(self):
        run = self.root / 'run'
        run.mkdir()
        (run / 'launch.json').write_text(json.dumps({'state': 'exited', 'launcherExitCode': 1}))
        with patch.object(runtime.base, 'run_path', return_value=run), self.assertRaises(ValueError):
            runtime.collect(argparse.Namespace(run_id='fixture'))

    def test_prepare_rebinds_exact_processor_flag_and_argument_hash(self):
        run = self.root / 'prepared'
        (run / 'evidence').mkdir(parents=True)
        (run / 'client').mkdir()
        argument_file = run / 'evidence/java.args'
        argument_file.write_text('"-Xmx2G"\n')
        plan = {'argumentFile': runtime.base.describe(argument_file), 'gameDirectory': str(run / 'client')}
        (run / 'launch.json').write_text(json.dumps(plan))
        with patch.object(runtime.base, 'prepare'), patch.object(runtime.base, 'run_path', return_value=run):
            runtime.prepare(argparse.Namespace(run_id='fixture'))
        updated = json.loads((run / 'launch.json').read_text())
        self.assertEqual(2, updated['activeProcessorCount'])
        self.assertEqual(runtime.base.describe(argument_file), updated['argumentFile'])
        self.assertTrue(argument_file.read_text().startswith('"-XX:ActiveProcessorCount=2"\n'))
        self.assertEqual(str(run / 'client/saves/orthlib-mesh-fixture'), updated['expectedWorldDirectory'])
        runtime.verify_cost_registration(run, updated)
        self.assertEqual(runtime.base.describe(runtime.COST_REGISTRATION), updated['nativeCostRegistration'])

    def test_native_cost_registration_and_retained_copy_are_hash_bound(self):
        run = self.root / 'registered'
        (run / 'evidence').mkdir(parents=True)
        registration = self.root / 'registration.md'
        registration.write_text('registered before execution\n')
        retained = run / 'evidence/r2-native-costs-registration.md'
        retained.write_bytes(registration.read_bytes())
        plan = {'nativeCostRegistration': runtime.base.describe(registration),
                'nativeCostRegistrationCopy': runtime.base.describe(retained)}
        with patch.object(runtime, 'COST_REGISTRATION', registration):
            runtime.verify_cost_registration(run, plan)
            retained.write_text('altered after preparation\n')
            with self.assertRaises(ValueError): runtime.verify_cost_registration(run, plan)
            retained.write_bytes(registration.read_bytes())
            registration.write_text('registration changed\n')
            with self.assertRaises(ValueError): runtime.verify_cost_registration(run, plan)

    @staticmethod
    def classfile(name):
        def utf8(value):
            data = value.encode('utf-8')
            return b'\x01' + struct.pack('>H', len(data)) + data
        # Minimal public abstract class: Java 26 header, names, Object superclass.
        return (struct.pack('>IHHH', 0xcafebabe, 0, 70, 5) + utf8(name) + b'\x07\x00\x01'
                + utf8('java/lang/Object') + b'\x07\x00\x03'
                + struct.pack('>HHHHHHH', 0x0421, 2, 4, 0, 0, 0, 0))

    def candidate(self, name, classes, modid=None):
        path = self.root / name
        with zipfile.ZipFile(path, 'w') as archive:
            for class_name in classes:
                archive.writestr(class_name + '.class', self.classfile(class_name))
            if modid is not None:
                archive.writestr('mcmod.info', json.dumps([{'modid': modid}]))
        return path

    def test_mesh_archive_identity_is_admitted_during_preparation(self):
        root = self.candidate('orthlib-fixture.jar', ['dev/orthlib/OrthLib'], 'orthlib')
        probe = self.candidate('orthlib-fixture-mesh-probe.jar',
                               ['dev/orthlib/verification/mesh/MeshProbeMod'], 'orthlib_mesh_probe')
        library = self.root / 'runtime-input.jar'
        library.write_bytes(b'synthetic runtime input; never launched')
        library_record = runtime.base.describe(library)
        manifest = self.root / 'runtime.json'
        runtime.base.write(manifest, {'schema': 1, 'userdev': False, 'target': self.plan['target'],
            'mainClass': runtime.base.MAIN_CLASS, 'libraries': [dict(library_record, coordinate='fixture:runtime:1')],
            'nativeInputs': [], 'officialMetadata': library_record, 'referenceManifest': library_record,
            'assetIndexInput': library_record, 'assetObjects': [], 'nativeDirectory': str(self.root / 'natives'),
            'assetsDirectory': str(self.root / 'assets'), 'assetIndex': 'fixture'})
        source = 'verification/mesh_native/profile.json'
        sources = {source: runtime.base.digest(runtime.ROOT / source)}
        args = argparse.Namespace(run_id='prepared', runtime=manifest, candidate=root, probe=probe,
                                  java_home=None, timeout=60)
        # The real bootstrap preparation copies/hashes both archives, validates their
        # classes and records the source snapshot. JDK process execution is stubbed.
        with patch.object(runtime.base, 'RUNS', self.root / 'runs'), \
                patch.object(runtime.base, 'source_inputs', return_value=sources), \
                patch.object(runtime.base, 'verify_jdk', return_value={'home': str(self.root / 'jdk')}):
            runtime.prepare(args)
        run = self.root / 'runs/prepared'
        plan = runtime.base.read(run / 'launch.json')
        self.assertEqual(runtime.profile(), plan['capabilityProfile'])
        self.assertEqual(runtime.base.digest(probe), plan['installedArtifacts'][1]['sha256'])
        self.assertEqual(runtime.base.describe(run / 'evidence/java.args'), plan['argumentFile'])
        self.assertEqual(str(run / 'client/saves/orthlib-mesh-prepared'), plan['expectedWorldDirectory'])
        with zipfile.ZipFile(run / 'evidence/source-snapshot.zip') as archive:
            self.assertEqual([source], archive.namelist())

    def test_non_mesh_or_mixed_archive_cannot_enter_preparation(self):
        entry = 'dev/orthlib/verification/mesh/MeshProbeMod'
        variants = [(['dev/orthlib/verification/platform/PlatformProbeMod'], 'orthlib_mesh_probe'),
                    ([entry, 'dev/orthlib/OrthLib'], 'orthlib_mesh_probe'),
                    ([entry], 'orthlib_platform_probe'), ([entry], None)]
        for index, (classes, modid) in enumerate(variants):
            path = self.candidate(f'wrong-{index}-mesh-probe.jar', classes, modid)
            with self.subTest(index=index), self.assertRaises((ValueError, KeyError)):
                runtime.base.inspect_candidate(path, 'probe', self.target)

    def test_shared_launcher_uses_specialized_mesh_plan_admission(self):
        self.assertIs(runtime.verify_plan, runtime.base.verify_plan)
        run = self.root / 'launch'
        run.mkdir()
        runtime.base.write(run / 'launch.json', {'state': 'prepared', 'scenario': 'client', 'profile': 'platform'})
        with patch.object(runtime.base, 'run_path', return_value=run), \
                patch.object(runtime, '_installed_verify_plan'), \
                patch.object(runtime.base.subprocess, 'Popen') as process:
            with self.assertRaisesRegex(ValueError, 'plan/profile/world ownership'):
                runtime.launch(argparse.Namespace(run_id='launch'))
        process.assert_not_called()

    def test_native_entrypoints_required_and_optional_classes_rejected(self):
        path = self.root / 'classes.log'
        root = '[info][class,load] dev.orthlib.OrthLib source: root.jar\n'
        probe = '[info][class,load] dev.orthlib.verification.mesh.MeshProbeMod source: probe.jar\n'
        api = ('[info][class,load] dev.orthlib.api.mesh.MeshDefinition source: root.jar\n'
               '[info][class,load] dev.orthlib.client.mesh.MeshPlan source: root.jar\n')
        path.write_text(root)
        with self.assertRaises(ValueError): runtime.inspect_class_loads(path)
        path.write_text(root + probe)
        with self.assertRaises(ValueError): runtime.inspect_class_loads(path)
        path.write_text(root + probe + api)
        self.assertTrue(runtime.inspect_class_loads(path)['optionalMuiAbsent'])
        path.write_text(root + probe + api + '[info][class,load] com.cleanroommc.modularui.Test source: mui.jar\n')
        with self.assertRaises(ValueError): runtime.inspect_class_loads(path)

    def test_complete_png_and_corruption_checks(self):
        def mesh(kind, payload):
            return struct.pack('>I', len(payload)) + kind + payload + struct.pack('>I', zlib.crc32(kind + payload) & 0xffffffff)
        header = struct.pack('>IIBBBBB', 960, 540, 8, 2, 0, 0, 0)
        data = (b'\x89PNG\r\n\x1a\n' + mesh(b'IHDR', header)
                + mesh(b'IDAT', zlib.compress(bytes(540 * (1 + 960 * 3)))) + mesh(b'IEND', b''))
        self.assertEqual((960, 540), runtime.screenshot_shape(data))
        with self.assertRaises(ValueError): runtime.screenshot_shape(data[:-1])
        changed = bytearray(data)
        changed[35] ^= 1
        with self.assertRaises(ValueError): runtime.screenshot_shape(bytes(changed))


if __name__ == '__main__':
    unittest.main()
