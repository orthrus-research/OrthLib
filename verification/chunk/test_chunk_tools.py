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

SPEC = importlib.util.spec_from_file_location('orthlib_chunk_runtime_test', Path(__file__).with_name('runtime.py'))
runtime = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(runtime)


class ChunkToolsTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory(prefix='orthlib-chunk-tools-')
        self.root = Path(self.directory.name).resolve()
        self.target = runtime.base.load_target(runtime.ROOT)
        self.plan = {'runId': 'fixture', 'scenario': 'client', 'inputFingerprint': 'a' * 64,
                     'target': runtime.base.target_identity(runtime.ROOT, self.target),
                     'bootstrap': 'official-cleanroom-foundation-client', 'launcherPid': 100,
                     'gameDirectory': str(self.root / 'client'),
                     'expectedWorldDirectory': str(self.root / 'client/saves/orthlib-chunk-fixture'),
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
            if change == 'missing': receipt['checks'].pop('chunk_world_retired')
            elif change == 'extra': receipt['checks']['unexpected'] = {'passed': True}
            else: receipt['checks']['chunk_uploaded_vbo']['passed'] = False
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
        invalid = [('capturedRequestId', 2), ('publishedRequestId', 1), ('stalePreparations', 2),
                   ('stalePublications', 1), ('deletedVbos', 1), ('liveVbos', 1), ('createdVbos', 0),
                   ('workerThreadId', 10), ('atlasGenerationAfter', 0), ('liveBlockReads', 0),
                   ('liveLightReads', 0), ('uploadedBytes', 0), ('worldLoaded', False), ('returnedToMainMenu', False)]
        for field, value in invalid:
            receipt = deepcopy(self.receipt)
            receipt['observed'][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(receipt)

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
        self.assertEqual(str(run / 'client/saves/orthlib-chunk-fixture'), updated['expectedWorldDirectory'])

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

    def test_chunk_archive_identity_is_admitted_during_preparation(self):
        root = self.candidate('orthlib-fixture.jar', ['dev/orthlib/OrthLib'], 'orthlib')
        probe = self.candidate('orthlib-fixture-chunk-probe.jar',
                               ['dev/orthlib/verification/chunk/ChunkProbeMod'], 'orthlib_chunk_probe')
        library = self.root / 'runtime-input.jar'
        library.write_bytes(b'synthetic runtime input; never launched')
        library_record = runtime.base.describe(library)
        manifest = self.root / 'runtime.json'
        runtime.base.write(manifest, {'schema': 1, 'userdev': False, 'target': self.plan['target'],
            'mainClass': runtime.base.MAIN_CLASS, 'libraries': [dict(library_record, coordinate='fixture:runtime:1')],
            'nativeInputs': [], 'officialMetadata': library_record, 'referenceManifest': library_record,
            'assetIndexInput': library_record, 'assetObjects': [], 'nativeDirectory': str(self.root / 'natives'),
            'assetsDirectory': str(self.root / 'assets'), 'assetIndex': 'fixture'})
        source = 'verification/chunk/profile.json'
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
        self.assertEqual(str(run / 'client/saves/orthlib-chunk-prepared'), plan['expectedWorldDirectory'])
        with zipfile.ZipFile(run / 'evidence/source-snapshot.zip') as archive:
            self.assertEqual([source], archive.namelist())

    def test_non_chunk_or_mixed_archive_cannot_enter_preparation(self):
        entry = 'dev/orthlib/verification/chunk/ChunkProbeMod'
        variants = [(['dev/orthlib/verification/platform/PlatformProbeMod'], 'orthlib_chunk_probe'),
                    ([entry, 'dev/orthlib/OrthLib'], 'orthlib_chunk_probe'),
                    ([entry], 'orthlib_platform_probe'), ([entry], None)]
        for index, (classes, modid) in enumerate(variants):
            path = self.candidate(f'wrong-{index}-chunk-probe.jar', classes, modid)
            with self.subTest(index=index), self.assertRaises((ValueError, KeyError)):
                runtime.base.inspect_candidate(path, 'probe', self.target)

    def test_shared_launcher_uses_specialized_chunk_plan_admission(self):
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
        probe = '[info][class,load] dev.orthlib.verification.chunk.ChunkProbeMod source: probe.jar\n'
        path.write_text(root)
        with self.assertRaises(ValueError): runtime.inspect_class_loads(path)
        path.write_text(root + probe)
        self.assertTrue(runtime.inspect_class_loads(path)['optionalMuiAbsent'])
        path.write_text(root + probe + '[info][class,load] com.cleanroommc.modularui.Test source: mui.jar\n')
        with self.assertRaises(ValueError): runtime.inspect_class_loads(path)

    def test_complete_png_and_corruption_checks(self):
        def chunk(kind, payload):
            return struct.pack('>I', len(payload)) + kind + payload + struct.pack('>I', zlib.crc32(kind + payload) & 0xffffffff)
        header = struct.pack('>IIBBBBB', 960, 540, 8, 2, 0, 0, 0)
        data = (b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', header)
                + chunk(b'IDAT', zlib.compress(bytes(540 * (1 + 960 * 3)))) + chunk(b'IEND', b''))
        self.assertEqual((960, 540), runtime.screenshot_shape(data))
        with self.assertRaises(ValueError): runtime.screenshot_shape(data[:-1])
        changed = bytearray(data)
        changed[35] ^= 1
        with self.assertRaises(ValueError): runtime.screenshot_shape(bytes(changed))


if __name__ == '__main__':
    unittest.main()
