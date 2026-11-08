"""Strict observations for the preregistered native scene; deliberately no statistics."""
from __future__ import annotations

LIMIT = 300_000_000_000
OFFSET_LIMIT = 1_200_000_000_000
CAPACITY_LIMIT = 32 * 1024 * 1024
CASES = ['baseline', 'superseded', 'replacement', 'reload-stale', 'reload-current',
         'callback-invalidated', 'world-retired']


def integer(value, name, minimum=0, maximum=LIMIT):
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError('Native cost integer outside registered bound: ' + name)
    return value


def fields(value, expected, name):
    if not isinstance(value, dict) or set(value) != set(expected.split()):
        raise ValueError('Native cost fields differ: ' + name)


def duration(value, name):
    fields(value, 'wallNanos cpuNanos', name)
    for key in value:
        integer(value[key], name + '.' + key)
    return value


def validate_costs(observed: dict, lifecycle: dict) -> dict:
    costs = observed.get('nativeCosts')
    fields(costs, 'schema clock cpuClock cpuTimingEnabled bakes attempts', 'nativeCosts')
    if (type(costs['schema']) is not int or costs['schema'] != 1
            or costs['clock'] != 'System.nanoTime-relative-nanoseconds'
            or costs['cpuClock'] != 'ThreadMXBean.currentThreadCpuTime'
            or costs['cpuTimingEnabled'] is not True):
        raise ValueError('Native cost clocks/schema differ')
    bakes = costs['bakes']
    if not isinstance(bakes, list) or len(bakes) != 2 or observed['plansCreated'] != 6:
        raise ValueError('Native cost bake inventory differs')
    for generation, bake in enumerate(bakes, 1):
        fields(bake, 'atlasGeneration phase thread setup plans', 'bake')
        integer(bake['atlasGeneration'], 'bake.generation', generation, generation)
        integer(bake['thread'], 'bake.thread', lifecycle['clientThreadId'], lifecycle['clientThreadId'])
        if bake['phase'] != ('initial-observed-bake' if generation == 1 else 'reload-bake'):
            raise ValueError('Native cost bake sequence differs')
        duration(bake['setup'], 'bake.setup')
        if not isinstance(bake['plans'], list) or len(bake['plans']) != 3:
            raise ValueError('Native cost component inventory differs')
        for plan, (component, quads) in zip(bake['plans'], [('body', 6), ('overlay', 1), ('plate', 6)], strict=True):
            fields(plan, 'component quads packedPayloadBytes duration', 'plan')
            if plan['component'] != component:
                raise ValueError('Native cost plan component differs')
            integer(plan['quads'], 'plan.quads', quads, quads)
            integer(plan['packedPayloadBytes'], 'plan.bytes', quads * 112, quads * 112)
            duration(plan['duration'], 'plan.duration')
    rows = costs['attempts']
    if not isinstance(rows, list) or len(rows) != 7:
        raise ValueError('Native cost attempt inventory differs')
    direct_count = 0
    summaries = []
    previous_capture = 0
    for request, (row, original) in enumerate(zip(rows, observed['attempts'], strict=True), 1):
        fields(row, 'request worldIncarnation atlasGeneration captureThread workerThread publicationThread held '
               'bufferScope capturedAt workerEnteredAt rebuildStartedAt rebuildFinishedAt workerReturnedAt '
               'publicationEnteredAt publicationFinishedAt workerReturnToPublicationNanos '
               'postRebuildToPublicationNanos nativeRebuild adversarialHold ownerPublicationCallback '
               'nativeLayerBuffers directCalls', 'attempt')
        for key in ('request', 'worldIncarnation', 'atlasGeneration', 'captureThread', 'workerThread'):
            integer(row[key], key, original[key], original[key])
        if row['held'] is not original['held'] or row['bufferScope'] != 'whole-native-chunk-all-layers':
            raise ValueError('Native cost attempt ownership differs')
        times = [integer(row[key], key, 0, OFFSET_LIMIT) for key in
                 ('capturedAt', 'workerEnteredAt', 'rebuildStartedAt', 'rebuildFinishedAt', 'workerReturnedAt')]
        if times != sorted(times):
            raise ValueError('Native cost worker timing order differs')
        # The owner captures increasing request IDs serially; held workers may return out of order.
        if times[0] < previous_capture:
            raise ValueError('Native request capture timestamps are not chronological')
        previous_capture = times[0]
        rebuild = duration(row['nativeRebuild'], 'nativeRebuild')
        if rebuild['wallNanos'] > row['rebuildFinishedAt'] - row['rebuildStartedAt']:
            raise ValueError('Native cost rebuild duration exceeds its timestamp envelope')
        if original['held']:
            held = duration(row['adversarialHold'], 'adversarialHold')
            if (held['wallNanos'] > 46_000_000_000
                    or held['wallNanos'] > row['workerReturnedAt'] - row['rebuildFinishedAt']):
                raise ValueError('Native adversarial hold exceeds its separate worker interval')
        elif row['adversarialHold'] is not None:
            raise ValueError('Native ordinary attempt claims an adversarial hold')
        publication_fields = ('publicationThread', 'publicationEnteredAt', 'publicationFinishedAt',
                              'workerReturnToPublicationNanos', 'postRebuildToPublicationNanos',
                              'ownerPublicationCallback')
        if original['published']:
            integer(row['publicationThread'], 'publicationThread', original['publicationThread'], original['publicationThread'])
            entered = integer(row['publicationEnteredAt'], 'publicationEnteredAt', row['workerReturnedAt'], OFFSET_LIMIT)
            finished = integer(row['publicationFinishedAt'], 'publicationFinishedAt', entered, OFFSET_LIMIT)
            for key, start in [('workerReturnToPublicationNanos', row['workerReturnedAt']),
                               ('postRebuildToPublicationNanos', row['rebuildFinishedAt'])]:
                integer(finished - start, key + '.derived')
                integer(row[key], key, finished - start, finished - start)
            callback = duration(row['ownerPublicationCallback'], 'ownerPublicationCallback')
            if callback['wallNanos'] > finished - entered:
                raise ValueError('Native publication duration exceeds its owner callback envelope')
        elif any(row[key] is not None for key in publication_fields):
            raise ValueError('Native unpublished attempt claims publication cost')
        buffers = row['nativeLayerBuffers']
        if not isinstance(buffers, list) or len(buffers) != 4:
            raise ValueError('Native layer cost inventory differs')
        for buffer, layer in zip(buffers, ['SOLID', 'CUTOUT_MIPPED', 'CUTOUT', 'TRANSLUCENT'], strict=True):
            fields(buffer, 'layer vertices usedBytes capacityBytes', 'nativeLayerBuffer')
            if buffer['layer'] != layer:
                raise ValueError('Native layer cost order differs')
            vertices = integer(buffer['vertices'], 'native.vertices', 0, CAPACITY_LIMIT // 28)
            used = integer(buffer['usedBytes'], 'native.usedBytes', vertices * 28, vertices * 28)
            integer(buffer['capacityBytes'], 'native.capacityBytes', max(used, 1), CAPACITY_LIMIT)
            if vertices % 4 or (layer in ('SOLID', 'CUTOUT') and not vertices):
                raise ValueError('Native cost buffer geometry differs')
            if layer == 'CUTOUT' and used != 112:
                raise ValueError('Native cost overlay buffer differs')
            if request == 1 and layer == 'SOLID' and used != observed['uploadedBytes']:
                raise ValueError('Native baseline CPU payload disagrees with uploaded whole-chunk VBO')
        calls = row['directCalls']
        expected = [(True, 'NORMAL', original['directInitial'])]
        if request == 1:
            expected += [(True, 'NORMAL', original['directInitial']), (False, 'NORMAL', original['directInitial']),
                         (True, 'THROW', original['exceptionCleanup']), (True, 'NORMAL', original['exceptionRecovery'])]
        elif request in (2, 4, 6, 7):
            expected += [(True, 'CANCEL_REQUEST' if request == 6 else 'NORMAL', original['directAfterInvalidation'])]
        if not isinstance(calls, list) or len(calls) != len(expected):
            raise ValueError('Native direct cost inventory differs')
        observed_hook_wall = row['adversarialHold']['wallNanos'] if original['held'] else 0
        for index, (call, (smooth, mode, outcome)) in enumerate(zip(calls, expected, strict=True), 1):
            fields(call, 'call sequence thread smooth mode bufferScope requestedCapacityInts capacityBeforeBytes '
                   'capacityAfterBytes setup emission inspection hostFinalizeReset outcome', 'directCall')
            integer(call['call'], 'direct.call', index, index)
            integer(call['thread'], 'direct.thread', original['workerThread'], original['workerThread'])
            sequence = 'first-observed-direct' if request == 1 and index == 1 else 'subsequent-direct'
            if (call['sequence'] != sequence or call['smooth'] is not smooth or call['mode'] != mode
                    or call['bufferScope'] != 'separate-mesh-only-host-buffer' or call['outcome'] != outcome):
                raise ValueError('Native direct cost identity/mode/outcome differs')
            if any(type(call['outcome'][key]) is not type(value) for key, value in outcome.items()):
                raise ValueError('Native direct cost outcome types differ')
            integer(call['requestedCapacityInts'], 'direct.requestedCapacityInts', 4096, 4096)
            before = integer(call['capacityBeforeBytes'], 'direct.capacityBeforeBytes', 16384, CAPACITY_LIMIT)
            integer(call['capacityAfterBytes'], 'direct.capacityAfterBytes', max(before, outcome['afterBytes']), CAPACITY_LIMIT)
            for phase in ('setup', 'emission', 'inspection', 'hostFinalizeReset'):
                duration(call[phase], 'direct.' + phase)
                observed_hook_wall += call[phase]['wallNanos']
            direct_count += 1
        if observed_hook_wall > row['workerReturnedAt'] - row['rebuildFinishedAt']:
            raise ValueError('Native direct phases and hold exceed the post-rebuild worker interval')
        summaries.append({'case': CASES[request - 1], **row})
    if direct_count != 15:
        raise ValueError('Native direct phase sample count differs')
    return {'schema': 1, 'scope': 'instrumented-correctness-scene-only', 'performanceBenefitClaim': False,
            'gpuExecutionTimeMeasured': False, 'bakes': bakes, 'directCallCount': direct_count, 'attempts': summaries}
