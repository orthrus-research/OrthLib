"""Synthetic contract checks for the bounded native-scene cost receipt."""
from copy import deepcopy
import importlib.util
from pathlib import Path
import unittest


SPEC = importlib.util.spec_from_file_location('orthlib_mesh_costs_test', Path(__file__).with_name('costs.py'))
costs = importlib.util.module_from_spec(SPEC)
assert SPEC.loader is not None
SPEC.loader.exec_module(costs)


def _duration(wall=400, cpu=300):
    return {'wallNanos': wall, 'cpuNanos': cpu}


def costs_fixture(observed):
    """Add valid synthetic cost evidence linked to existing legacy attempts.

    Only nativeCosts is changed. Outcomes are copied, as they would be in a
    serialized receipt: subsequent changes to legacy evidence must be reconciled.
    These values exercise validation and are not measured performance data.
    """
    bakes = []
    for generation in (1, 2):
        bakes.append({
            'atlasGeneration': generation,
            'phase': 'initial-observed-bake' if generation == 1 else 'reload-bake',
            'thread': observed['clientThreadId'], 'setup': _duration(),
            'plans': [{'component': component, 'quads': quads,
                       'packedPayloadBytes': quads * 112, 'duration': _duration()}
                      for component, quads in [('body', 6), ('overlay', 1), ('plate', 6)]]})
    rows = []
    for original in observed['attempts']:
        request = original['request']
        origin = request * 1_000_000_000
        published = original['published']
        row = {key: original[key] for key in
               ('request', 'worldIncarnation', 'atlasGeneration', 'captureThread', 'workerThread', 'held')}
        row.update(
            publicationThread=original['publicationThread'] if published else None,
            bufferScope='whole-native-chunk-all-layers',
            capturedAt=origin, workerEnteredAt=origin + 1_000,
            rebuildStartedAt=origin + 2_000, rebuildFinishedAt=origin + 10_000,
            workerReturnedAt=origin + 2_000_000,
            publicationEnteredAt=origin + 2_100_000 if published else None,
            publicationFinishedAt=origin + 2_110_000 if published else None,
            workerReturnToPublicationNanos=110_000 if published else None,
            postRebuildToPublicationNanos=2_100_000 if published else None,
            nativeRebuild=_duration(8_000, 6_000),
            adversarialHold=_duration(1_000_000, 100) if original['held'] else None,
            ownerPublicationCallback=_duration(8_000, 6_000) if published else None,
            nativeLayerBuffers=[
                {'layer': layer, 'vertices': used // 28, 'usedBytes': used, 'capacityBytes': 16_384}
                for layer, used in [('SOLID', observed['uploadedBytes']), ('CUTOUT_MIPPED', 0),
                                    ('CUTOUT', 112), ('TRANSLUCENT', 0)]],
            directCalls=[])
        calls = [(True, 'NORMAL', original['directInitial'])]
        if request == 1:
            calls.extend([(True, 'NORMAL', original['directInitial']),
                          (False, 'NORMAL', original['directInitial']),
                          (True, 'THROW', original['exceptionCleanup']),
                          (True, 'NORMAL', original['exceptionRecovery'])])
        elif request in (2, 4, 6, 7):
            calls.append((True, 'CANCEL_REQUEST' if request == 6 else 'NORMAL',
                          original['directAfterInvalidation']))
        for index, (smooth, mode, outcome) in enumerate(calls, 1):
            row['directCalls'].append({
                'call': index,
                'sequence': 'first-observed-direct' if request == 1 and index == 1 else 'subsequent-direct',
                'thread': original['workerThread'], 'smooth': smooth, 'mode': mode,
                'bufferScope': 'separate-mesh-only-host-buffer', 'requestedCapacityInts': 4096,
                'capacityBeforeBytes': 16_384, 'capacityAfterBytes': 16_384,
                'setup': _duration(), 'emission': _duration(), 'inspection': _duration(),
                'hostFinalizeReset': _duration(), 'outcome': deepcopy(outcome)})
        rows.append(row)
    observed['nativeCosts'] = {
        'schema': 1, 'clock': 'System.nanoTime-relative-nanoseconds',
        'cpuClock': 'ThreadMXBean.currentThreadCpuTime', 'cpuTimingEnabled': True,
        'bakes': bakes, 'attempts': rows}
    return observed['nativeCosts']


def _direct(kind, reason=''):
    written = kind in ('Written', 'Invalidated')
    return {'kind': kind, 'reason': reason, 'vertices': 24 if written else 0,
            'beforeVertices': 4, 'afterVertices': 28 if written else 4,
            'beforeBytes': 112, 'afterBytes': 784 if written else 112,
            'sentinelUnchanged': True, 'allBytesUnchanged': not written,
            'hostFinalized': True, 'hostReset': True,
            'callbackFired': kind in ('Exception', 'Invalidated'),
            'injectedCaught': kind == 'Exception',
            'actualNativeTaskFinished': kind in ('Rejected', 'Invalidated')}


def _linked_fixture():
    attempts = []
    for request in range(1, 8):
        published = request in (1, 3, 5)
        row = {'request': request, 'worldIncarnation': 1,
               'atlasGeneration': 1 if request <= 4 else 2,
               'captureThread': 10, 'workerThread': 11 if request % 2 else 12,
               'publicationThread': 10 if published else 0,
               'held': request in (2, 4, 7), 'published': published,
               'directInitial': _direct('Written'), 'directAfterInvalidation': None,
               'exceptionCleanup': _direct('Exception') if request == 1 else None,
               'exceptionRecovery': _direct('Written') if request == 1 else None}
        if request in (2, 4, 7):
            row['directAfterInvalidation'] = _direct(
                'Rejected', {2: 'REQUEST_CHANGED', 4: 'ATLAS_CHANGED', 7: 'WORLD_CHANGED'}[request])
        elif request == 6:
            row['directAfterInvalidation'] = _direct('Invalidated', 'REQUEST_CHANGED')
        attempts.append(row)
    observed = {'clientThreadId': 10, 'ownedWorkerThreadIds': [11, 12],
                'plansCreated': 6, 'uploadedBytes': 672, 'attempts': attempts}
    lifecycle = {'clientThreadId': 10, 'attempts': [
        {'case': case, **deepcopy(row)} for case, row in zip(costs.CASES, attempts, strict=True)]}
    costs_fixture(observed)
    return observed, lifecycle


class NativeCostsTest(unittest.TestCase):
    def setUp(self):
        self.observed, self.lifecycle = _linked_fixture()
        self.native = self.observed['nativeCosts']

    def validate(self):
        return costs.validate_costs(self.observed, self.lifecycle)

    def test_direct_phase_and_hold_sum_cannot_exceed_the_worker_hook_interval(self):
        row = self.native['attempts'][0]
        row['directCalls'][0]['emission']['wallNanos'] = row['workerReturnedAt'] - row['rebuildFinishedAt']
        with self.assertRaises(ValueError): self.validate()

    def reject_mutations(self, changes):
        for label, mutate in changes:
            with self.subTest(change=label):
                observed = deepcopy(self.observed)
                mutate(observed['nativeCosts'])
                with self.assertRaises(ValueError):
                    costs.validate_costs(observed, self.lifecycle)

    def test_valid_receipt_retains_separate_phases_and_no_performance_claim(self):
        summary = self.validate()
        self.assertEqual('instrumented-correctness-scene-only', summary['scope'])
        self.assertIs(False, summary['performanceBenefitClaim'])
        self.assertIs(False, summary['gpuExecutionTimeMeasured'])
        self.assertEqual(15, summary['directCallCount'])
        self.assertEqual(costs.CASES, [row['case'] for row in summary['attempts']])
        self.assertEqual(6, sum(len(bake['plans']) for bake in summary['bakes']))
        for row in summary['attempts']:
            if row['request'] in (1, 3, 5):
                self.assertGreater(row['postRebuildToPublicationNanos'], row['workerReturnToPublicationNanos'])
                self.assertLess(row['ownerPublicationCallback']['wallNanos'], row['workerReturnToPublicationNanos'])
            else:
                self.assertIsNone(row['workerReturnToPublicationNanos'])

    def test_helper_changes_only_native_costs_and_copies_linked_outcomes(self):
        before = deepcopy(self.observed)
        before.pop('nativeCosts')
        costs_fixture(self.observed)
        after = deepcopy(self.observed)
        after.pop('nativeCosts')
        self.assertEqual(before, after)
        self.observed['attempts'][0]['exceptionCleanup']['afterBytes'] = 224
        self.assertEqual(112, self.observed['nativeCosts']['attempts'][0]['directCalls'][3]['outcome']['afterBytes'])
        with self.assertRaises(ValueError):
            self.validate()
        costs_fixture(self.observed)
        self.validate()

    def test_schema_clocks_and_enabled_cpu_are_mandatory(self):
        for field, value in [('schema', True), ('schema', 2), ('clock', 'wall-clock'),
                             ('cpuClock', 'processCpuTime'), ('cpuTimingEnabled', False),
                             ('cpuTimingEnabled', 1)]:
            with self.subTest(field=field, value=value):
                self.reject_mutations([(field, lambda data: data.__setitem__(field, value))])

    def test_every_duration_pair_rejects_negative_bool_and_out_of_bound_values(self):
        paths = [('bakes', 0, 'setup'), ('bakes', 1, 'plans', 2, 'duration'),
                 ('attempts', 0, 'nativeRebuild'), ('attempts', 1, 'adversarialHold'),
                 ('attempts', 0, 'ownerPublicationCallback')]
        paths.extend(('attempts', 0, 'directCalls', 0, phase)
                     for phase in ('setup', 'emission', 'inspection', 'hostFinalizeReset'))
        for path in paths:
            for field in ('wallNanos', 'cpuNanos'):
                for value in (-1, True, costs.LIMIT + 1, 1.5):
                    with self.subTest(path=path, field=field, value=value):
                        observed = deepcopy(self.observed)
                        duration = observed['nativeCosts']
                        for key in path:
                            duration = duration[key]
                        duration[field] = value
                        with self.assertRaises(ValueError):
                            costs.validate_costs(observed, self.lifecycle)

    def test_zero_resolution_samples_and_independent_cpu_clock_are_valid(self):
        self.native['bakes'][0]['setup'] = _duration(0, 0)
        self.native['attempts'][0]['directCalls'][0]['emission'] = _duration(0, 1)
        self.validate()

    def test_bake_inventory_identity_and_packed_payload_reconcile(self):
        self.reject_mutations([
            ('missing bake', lambda data: data['bakes'].pop()),
            ('reordered bakes', lambda data: data['bakes'].reverse()),
            ('wrong owner', lambda data: data['bakes'][0].update(thread=11)),
            ('wrong phase', lambda data: data['bakes'][0].update(phase='reload-bake')),
            ('missing component', lambda data: data['bakes'][0]['plans'].pop()),
            ('reordered components', lambda data: data['bakes'][0]['plans'].reverse()),
            ('wrong packed payload', lambda data: data['bakes'][0]['plans'][0].update(packedPayloadBytes=671)),
        ])
        self.observed['plansCreated'] = 5
        with self.assertRaises(ValueError):
            self.validate()

    def test_attempt_inventory_and_identity_stay_linked_to_legacy_evidence(self):
        self.reject_mutations([
            ('missing attempt', lambda data: data['attempts'].pop()),
            ('extra attempt', lambda data: data['attempts'].append(deepcopy(data['attempts'][0]))),
            ('reordered attempts', lambda data: data['attempts'].reverse()),
            ('duplicate request', lambda data: data['attempts'][1].update(request=1)),
            ('foreign worker', lambda data: data['attempts'][0].update(workerThread=12)),
            ('foreign owner', lambda data: data['attempts'][0].update(captureThread=11)),
            ('wrong generation', lambda data: data['attempts'][0].update(atlasGeneration=2)),
            ('wrong world', lambda data: data['attempts'][0].update(worldIncarnation=2)),
            ('wrong held status', lambda data: data['attempts'][1].update(held=False)),
            ('wrong buffer scope', lambda data: data['attempts'][0].update(bufferScope='mesh-only')),
        ])

    def test_worker_timestamp_order_and_duration_envelopes(self):
        self.reject_mutations([
            ('entered before capture', lambda data: data['attempts'][0].update(workerEnteredAt=0)),
            ('rebuild before entry', lambda data: data['attempts'][0].update(rebuildStartedAt=1_000_000_000)),
            ('finish before rebuild', lambda data: data['attempts'][0].update(rebuildFinishedAt=1_000_001_999)),
            ('return before finish', lambda data: data['attempts'][0].update(workerReturnedAt=1_000_009_999)),
            ('timestamp bool', lambda data: data['attempts'][0].update(capturedAt=True)),
            ('timestamp negative', lambda data: data['attempts'][0].update(capturedAt=-1)),
            ('timestamp too large', lambda data: data['attempts'][0].update(workerReturnedAt=costs.OFFSET_LIMIT + 1)),
            ('rebuild exceeds envelope', lambda data: data['attempts'][0]['nativeRebuild'].update(wallNanos=8_001)),
            ('hold exceeds worker interval', lambda data: data['attempts'][1]['adversarialHold'].update(wallNanos=2_000_000)),
            ('invented ordinary hold', lambda data: data['attempts'][0].update(adversarialHold=_duration())),
            ('missing held cost', lambda data: data['attempts'][1].update(adversarialHold=None)),
        ])

    def test_successful_attempt_timing_tuples_cannot_be_swapped_across_request_ids(self):
        earlier, later = self.native['attempts'][2], self.native['attempts'][4]
        timing_fields = ('capturedAt', 'workerEnteredAt', 'rebuildStartedAt', 'rebuildFinishedAt',
                         'workerReturnedAt', 'publicationEnteredAt', 'publicationFinishedAt',
                         'workerReturnToPublicationNanos', 'postRebuildToPublicationNanos')
        for key in timing_fields:
            earlier[key], later[key] = later[key], earlier[key]
        # Both local timelines and publication deltas remain valid; only owner chronology differs.
        for row in (earlier, later):
            times = [row[key] for key in timing_fields[:7]]
            self.assertEqual(sorted(times), times)
            self.assertEqual(row['publicationFinishedAt'] - row['workerReturnedAt'],
                             row['workerReturnToPublicationNanos'])
        with self.assertRaisesRegex(ValueError, 'capture timestamps are not chronological'):
            self.validate()

    def test_equal_resolution_capture_timestamps_are_valid(self):
        self.native['attempts'][1]['capturedAt'] = self.native['attempts'][0]['capturedAt']
        self.validate()

    def test_held_worker_may_return_after_a_later_captured_request(self):
        held, replacement = self.native['attempts'][1:3]
        held['workerReturnedAt'] = replacement['workerReturnedAt'] + 1
        self.validate()

    def test_publication_timing_is_owner_cpu_and_post_return_latency(self):
        self.reject_mutations([
            ('publication before worker return', lambda data: data['attempts'][0].update(publicationEnteredAt=1_001_999_999)),
            ('finish before publication start', lambda data: data['attempts'][0].update(publicationFinishedAt=1_002_099_999)),
            ('foreign publication thread', lambda data: data['attempts'][0].update(publicationThread=11)),
            ('callback exceeds envelope', lambda data: data['attempts'][0]['ownerPublicationCallback'].update(wallNanos=10_001)),
            ('wrong post-return latency', lambda data: data['attempts'][0].update(workerReturnToPublicationNanos=109_999)),
            ('wrong post-rebuild latency', lambda data: data['attempts'][0].update(postRebuildToPublicationNanos=2_099_999)),
        ])
        for field, value in [('publicationThread', 10), ('publicationEnteredAt', 0),
                             ('publicationFinishedAt', 0), ('workerReturnToPublicationNanos', 0),
                             ('postRebuildToPublicationNanos', 0), ('ownerPublicationCallback', _duration())]:
            with self.subTest(unpublished_field=field):
                self.reject_mutations([(field, lambda data: data['attempts'][1].__setitem__(field, value))])

    def test_native_buffers_enforce_layer_order_geometry_payload_and_capacity(self):
        self.reject_mutations([
            ('missing layer', lambda data: data['attempts'][0]['nativeLayerBuffers'].pop()),
            ('reordered layers', lambda data: data['attempts'][0]['nativeLayerBuffers'].reverse()),
            ('wrong byte stride', lambda data: data['attempts'][0]['nativeLayerBuffers'][0].update(usedBytes=673)),
            ('nonquad vertices', lambda data: data['attempts'][0]['nativeLayerBuffers'][0].update(vertices=25, usedBytes=700)),
            ('empty solid', lambda data: data['attempts'][0]['nativeLayerBuffers'][0].update(vertices=0, usedBytes=0)),
            ('capacity below payload', lambda data: data['attempts'][0]['nativeLayerBuffers'][0].update(capacityBytes=671)),
            ('unbounded capacity', lambda data: data['attempts'][0]['nativeLayerBuffers'][0].update(capacityBytes=costs.CAPACITY_LIMIT + 1)),
            ('overlay payload changed', lambda data: data['attempts'][0]['nativeLayerBuffers'][2].update(vertices=8, usedBytes=224)),
            ('zero capacity empty layer', lambda data: data['attempts'][0]['nativeLayerBuffers'][1].update(capacityBytes=0)),
        ])
        self.observed['uploadedBytes'] = 784
        with self.assertRaises(ValueError):
            self.validate()

    def test_direct_inventory_requires_smooth_flat_exception_recovery_and_invalidation(self):
        self.reject_mutations([
            ('missing flat', lambda data: data['attempts'][0]['directCalls'].pop(2)),
            ('flat changed to smooth', lambda data: data['attempts'][0]['directCalls'][2].update(smooth=True)),
            ('reordered direct calls', lambda data: data['attempts'][0]['directCalls'].reverse()),
            ('missing invalidation call', lambda data: data['attempts'][5]['directCalls'].pop()),
            ('bad exception mode', lambda data: data['attempts'][0]['directCalls'][3].update(mode='NORMAL')),
            ('bad invalidation mode', lambda data: data['attempts'][5]['directCalls'][1].update(mode='NORMAL')),
            ('bad outcome', lambda data: data['attempts'][1]['directCalls'][1]['outcome'].update(kind='Written')),
            ('missing recovery', lambda data: data['attempts'][0]['directCalls'].pop()),
            ('invented first sample', lambda data: data['attempts'][2]['directCalls'][0].update(sequence='first-observed-direct')),
            ('direct on owner', lambda data: data['attempts'][0]['directCalls'][0].update(thread=10)),
            ('wrong direct scope', lambda data: data['attempts'][0]['directCalls'][0].update(bufferScope='whole-native-chunk-all-layers')),
        ])

    def test_direct_requested_integer_capacity_and_measured_byte_capacity_are_distinct(self):
        self.reject_mutations([
            ('requested capacity reported in bytes', lambda data: data['attempts'][0]['directCalls'][0].update(requestedCapacityInts=16384)),
            ('measured capacity reported in ints', lambda data: data['attempts'][0]['directCalls'][0].update(capacityBeforeBytes=4096)),
            ('capacity shrank', lambda data: data['attempts'][0]['directCalls'][0].update(capacityAfterBytes=16383)),
            ('unbounded after capacity', lambda data: data['attempts'][0]['directCalls'][0].update(capacityAfterBytes=costs.CAPACITY_LIMIT + 1)),
        ])
        self.native['attempts'][0]['directCalls'][0]['capacityAfterBytes'] = 32_768
        self.validate()

    def test_exact_fields_reject_missing_and_invented_cost_claims(self):
        self.reject_mutations([
            ('missing costs field', lambda data: data.pop('clock')),
            ('invented gpu timing', lambda data: data.update(gpuNanos=1)),
            ('invented duration metric', lambda data: data['bakes'][0]['setup'].update(allocationBytes=1)),
            ('missing direct inspection', lambda data: data['attempts'][0]['directCalls'][0].pop('inspection')),
            ('invented attempt aggregate', lambda data: data['attempts'][0].update(totalNanos=1)),
        ])


if __name__ == '__main__':
    unittest.main()
