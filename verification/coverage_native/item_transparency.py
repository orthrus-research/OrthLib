"""Independent C13 oracle for native item traversal, segmentation, blend and depth."""
from __future__ import annotations
import hashlib
import importlib.util
from pathlib import Path
import struct


def _module(name):
    spec = importlib.util.spec_from_file_location('c13_' + name, Path(__file__).with_name(name + '.py'))
    value = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(value)
    return value


nested = _module('nested_items')
ordinary = _module('items')
dispatch = _module('tile_dispatch')
_same, _fields, _array, _integer, _near = nested._same, nested._fields, nested._array, nested._integer, nested._near
SIZE = 160
BACKGROUND = (16, 32, 48, 255)
COLORS = ((240, 32, 16, 128), (16, 64, 240, 192))
DATA = 'data/item_transparency-cases.json'
SCOPE = 'direct native baked-item FBO draws; explicit traversal and lighting segments; no camera sorting or owner ordering policy'
CHECKS = tuple('coverage_item_transparency_' + name for name in (
    'case_inventory', 'native_dispatch', 'borrowed_words', 'host_state', 'owned_cleanup', 'next_item', 'emissive_setting', 'gl_error'))


def cases():
    rows = []
    for emissive in (False, True):
        for segmented in (False, True):
            for reverse in (False, True):
                for back in (False, True):
                    for write in (False, True):
                        name = '_'.join(('emissive' if emissive else 'fallback', 'segments' if segmented else 'unlit',
                                         'blue_red' if reverse else 'red_blue', 'back' if back else 'front', 'write' if write else 'readonly'))
                        rows.append(dict(id=name, emissive=emissive, segmented=segmented, reverse=reverse, back=back, depthWrite=write))
    return rows


def capture(name):
    return 'screenshots/item_transparency-' + name + '.png'


def metadata():
    images = {capture('baseline'): [256, 256]}
    for row in cases():
        images[capture(row['id'])] = [SIZE, SIZE]
        images[capture('next_' + row['id'])] = [256, 256]
    images['screenshots/main-menu.png'] = [960, 540]
    return dict(cases=[row['id'] for row in cases()], screenshots=list(images), captureShapes=images, artifacts=[DATA])


def blend(destination, source):
    alpha = source[3] / 255
    # Explicit separate alpha factors ONE/ZERO keep the final fragment alpha.
    return tuple(round(source[channel] * alpha + destination[channel] * (1 - alpha)) for channel in range(3)) + (source[3],)


def expected_pixel(x, y, row):
    """Fixed orthographic host, native half-block translation, optional Y half-turn."""
    sx = ((x + .5) / SIZE * 1.2 - .6)
    px, py = .5 + (-sx if row['back'] else sx), .5 + .6 - (y + .5) / SIZE * 1.2
    color, depth = BACKGROUND, 1.
    order = (1, 0) if row['reverse'] else (0, 1)
    for index in order:
        if .2 < py < .8 and ((.05 if index == 0 else .3) < px < (.7 if index == 0 else .95)):
            z = (-1 if row['back'] else 1) * ((.25 if index == 0 else .75) - .5)
            fragment_depth = .5 - z / 4
            if fragment_depth <= depth:
                color = blend(color, COLORS[index])
                if row['depthWrite']: depth = fragment_depth
    return color, depth


def pixel_oracle(image, row):
    _same([image.width, image.height], [SIZE, SIZE], 'transparent image shape')
    count, maximum = 0, 0
    for y in range(SIZE):
        py = 1.1 - (y + .5) / SIZE * 1.2
        for x in range(SIZE):
            sx = (x + .5) / SIZE * 1.2 - .6
            px = .5 + (-sx if row['back'] else sx)
            # Exclude a fixed two-pixel-wide edge neighborhood, declared before run.
            if min(abs(px - edge) for edge in (.05, .3, .7, .95)) < .015 or min(abs(py - edge) for edge in (.2, .8)) < .015:
                continue
            expected, _ = expected_pixel(x, y, row)
            found = image.rgba[(y * SIZE + x) * 4:(y * SIZE + x + 1) * 4]
            error = max(abs(a - b) for a, b in zip(found, expected, strict=True))
            if error > 2:
                raise ValueError('Native transparent item pixel differs from fixed blend/depth oracle at ' + str((x, y, tuple(found), expected)))
            maximum = max(maximum, error); count += 1
    return count, maximum


def words(rows, row):
    for ordinal, raw in enumerate(_array(rows, 4, 'transparent source quads')):
        raw = _array(raw, 28, 'transparent ITEM words')
        for value in raw: _integer(value, -(2**31), 2**31-1, 'signed ITEM word')
        index = (1 if row['reverse'] else 0) if ordinal < 2 else (0 if row['reverse'] else 1)
        x0, x1, z = (.05, .7, .25) if index == 0 else (.3, .95, .75)
        points = ((x0, .2, z), (x1, .2, z), (x1, .8, z), (x0, .8, z))
        order = (0, 3, 2, 1) if ordinal % 2 else (0, 1, 2, 3)
        rgba = sum(value << (channel * 8) for channel, value in enumerate(COLORS[index]))
        for vertex, corner in enumerate(order):
            base = vertex * 7
            found = [struct.unpack('<f', struct.pack('<i', value))[0] for value in raw[base:base+3]]
            _near(found, [nested._f32(value) for value in points[corner]], 'transparent position', 0)
            _same(raw[base+3] & 0xffffffff, rgba, 'transparent source color')
            _same(raw[base+6], 0x810000 if ordinal % 2 else 0x7f0000, 'transparent source normal')
            for value in raw[base+4:base+6]:
                uv = struct.unpack('<f', struct.pack('<i', value))[0]
                if not 0 <= uv <= 1: raise ValueError('Nonfinite or unbounded transparent atlas UV')


def emissions(rows, row):
    for index, event in enumerate(_array(rows, 4, 'native item emissions')):
        _fields(event, ('quad', 'callers', 'vertexCountBefore', 'lighting', 'diffuse', 'blend', 'depth', 'depthWrite',
                        'depthFunc', 'blendFactors', 'modelView', 'projection'), 'native item emission')
        color = (1 if row['reverse'] else 0) if index < 2 else (0 if row['reverse'] else 1)
        diffuse = row['segmented'] and color == 1
        count = (index % 2) * 4 if row['emissive'] and row['segmented'] else index * 4
        for key, wanted in (('quad', index), ('vertexCountBefore', count), ('lighting', diffuse if row['emissive'] else True),
                            ('diffuse', diffuse), ('blend', True), ('depth', True), ('depthWrite', row['depthWrite']),
                            ('depthFunc', 515), ('blendFactors', [770, 771, 1, 0])):
            _same(event[key], wanted, 'transparent append.' + key)
        callers = event['callers']
        if type(callers) is not list or not 1 <= len(callers) <= 24: raise ValueError('Missing bounded native append stack')
        for caller in callers:
            _fields(caller, ('class', 'method'), 'append caller')
            if any(type(v) is not str or not 1 <= len(v) <= 512 for v in caller.values()): raise ValueError('Invalid append caller')
        _same(callers[0], {'class': 'net.minecraftforge.client.model.pipeline.LightUtil', 'method': 'renderQuadColor'}, 'native append point')
        if not any(call['class'] == 'net.minecraft.client.renderer.RenderItem' for call in callers): raise ValueError('Native item renderer missing')
        segment = any(call['class'] == 'net.minecraftforge.client.ForgeHooksClient' and call['method'] == 'drawSegment' for call in callers)
        _same(segment, row['emissive'], 'native branch trace')
        model = [-1.,0.,0.,0.,0.,1.,0.,0.,0.,0.,-1.,0.,.5,-.5,.5,1.] if row['back'] else [1.,0.,0.,0.,0.,1.,0.,0.,0.,0.,1.,0.,-.5,-.5,-.5,1.]
        _near(event['modelView'], model, 'transparent native modelview', 2e-6)
        _near(event['projection'], [1/.6,0.,0.,0.,0.,1/.6,0.,0.,0.,0.,-.5,0.,0.,0.,0.,1.], 'transparent projection', 2e-6)


def validate(profile, scenario, artifacts, images):
    meta = metadata()
    for key in meta: _same(profile.get(key), meta[key], 'transparent profile.' + key)
    _same(profile['checks'][-len(CHECKS):], list(CHECKS), 'transparent check inventory')
    _fields(artifacts, (DATA,), 'transparent artifacts')
    data = _fields(artifacts[DATA], ('schema', 'cases', 'nextDraws', 'baseline', 'ownerThreadId', 'glError',
                                   'emissiveSettingBefore', 'emissiveSettingAfter', 'scope'), 'transparent data')
    _same(data['schema'], 1, 'transparent schema'); _same(data['scope'], SCOPE, 'transparent scope')
    owner = _integer(data['ownerThreadId'], 1, 2**63-1, 'transparent owner')
    if type(data['emissiveSettingBefore']) is not bool: raise ValueError('Invalid native branch setting')
    _same(data['emissiveSettingBefore'], data['emissiveSettingAfter'], 'native branch restoration')
    _same(data['glError'], 0, 'transparent final GL error')
    if set(images) != set(meta['screenshots']): raise ValueError('Transparent image inventory differs')
    for path, shape in meta['captureShapes'].items(): _same([images[path].width, images[path].height], shape, 'transparent capture dimensions')
    def ordinary_capture(value, name, **options):
        _same(value.get('capture'), capture(name), 'ordinary comparison path')
        ordinary.validate_capture({k:v for k,v in value.items() if k != 'capture'}, images[capture(name)], **options)
    baseline = images[capture('baseline')]
    ordinary_capture(data['baseline'], 'baseline')
    pixels = maximum = 0
    for row, wanted in zip(_array(data['cases'], 32, 'transparent cases'), cases(), strict=True):
        _fields(row, (*wanted, 'image', 'centerDepth', 'queries', 'emissions', 'sourceWords', 'afterWords', 'borrowedUnchanged',
            'stateBefore', 'stateAfter', 'stateRestored', 'lightingRestored', 'clientArraysBefore', 'clientArraysAfter',
            'clientArraysRestored', 'ownedIds', 'ownedDeleted', 'planRetired', 'borrowedAtlasAlive'), 'transparent case')
        for key, value in wanted.items(): _same(row[key], value, 'transparent inputs.' + key)
        words(row['sourceWords'], wanted); _same(row['afterWords'], row['sourceWords'], 'borrowed quad words')
        queries = [{'bucket': face, 'count': 4 if face == 'GENERAL' else 0} for face in nested.BUCKETS]
        _same(row['queries'], queries, 'native item traversal'); emissions(row['emissions'], wanted)
        for key in ('borrowedUnchanged', 'stateRestored', 'lightingRestored', 'clientArraysRestored', 'ownedDeleted', 'planRetired', 'borrowedAtlasAlive'):
            _same(row[key], True, 'transparent cleanup.' + key)
        for key in ('stateBefore', 'stateAfter'): dispatch._state(row[key], 'transparent state')
        _same(row['stateAfter'], row['stateBefore'], 'transparent raw host restoration')
        if ordinary._client_arrays(row['clientArraysBefore']) != ordinary._client_arrays(row['clientArraysAfter']):
            raise ValueError('Transparent native arrays leaked')
        for value in _array(row['ownedIds'], 3, 'owned native objects'): _integer(value, 1, 2**31-1, 'owned object id')
        image = images[capture(row['id'])]
        _fields(row['image'], ('width', 'height', 'rgbaSha256'), 'transparent image facts')
        for key, value in (('width', SIZE), ('height', SIZE), ('rgbaSha256', hashlib.sha256(image.rgba).hexdigest())):
            _same(row['image'][key], value, 'transparent image.' + key)
        count, error = pixel_oracle(image, wanted); pixels += count; maximum = max(maximum, error)
        _near(row['centerDepth'], expected_pixel(SIZE//2, SIZE//2, wanted)[1], 'transparent center depth', 1e-6)
    for row, wanted in zip(_array(data['nextDraws'], 32, 'next item comparisons'), cases(), strict=True):
        ordinary_capture(row, 'next_' + wanted['id'], next_case=wanted['id'], baseline=baseline)
    _same(scenario.get('transparentItemCases'), 32, 'transparent case observation')
    _same(scenario.get('transparentNextItems'), 32, 'transparent comparison observation')
    return dict(cases=meta['cases'], clientThreadId=owner, nativeItemDraws=32, quadAppends=128, branches=2,
                checkedPixels=pixels, maximumChannelError=maximum, nextItemComparisons=32, centerDepthSamples=32,
                cameraSortingClaim=False, ownerOrderingPolicyQualified=False, completeR3MatrixQualified=False)
