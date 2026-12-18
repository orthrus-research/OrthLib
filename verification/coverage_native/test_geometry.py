from copy import deepcopy
import importlib.util
import math
import itertools
from pathlib import Path
import struct
import unittest

SPEC = importlib.util.spec_from_file_location('coverage_geometry_test_subject', Path(__file__).with_name('geometry.py'))
geometry = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(geometry)


def packed_quad(vertices, normal, sprite=(.25, .5, .5, .75), color=-1):
    """Test encoder from an unordered analytical corner set, not production order."""
    center = [sum(point[axis] for point in vertices) / 4 for axis in range(3)]
    axis = max(range(3), key=lambda component: abs(normal[component]))
    first, second = (axis + 1) % 3, (axis + 2) % 3
    points = sorted(vertices, key=lambda point: math.atan2(point[second] - center[second], point[first] - center[first]))
    a, b, c = points[:3]
    cross = geometry._cross(tuple(b[i] - a[i] for i in range(3)), tuple(c[i] - b[i] for i in range(3)))
    if geometry._dot(cross, normal) < 0:
        points.reverse()
    words = []
    normal_word = sum((round(value * 127) & 255) << (axis * 8) for axis, value in enumerate(normal))
    def floating(value):
        return struct.unpack('<i', struct.pack('<f', value))[0]
    for x, y, z, u, v in points:
        words.extend((floating(x), floating(y), floating(z), color,
                      floating(sprite[0] + (sprite[1] - sprite[0]) * u),
                      floating(sprite[2] + (sprite[3] - sprite[2]) * v), normal_word))
    return {'face': geometry._dominant(normal), 'words': words}


def static_fixture():
    """Synthetic test observations only; these are never installed-run evidence."""
    sprite = (.25, .5, .5, .75)
    samples = []
    for box_face in geometry.GEOMETRY_FACES:
        face = geometry.BOX_TO_NATIVE[box_face]
        for kind in ('nonunit', 'compound'):
            label = f'geometry_{kind}_{box_face}'
            vertices = geometry._rectangle(face, (-.25, .125, -.5), (.75, .875, .25), mirror_down=True)
            normal = geometry._normal(face)
            if kind == 'compound':
                vertices = [geometry._compound_vertex(vertex) for vertex in vertices]
                normal = geometry._compound_normal(face)
            quads = [packed_quad(vertices, normal, sprite)]
            samples.append({'id': label, 'quads': 1, 'vertices': 4, 'nativeFace': geometry._dominant(normal),
                            'nativeQuads': quads, 'sha256': geometry._hash_quads(quads)})
    colors = []
    for index, (alpha, red, green, blue) in enumerate(itertools.product(geometry.CHANNELS, repeat=4)):
        word = geometry._signed_word(red | green << 8 | blue << 16 | alpha << 24)
        colors.append({'id': f'rgba_{red}_{green}_{blue}_{alpha}', 'red': red, 'green': green,
                       'blue': blue, 'alpha': alpha, 'observedWord': word, 'nativeColorWords': [word] * 4,
                       'tint': (-1, 0, 65535)[index % 3], 'diffuse': index % 2 == 0})
    pipes, packed_pipes = [], []
    for label, width, connected, smaller, covered in geometry._pipe_inputs():
        rectangles = geometry._pipe_rectangles(width, connected, smaller, covered)
        quads = [packed_quad(geometry._rectangle(face, low, high), geometry._normal(face), sprite,
                             geometry._color_word(0xffe09040 if opened else 0xff4070b0))
                 for face, low, high, opened in rectangles]
        opened = sum(row[3] for row in rectangles)
        pipes.append({'id': label, 'thicknessBits': geometry.WIDTH_BITS[width], 'connected': connected,
                      'smaller': smaller, 'covered': covered, 'quads': len(quads), 'openFaces': opened,
                      'sideFaces': len(quads) - opened, 'omittedZeroAreaFaces': 4 * connected.bit_count() if width == 7 else 0,
                      'sha256': geometry._hash_quads(quads)})
        packed_pipes.append({'id': label, 'nativeQuads': quads})
    parts = [{'schema': 1, 'cases': packed_pipes[index:index + 320]} for index in range(0, 1280, 320)]
    frames = []
    for covered in range(64):
        quads = [packed_quad(geometry._rectangle(face, (.001,) * 3, (.999,) * 3), geometry._normal(face), sprite,
                             geometry._color_word(0xff4070b0))
                 for direction, face in enumerate(geometry.FACES) if not covered & (1 << direction)]
        frames.append({'covered': covered, 'quads': len(quads), 'nativeQuads': quads,
                       'sha256': geometry._hash_quads(quads) if quads else 'empty'})
    masks = []
    for inset, mask in itertools.product((False, True), range(64)):
        low, high = ((.125, .25, .375), (.875, .75, .625)) if inset else ((0, 0, 0), (1, 1, 1))
        quads = [packed_quad(geometry._rectangle(face, low, high, mirror_down=True), geometry._normal(face), sprite)
                 for direction, face in enumerate(geometry.FACES) if inset or mask & (1 << direction)]
        masks.append({'inset': inset, 'mask': mask, 'quads': len(quads), 'generalCount': 6 if inset else 0,
                      'faceBucketCounts': [0 if inset or not mask & (1 << direction) else 1 for direction in range(6)],
                      'nativeQuads': quads})
    borders = []
    for direction, mask in itertools.product(range(6), range(16)):
        world = sum(1 << geometry.BORDER_DIRECTIONS[direction][border] for border in range(4) if mask & (1 << border))
        quads = [packed_quad(geometry._border_vertices(geometry.FACES[direction], border), geometry._normal(geometry.FACES[direction]), sprite,
                            geometry._color_word((0xffff4040, 0xff40ff40, 0xff4040ff, 0xffffff40)[border]))
                 for border in range(4) if mask & (1 << border)]
        borders.append({'id': f'face{direction}_b{mask}', 'face': direction, 'connected': world | (1 << direction) | (1 << (direction ^ 1)),
                        'blocked': 63, 'desired': mask, 'observed': mask, 'disconnected': 0, 'nativeQuads': quads})
    return {'schema': 1, 'spriteBounds': list(sprite), 'geometry': samples, 'colors': colors, 'pipes': pipes,
            'frames': frames, 'masks': masks, 'borders': borders, 'positionTolerance': 2e-6, 'uvTolerance': 2e-6}, parts


class WorldImage:
    """Synthetic image for collector tests; never a native receipt."""
    width, height = 960, 540

    def __init__(self, index):
        self.rgba = bytes((index + 1, 60, 80, 255)) * (self.width * self.height - 1) + bytes((20, 30, 40, 255))


def world_ground_words():
    """Synthetic declared flat-world ground; appearance is native context only."""
    result = []
    for x, z in itertools.product(range(16), repeat=2):
        points = []
        for px, py, pz, u, v in geometry._rectangle('UP', (0, 0, 0), (1, 1, 1)):
            for _ in range((x + z) % 4): u, v = v, 1 - u
            points.append((x + px, 3 + py, z + pz, u, v))
        words = packed_quad(points, (0, 1, 0), (.125, .15625, .46875, .5), geometry._signed_word(0xff59bd91))['words']
        for vertex in range(4): words[vertex * 7 + 6] = ((x + z) % 16) * 16 | 240 << 16
        result.extend(words)
    return result


def world_fixture(material_catalog=None):
    sprites = {'iron': [.1, .2, .3, .4], 'gold': [.5, .6, .7, .8]}
    if material_catalog is not None:
        for logical, native in geometry.MATERIAL_SPRITES.items():
            if native in ('iron_block', 'gold_block'):
                sprites['iron' if native == 'iron_block' else 'gold'] = list(material_catalog[geometry.MATERIAL_PREFIX + logical])
    sprites['catalog'] = {'minecraft:blocks/iron_block': sprites['iron'], 'minecraft:blocks/gold_block': sprites['gold'],
                          'minecraft:blocks/stone': [.2, .3, .4, .5], 'orthlib:verification/pipe_open': sprites['gold'],
                          'orthlib:verification/pipe_side': sprites['iron']}
    native_uv = {'iron_block': sprites['iron'], 'gold_block': sprites['gold'], 'stone': [.25, .5, .5, .75]}
    for index, (name, native) in enumerate(geometry.MATERIAL_SPRITES.items()):
        sprites['catalog'][geometry.MATERIAL_PREFIX + name] = native_uv.setdefault(native, [index / 64, (index + .5) / 64, .25, .5])
    if material_catalog is not None:
        sprites['catalog'].update({name: list(value) for name, value in material_catalog.items()})
    sprites['catalog']['minecraft:blocks/stone'] = [.25, .5, .5, .75]
    rows = []
    for index, case in enumerate(geometry.WORLD_CASES):
        layers = {}
        for layer in ('SOLID', 'CUTOUT_MIPPED', 'CUTOUT', 'TRANSLUCENT'):
            objects = {}
            for kind in geometry.WORLD_OBJECTS:
                objects[kind] = []
                for face, vertices, sprite, color in geometry._world_expected(case, kind, layer, sprites):
                    words = packed_quad(vertices, geometry._normal(face), sprite, geometry._color_word(color))['words']
                    for vertex in range(4):
                        words[vertex * 7 + 6] = 32 | 208 << 16
                    objects[kind].append(words)
            words = [word for quads in objects.values() for quad in quads for word in quad]
            if layer == 'CUTOUT_MIPPED': words = world_ground_words()
            digest = geometry.hashlib.sha256(struct.pack('<' + 'i' * len(words), *words)).hexdigest()
            layers[layer] = {'bytes': len(words) * 4, 'vertices': len(words) // 7, 'litVertices': len(words) // 7,
                             'words': words, 'sha256': digest, 'cpuSha256': digest, 'objects': objects}
        rows.append({'id': case, 'request': index + 1, 'generation': 1 + (index == 5), 'captureThread': 11,
                     'workerThread': 12, 'publicationThread': 11, 'workerGlAbsent': True,
                     'spriteBounds': deepcopy(sprites), 'styleCases': geometry._material_world_cases(), 'layers': layers})
    cameras, images = [], {}
    for index, (direction, pose) in enumerate(geometry.WORLD_CAMERAS.items()):
        cameras.append({'direction': direction, 'width': 960, 'height': 540, 'tick': 20 + index * 20,
                        'frame': 100 + index * 20, 'playerPosition': list(pose[:3]), 'yaw': pose[3], 'pitch': pose[4], 'fov': 90})
        images['screenshots/geometry-world_' + direction + '.png'] = WorldImage(index)
    calls = {f'1:machine:{variant}:SOLID:worker': 1 for variant in (-1, 0, 1, 3)}
    calls.update({'1:pipe:0:SOLID:worker': 1, '1:frame:0:SOLID:worker': 1})
    calls.update({f'1:{kind}:0:CUTOUT:worker': 1 for kind in ('frame', 'cable', 'fluid', 'item', 'optical', 'laser')})
    calls['1:laser:0:TRANSLUCENT:worker'] = 1
    data = {'schema': 1, 'scope': 'real-client-world-native-nonempty-chunk', 'cases': rows, 'cameras': cameras,
            'actualStateCalls': 1, 'extendedStateCalls': 1, 'modelCalls': calls}
    scenario = {'ownedWorkerThreadIds': [12, 13], 'ownedBufferIds': [1, 2, 3, 4], 'deletedBufferIds': [1, 2, 3, 4],
                'liveBuffers': 0, 'liveWorkers': 0, 'livePlans': 0, 'modelGenerations': 2, 'plansCreated': 26,
                'plansRetired': 26, 'borrowedAtlasTexture': 9, 'borrowedAtlasAlive': True, 'worldCases': 6, 'worldViews': 6}
    return data, scenario, images


class GeometryMaterialEncodingTest(unittest.TestCase):
    def test_native_storage_decodes_every_signed_word_and_rejects_truncation(self):
        import base64
        words = tuple([-2147483648, 2147483647, -1, 0] * 7)
        encoded = base64.b64encode(struct.pack('<28i', *words)).decode('ascii')
        self.assertEqual((words,), geometry._material_decode_native(encoded, 1, 'synthetic material'))
        for bad, count in ((encoded[:-4], 1), (encoded, 0), (encoded, True), (encoded + '\n', 1),
                           ('?' + encoded[1:], 1), (encoded, 181)):
            with self.subTest(count=count, bad=bad[:8]), self.assertRaises(ValueError):
                geometry._material_decode_native(bad, count, 'synthetic material')
        self.assertEqual((), geometry._material_decode_native('', 0, 'empty guarded material'))


def blocked_fixture():
    """Synthetic shared native templates and exhaustive policy rows, never game evidence."""
    sprite = (.25, .5, .5, .75)
    templates = []
    for width, arm in itertools.product(range(8), range(6)):
        low, high = geometry._float_bits(geometry.LOW_BITS[width]), geometry._float_bits(geometry.HIGH_BITS[width])
        laterals = [face for face in range(6) if geometry.FACE_AXIS[face] != geometry.FACE_AXIS[arm]]
        for ordinal, lateral in enumerate(laterals):
            quads = []
            if width != 7:
                minimum, maximum = [low] * 3, [high] * 3
                axis = geometry.FACE_AXIS[arm]
                minimum[axis], maximum[axis] = (0, low) if geometry.FACE_SIGN[arm] < 0 else (high, 1)
                face = geometry.FACES[lateral]
                quad = packed_quad(geometry._rectangle(face, minimum, maximum), geometry._normal(face), sprite)
                quad.update(tintIndex=-1, diffuse=False)
                quads = [quad]
            templates.append({'id': width * 24 + arm * 4 + ordinal, 'widthIndex': width,
                              'thicknessBits': geometry.WIDTH_BITS[width], 'arm': arm, 'lateral': lateral,
                              'omitted': width == 7, 'nativeQuads': quads})
    parts = []
    for width in range(8):
        rows = []
        for connected in range(64):
            surfaces = geometry._pipe_rectangles(width, connected, 0, 0)
            for blocked in range(64):
                borders = []
                for surface, (face, minimum, maximum, opened) in enumerate(surfaces):
                    if opened:
                        continue
                    normal = geometry._normal(face)
                    top = (0, 0, -1) if normal[1] else (0, 1, 0)
                    right = (1, 0, 0) if normal[1] else geometry._cross(top, normal)
                    mask = 0
                    for direction in range(6):
                        if connected & blocked & (1 << direction):
                            vector = geometry._normal(geometry.FACES[direction])
                            vertical, horizontal = geometry._dot(vector, top), geometry._dot(vector, right)
                            if vertical > 0: mask |= 1
                            if vertical < 0: mask |= 2
                            if horizontal < 0: mask |= 4
                            if horizontal > 0: mask |= 8
                    if mask:
                        borders.append([surface, mask])
                full = [width * 24 + arm * 4 + ordinal for arm in range(6) for ordinal in range(4)
                        if width != 7 and connected & blocked & (1 << arm)]
                rows.append({'values': [connected, blocked, len(borders), len(full)],
                             'borders': borders, 'fullTemplates': full})
        parts.append({'schema': 1, 'widthIndex': width, 'thicknessBits': geometry.WIDTH_BITS[width],
                      'rowColumns': ['connected', 'blocked', 'borderCount', 'fullOverlayCount'], 'rows': rows})
    data = {'schema': 1, 'spriteBounds': list(sprite), 'templates': templates,
            'sidePassOrder': ['material', 'optional_border', 'optional_full_overlay'],
            'scope': 'Complete count/admission rows use shared native lateral templates; no per-combination framebuffer claim'}
    scenario = {'blockedCases': 32768, 'blockedTemplates': 192, 'nativeBlockedTemplates': 168}
    return data, parts, scenario


class GeometryBlockedToolsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data, cls.parts, cls.scenario = blocked_fixture()

    def validate(self, data=None, parts=None, scenario=None):
        return geometry._validate_blocked(data if data is not None else self.data,
                                          parts if parts is not None else self.parts,
                                          scenario if scenario is not None else self.scenario,
                                          (.25, .5, .5, .75))

    def changed_row(self, width, index):
        parts = list(self.parts)
        parts[width] = dict(parts[width])
        parts[width]['rows'] = list(parts[width]['rows'])
        parts[width]['rows'][index] = deepcopy(parts[width]['rows'][index])
        return parts, parts[width]['rows'][index]

    def changed_template(self, identifier):
        data = dict(self.data)
        data['templates'] = list(data['templates'])
        data['templates'][identifier] = deepcopy(data['templates'][identifier])
        return data, data['templates'][identifier]

    def test_complete_exhaustive_blocked_inputs_reconcile_native_templates(self):
        result = self.validate()
        self.assertEqual(result['blockedCases'], 32768)
        self.assertEqual(result['nativeBlockedTemplates'], 168)
        self.assertEqual(result['blockedFullOverlayReferences'], 172032)
        self.assertEqual(result['blockedBorderReferences'], 338688)

    def test_missing_width_row_or_native_template_cannot_close_matrix(self):
        with self.assertRaises(ValueError): self.validate(parts=self.parts[:-1])
        parts = list(self.parts); parts[0] = dict(parts[0]); parts[0]['rows'] = parts[0]['rows'][:-1]
        with self.assertRaises(ValueError): self.validate(parts=parts)
        data = dict(self.data); data['templates'] = data['templates'][:-1]
        with self.assertRaises(ValueError): self.validate(data=data)

    def test_blocked_row_counts_do_not_excuse_wrong_masks_or_surface_admission(self):
        for mutation in ('mask', 'surface', 'count', 'blocked', 'open_surface'):
            with self.subTest(mutation=mutation):
                parts, row = self.changed_row(0, 65)
                if mutation == 'mask': row['borders'][0][1] ^= 3
                if mutation == 'surface': row['borders'][0][0] = 0
                if mutation == 'count': row['values'][2] += 1
                if mutation == 'blocked': row['values'][1] = 0
                if mutation == 'open_surface': row['borders'].append([len(geometry._pipe_rectangles(0, 1, 0, 0)) - 1, 1])
                with self.assertRaises(ValueError): self.validate(parts=parts)

    def test_every_full_overlay_reference_is_exact_native_geometry(self):
        for replacement in (4, 168, True):
            with self.subTest(replacement=replacement):
                parts, row = self.changed_row(0, 65)
                row['fullTemplates'][0] = replacement
                with self.assertRaises(ValueError): self.validate(parts=parts)
        parts, row = self.changed_row(0, 65)
        row['fullTemplates'].reverse()
        with self.assertRaises(ValueError): self.validate(parts=parts)

    def test_native_template_positions_uv_color_normal_and_policy_are_checked(self):
        for mutation in ('position', 'uv', 'color', 'normal', 'tint', 'diffuse', 'lateral'):
            with self.subTest(mutation=mutation):
                data, row = self.changed_template(0)
                quad = row['nativeQuads'][0]
                if mutation == 'position': quad['words'][0] = 0
                if mutation == 'uv': quad['words'][4] = 0
                if mutation == 'color': quad['words'][3] = 0
                if mutation == 'normal': quad['words'][6] = 0
                if mutation == 'tint': quad['tintIndex'] = 0
                if mutation == 'diffuse': quad['diffuse'] = True
                if mutation == 'lateral': row['lateral'] = row['arm']
                with self.assertRaises(ValueError): self.validate(data=data)

    def test_full_width_zero_area_templates_are_explicitly_omitted(self):
        data, row = self.changed_template(168); row['omitted'] = False
        with self.assertRaises(ValueError): self.validate(data=data)
        data, row = self.changed_template(168); row['nativeQuads'] = [deepcopy(self.data['templates'][0]['nativeQuads'][0])]
        with self.assertRaises(ValueError): self.validate(data=data)
        parts, row = self.changed_row(7, 65); row['fullTemplates'] = [168]; row['values'][3] = 1
        with self.assertRaises(ValueError): self.validate(parts=parts)

    def test_declared_dimensions_pass_order_scope_and_counts_cannot_drift(self):
        for field, value in (('sidePassOrder', ['material', 'optional_full_overlay', 'optional_border']),
                             ('scope', 'all combinations rendered'), ('spriteBounds', [0, 1, 0, 1])):
            data = dict(self.data); data[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(data=data)
        parts = list(self.parts); parts[0] = dict(parts[0]); parts[0]['widthIndex'] = 1
        with self.assertRaises(ValueError): self.validate(parts=parts)
        with self.assertRaises(ValueError): self.validate(scenario=dict(self.scenario, blockedCases=32767))


def boundary_fixture():
    """Synthetic packed observations of all partial masks; not native qualification evidence."""
    sprite = (.25, .5, .5, .75)
    rows = []
    for crossing, boundary, mask in itertools.product((False, True), range(6), range(64)):
        minimum, maximum = [.125, .25, .375], [.875, .75, .625]
        component = geometry.FACE_AXIS[boundary]
        if geometry.FACE_SIGN[boundary] < 0:
            minimum[component] = -.25 if crossing else 0
        else:
            maximum[component] = 1.25 if crossing else 1
        general, selected, buckets = [], [], [0] * 6
        for face_index, face in enumerate(geometry.FACES):
            axis = geometry.FACE_AXIS[face_index]
            reaches = minimum[axis] <= 0 if geometry.FACE_SIGN[face_index] < 0 else maximum[axis] >= 1
            if not reaches or mask & (1 << face_index):
                quad = packed_quad(geometry._rectangle(face, minimum, maximum, mirror_down=True),
                                   geometry._normal(face), sprite)
                if reaches:
                    selected.append(quad); buckets[face_index] += 1
                else:
                    general.append(quad)
        rows.append({'crossing': crossing, 'boundary': geometry.FACES[boundary], 'mask': mask,
                     'bounds': minimum + maximum, 'quads': len(general) + len(selected),
                     'generalCount': len(general), 'faceBucketCounts': buckets, 'nativeQuads': general + selected})
    return {'schema': 1, 'spriteBounds': list(sprite), 'cases': rows}


class GeometryBoundaryToolsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data = boundary_fixture()

    def validate(self, data=None, scenario=None):
        return geometry._validate_boundaries(self.data if data is None else data,
                                             {'partialMaskCases': 768} if scenario is None else scenario)

    def changed_row(self, index):
        data = dict(self.data); data['cases'] = list(self.data['cases'])
        data['cases'][index] = deepcopy(data['cases'][index])
        return data, data['cases'][index]

    def test_complete_touched_and_crossed_native_face_matrix(self):
        summary = self.validate()
        self.assertEqual(summary['partialMaskCases'], 768)
        self.assertEqual(summary['partialNativeQuads'], 4224)
        self.assertEqual(summary['partialGeneralQuads'], 3840)
        self.assertEqual(summary['partialCullQuads'], 384)

    def test_missing_crossing_face_or_mask_inventory_rejected(self):
        data = dict(self.data); data['cases'] = data['cases'][:384]
        with self.assertRaises(ValueError): self.validate(data)
        for field, value in (('boundary', 'UP'), ('mask', 1), ('crossing', True), ('crossing', 0)):
            data, row = self.changed_row(0); row[field] = value
            with self.subTest(field=field, value=value), self.assertRaises(ValueError): self.validate(data)

    def test_interior_faces_cannot_be_culled_or_selected_face_omitted(self):
        for mutation in ('interior_bucket', 'missing_selected', 'general', 'all_culled'):
            data, row = self.changed_row(1)
            if mutation == 'interior_bucket': row['faceBucketCounts'][1] = 1
            if mutation == 'missing_selected': row['faceBucketCounts'][0] = 0
            if mutation == 'general': row['generalCount'] = 4
            if mutation == 'all_culled': row['nativeQuads'] = []
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): self.validate(data)

    def test_native_partial_bounds_uv_normals_and_color_checked(self):
        for mutation in ('bounds', 'position', 'uv', 'normal', 'color', 'reorder'):
            data, row = self.changed_row(0)
            quad = row['nativeQuads'][0]
            if mutation == 'bounds': row['bounds'][0] = 0
            if mutation == 'position': quad['words'][0] = 0
            if mutation == 'uv': quad['words'][4] = 0
            if mutation == 'normal': quad['words'][6] = 0
            if mutation == 'color': quad['words'][3] = 0
            if mutation == 'reorder': row['nativeQuads'][0], row['nativeQuads'][1] = row['nativeQuads'][1], row['nativeQuads'][0]
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): self.validate(data)

    def test_crossed_and_touched_bounds_are_distinct_native_corpora(self):
        data, row = self.changed_row(384)
        row['bounds'] = list(self.data['cases'][0]['bounds'])
        row['nativeQuads'] = deepcopy(self.data['cases'][0]['nativeQuads'])
        with self.assertRaises(ValueError): self.validate(data)

    def test_partial_receipt_and_numeric_fields_are_strict(self):
        with self.assertRaises(ValueError): self.validate(scenario={'partialMaskCases': 767})
        for field, value in (('mask', False), ('generalCount', 5.0), ('quads', True), ('bounds', [float('nan')] * 6)):
            data, row = self.changed_row(0); row[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(data)


def material_row(case, catalog):
    """Encode synthetic observations only; no native JVM or fixture is exercised."""
    import base64
    words, faces, sprites, tints, diffuse = [], [], [], [], []
    for face, low, high, layer_index, layer in geometry._material_expected_quads(case):
        quad = packed_quad(geometry._rectangle(face, low, high), geometry._normal(face),
                           catalog[layer['spriteId']], geometry._color_word(layer['argb']))
        words.extend(quad['words']); faces.append(geometry.FACES.index(face)); tints.append(-1); diffuse.append(True)
        sprites.append(next(index for index, candidate in enumerate(case['layers']) if candidate['spriteId'] == layer['spriteId']))
    native = struct.pack('<' + 'i' * len(words), *words)
    return {'case': deepcopy(case), 'thicknessBits': struct.unpack('<I', struct.pack('<f', case['thickness']))[0],
            'quads': len(faces), 'wordsBase64': base64.b64encode(native).decode('ascii'),
            'nativeFaceOrdinals': faces, 'nativeSpriteIndices': sprites, 'nativeTintIndices': tints, 'nativeDiffuse': diffuse}


def material_fixture():
    """Complete synthetic material matrix for rejection tests, never execution evidence."""
    cases = list(geometry._material_expected_cases())
    catalog, observations, native_uv = {}, {}, {'stone': (.25, .5, .5, .75)}
    for index, (name, native) in enumerate(geometry.MATERIAL_SPRITES.items()):
        key = geometry.MATERIAL_PREFIX + name
        uv = native_uv.setdefault(native, ((index % 8) / 8, (index % 8 + 1) / 8, (index // 8) / 8, (index // 8 + 1) / 8))
        catalog[key] = uv
        observations[key] = {'nativeName': 'minecraft:blocks/' + native, 'minU': uv[0], 'maxU': uv[1],
                             'minV': uv[2], 'maxV': uv[3], 'width': 16, 'height': 16}
    counts = geometry._material_part_case_counts()
    parts, index, total, emission, plans = {}, 0, 0, 0, 0
    cache = {}
    for part, count in enumerate(counts):
        rows = []
        for case in cases[index:index + count]:
            key = (case['thickness'], case['connected'], tuple(tuple(layer.items()) for layer in case['layers']))
            if key not in cache:
                cache[key] = material_row(case, catalog)
            row = dict(cache[key]); row['case'] = case
            rows.append(row)
            total += row['quads']; plans += bool(row['quads'])
            emission += sum(layer['emission'] for *_, layer in geometry._material_expected_quads(case))
        parts[f'data/geometry-material_part{part}.json'] = {'schema': 1, 'part': part, 'rows': rows}
        index += count
    manifest = {'schema': 1, 'cases': 20744, 'familyCounts': dict(geometry.MATERIAL_FAMILY_COUNTS),
                'parts': list(parts), 'spriteCatalog': observations, 'plansCreated': plans, 'plansRetired': plans,
                'emptySelections': 20744 - plans, 'quads': total, 'emissionQuads': emission,
                'packing': 'quad-major 28 signed int32 words, little-endian, Base64; native ITEM format',
                'scope': 'complete bounded native bake matrix; separate six representative world plans; supplied consumer policies, not owner adapter migration',
                'invalidLaserTypeScope': 'Fresh rejected fixture admission only; does not reproduce or repair donor singleton active-state leakage',
                'ownerRouteScope': 'Input dispatch compatibility only; material/type registration reachability is not qualified',
                'worldRepresentatives': geometry._material_world_cases(),
                'partition': {'slots': 44, 'maxPartRowBytes': 3500000, 'fixedCaseBytes': 2500,
                              'perQuadBytes': 256, 'emptyTails': True}}
    return manifest, parts, catalog


class GeometryMaterialPolicyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.manifest, cls.parts, cls.catalog = material_fixture()

    def test_complete_bake_matrix_and_all_raw_attributes(self):
        summary = geometry._validate_materials(self.manifest, self.parts)
        self.assertEqual(20744, summary['materialCases'])
        self.assertEqual(326472, summary['materialNativeQuads'])
        self.assertEqual(1896, summary['materialEmissionQuads'])
        self.assertEqual(15742, summary['materialPlansRetired'])
        self.assertFalse(summary['materialOwnerMigrationClaimed'])
        self.assertFalse(summary['materialItemFullbrightClaimed'])

    def test_independent_alias_context_and_default_paint_policy(self):
        cases = list(geometry._material_expected_cases())
        self.assertEqual([5122, 5378, 3074, 769, 6401], [sum(c['family'] == family for c in cases) for family in geometry.MATERIAL_FAMILY_COUNTS])
        self.assertEqual('material_20743', cases[-1]['id'])
        for alias, width, level in geometry.MATERIAL_CABLE_ALIASES:
            item = geometry._material_case(0, 'cable', alias, width, 12, 'item', insulation=level)
            default = geometry._material_case(0, 'cable', alias, width, 12, 'default', insulation=level)
            explicit = geometry._material_case(0, 'cable', alias, width, 12, 'explicit_default', insulation=level)
            self.assertEqual(default['layers'], explicit['layers'])
            self.assertEqual(item['layers'], default['layers'])
            self.assertEqual(0x404040, explicit['inputs']['paintRgb'])
        small = geometry._material_case(0, 'fluid', 'SMALL', 2, 12, 'default', wood=True)
        tiny = geometry._material_case(0, 'fluid', 'TINY', 1, 12, 'default', wood=True)
        self.assertTrue(small['layers'][0]['spriteId'].endswith('/wood_small'))
        self.assertTrue(tiny['layers'][0]['spriteId'].endswith('/pipe_tiny'))
        self.assertEqual(geometry._signed_word(0xff215789), small['layers'][0]['argb'])

    def test_laser_current_cutout_fallback_excludes_other_layer_emission(self):
        for mask in range(64):
            cutout = geometry._material_case(0, 'laser', 'NORMAL', 2, mask, 'active_painted', 0xffffff,
                                             effective='CUTOUT', current='CUTOUT')
            self.assertEqual(3, len(cutout['layers']))
            self.assertFalse(any(layer['emission'] for layer in cutout['layers']))
            bloom = geometry._material_case(0, 'laser', 'NORMAL', 2, mask, 'active_painted', 0xffffff, current='BLOOM')
            self.assertEqual(bool(mask), bool(bloom['layers']))
            for _, low, high, _, _ in geometry._material_expected_quads(bloom):
                self.assertTrue(any(0 < low[axis] == high[axis] < 1 for axis in range(3)) or low != high)

    def test_part_paths_and_greedy_boundaries_cannot_be_replaced_by_subset(self):
        self.assertEqual([497,496,495,494,495,458,446,440,444,469,615,491,491,493,492,490,494,492,490,493,
                          492,505,480,504,428,317,308,328,327,309,317,485,1014,1032,882,863,965,800,613,0,0,0,0,0],
                         geometry._material_part_case_counts())
        for field, value in (('parts', self.manifest['parts'][:-1]), ('cases', 1), ('familyCounts', {'cable': 5122})):
            manifest = dict(self.manifest); manifest[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                geometry._validate_materials(manifest, self.parts)
        parts = dict(self.parts); path = self.manifest['parts'][0]
        parts[path] = dict(parts[path]); parts[path]['rows'] = parts[path]['rows'][:-1]
        with self.assertRaises(ValueError): geometry._validate_materials(self.manifest, parts)

    def test_native_catalog_aliases_and_partition_registration_are_fixed(self):
        manifest = deepcopy(self.manifest)
        manifest['spriteCatalog'][geometry.MATERIAL_PREFIX + 'restrictive']['width'] = 32
        with self.assertRaises(ValueError): geometry._validate_materials(manifest, self.parts)
        for key, value in (('slots', 43), ('maxPartRowBytes', 4000000), ('fixedCaseBytes', 1), ('emptyTails', 1)):
            manifest = dict(self.manifest); manifest['partition'] = dict(self.manifest['partition']); manifest['partition'][key] = value
            with self.subTest(key=key), self.assertRaises(ValueError): geometry._validate_materials(manifest, self.parts)
        parts = dict(self.parts); parts['data/geometry-material_part44.json'] = {'schema': 1, 'part': 44, 'rows': []}
        with self.assertRaises(ValueError): geometry._validate_materials(self.manifest, parts)

    def test_ordered_sprite_tint_paint_and_emission_inputs_are_not_trusted(self):
        cases = geometry._material_world_cases()
        for case in cases:
            reference = material_row(case, self.catalog)
            for field, value in (('nativeFaceOrdinals', [5] * reference['quads']),
                                 ('nativeTintIndices', [0] * reference['quads']),
                                 ('nativeDiffuse', [False] * reference['quads'])):
                row = deepcopy(reference); row[field] = value
                with self.subTest(case=case['id'], field=field), self.assertRaises(ValueError):
                    geometry._material_validate_row(row, case, self.catalog)
            row = deepcopy(reference); row['case']['inputs']['ownerRouteCompatible'] = False
            with self.assertRaises(ValueError): geometry._material_validate_row(row, case, self.catalog)
            row = deepcopy(reference); row['case']['layers'][0]['argb'] = -1 if case['layers'][0]['argb'] != -1 else 0
            with self.assertRaises(ValueError): geometry._material_validate_row(row, case, self.catalog)

    def test_full_native_words_reject_attribute_corruption_even_with_right_counts(self):
        import base64
        case = geometry._material_world_cases()[2]
        reference = material_row(case, self.catalog)
        raw = base64.b64decode(reference['wordsBase64'])
        for offset, value in ((0, 0x7fc00000), (12, 0), (16, 0), (24, 0)):
            damaged = bytearray(raw); struct.pack_into('<I', damaged, offset, value)
            row = deepcopy(reference); row['wordsBase64'] = base64.b64encode(damaged).decode('ascii')
            with self.subTest(offset=offset), self.assertRaises(ValueError):
                geometry._material_validate_row(row, case, self.catalog)

    def test_native_guarded_empty_rows_still_require_exact_inputs(self):
        guards = list(geometry._material_expected_cases())[-8:]
        for case in guards:
            row = material_row(case, self.catalog)
            self.assertEqual((0, 0), geometry._material_validate_row(row, case, self.catalog))
            row['case']['inputs']['validType'] = not row['case']['inputs']['validType']
            with self.assertRaises(ValueError): geometry._material_validate_row(row, case, self.catalog)


def oriented_fixture(shared_sprites=None):
    """Synthetic raw buffers for the policy oracle, without invoking Minecraft."""
    sprite_names = list(geometry._ORIENTED_SPRITES.values()) + ['minecraft:blocks/glowstone']
    sprites = {name: (.02 + index * .12, .10 + index * .12, .05, .15) for index, name in enumerate(sprite_names)}
    if shared_sprites is not None:
        sprites.update({name: tuple(bounds) for name, bounds in shared_sprites.items() if name in sprites})
    rows = []
    for inputs, policy_passes in geometry._oriented_inputs():
        row = dict(inputs); row['passes'] = []
        for kind, route, light, name in policy_passes:
            face = row['face']
            item = packed_quad(geometry._rectangle(face, (0, 0, 0), (1, 1, 1)), geometry._normal(face), sprites[name])['words']
            block = list(item)
            for vertex in range(4): block[vertex * 7 + 6] = light[0] | light[1] << 16
            row['passes'].append({'kind': kind, 'route': route, 'requestedLight': list(light), 'nativeSprite': name,
                                  'spriteBounds': list(sprites[name]), 'nativeFace': face, 'itemWordsBefore': item,
                                  'itemWordsAfter': list(item), 'blockWords': block, 'vertices': 4, 'strideBytes': 28,
                                  'nativeFlatCalls': 1, 'nativeReturned': True, 'bufferReset': True})
        rows.append(row)
    data = {'schema': 1, 'scope': geometry._ORIENTED_SCOPE, 'frontOrder': list(geometry.FACES), 'faceOrder': list(geometry.FACES),
            'normalSprites': dict(geometry._ORIENTED_SPRITES), 'emissiveSprite': 'minecraft:blocks/glowstone',
            'lightOverride': geometry._ORIENTED_LIGHT_OVERRIDE, 'position': [0, 0, 0], 'bounds': [0, 0, 0, 1, 1, 1],
            'materialArgb': -1, 'diffuse': False, 'mirrorDownV': False, 'nativeByteOrder': 'LITTLE_ENDIAN',
            'forgeLightPipelineEnabled': True, 'rows': rows,
            'summary': {'rows': 864, 'simpleRows': 288, 'fireboxRows': 576, 'nativePasses': 800, 'nativeVertices': 3200,
                        'simpleOverlays': 144, 'simpleDisabledBloom': 36, 'fireboxOverlays': 80, 'fireboxFallback': 60,
                        'missingNormalRows': 288, 'plansCreated': 32, 'plansRetired': 32}}
    scenario = {'orientedPolicyRows': 864, 'orientedNativePasses': 800, 'orientedPlansRetired': 32}
    return data, scenario


class GeometryOrientedPolicyTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.base = oriented_fixture()

    def validate(self, data=None, scenario=None):
        return geometry._validate_oriented(data if data is not None else self.base[0],
                                           scenario if scenario is not None else self.base[1])

    def row(self, data, identity):
        return next(row for row in data['rows'] if row['id'] == identity)

    def test_complete_native_policy_matrix_and_scoped_counts(self):
        result = self.validate()
        self.assertEqual(864, len(set(result['orientedInputIds'])))
        self.assertEqual(800, result['orientedNativePasses'])
        self.assertEqual(32, result['orientedPlansRetired'])
        self.assertEqual({'BLOOM': 92, 'CUTOUT': 72, 'CUTOUT_MIPPED': 636}, result['orientedRoutes'])
        self.assertNotIn('cases', result)

    def test_literal_simple_face_table_matches_independent_rotation_geometry(self):
        for inputs, _ in geometry._oriented_inputs():
            if inputs['renderer'] != 'simple_oriented': continue
            front = geometry._normal(inputs['front']); face = geometry._normal(inputs['face'])
            left = (0, 0, -1) if front[1] else geometry._cross((0, 1, 0), front)
            top = (-1, 0, 0) if front[1] else (0, 1, 0)
            role_vectors = {'FRONT': front, 'BACK': tuple(-v for v in front), 'LEFT': left,
                            'RIGHT': tuple(-v for v in left), 'TOP': top, 'BOTTOM': tuple(-v for v in top)}
            self.assertEqual(face, role_vectors[inputs['slot']], inputs['id'])

    def test_representative_rows_omitted_or_duplicated_cannot_complete_matrix(self):
        for mutate in ('omit', 'duplicate', 'reorder'):
            data = deepcopy(self.base[0])
            if mutate == 'omit': data['rows'].pop()
            elif mutate == 'duplicate': data['rows'][1] = deepcopy(data['rows'][0])
            else: data['rows'][0], data['rows'][1] = data['rows'][1], data['rows'][0]
            with self.subTest(mutate=mutate), self.assertRaises(ValueError): self.validate(data=data)

    def test_simple_overlay_retains_normal_sprite_and_setting_independent_bloom_bucket(self):
        identity = 'soc_DOWN_NORTH_e1_l0_b1'
        for field, value in (('nativeSprite', 'minecraft:blocks/glowstone'), ('route', 'CUTOUT'), ('requestedLight', [240, 240])):
            data = deepcopy(self.base[0]); self.row(data, identity)['passes'][1][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(data=data)

    def test_vertical_front_special_roles_are_mandatory(self):
        for identity, wrong_slot in (('soc_DOWN_NORTH_e0_l0_b0', 'TOP'), ('soc_UP_WEST_e0_l0_b0', 'LEFT')):
            data = deepcopy(self.base[0]); self.row(data, identity)['slot'] = wrong_slot
            with self.subTest(identity=identity), self.assertRaises(ValueError): self.validate(data=data)

    def test_firebox_requires_both_sprites_and_lateral_nonfront_face(self):
        for identity in ('fb_NORTH_EAST_n0_e1_l1_b1', 'fb_NORTH_NORTH_n1_e1_l1_b1', 'fb_NORTH_UP_n1_e1_l1_b1'):
            data = deepcopy(self.base[0]); row = self.row(data, identity)
            row['passes'].append(deepcopy(self.row(data, 'fb_NORTH_EAST_n1_e1_l1_b1')['passes'][-1]))
            with self.subTest(identity=identity), self.assertRaises(ValueError): self.validate(data=data)

    def test_firebox_fallback_stays_fullbright_when_setting_or_bloom_disabled(self):
        for identity in ('fb_NORTH_EAST_n1_e1_l0_b1', 'fb_NORTH_EAST_n1_e1_l1_b0'):
            data = deepcopy(self.base[0]); native = self.row(data, identity)['passes'][1]
            native['requestedLight'] = [0, 0]
            for vertex in range(4): native['blockWords'][vertex * 7 + 6] = 0
            with self.subTest(identity=identity), self.assertRaises(ValueError): self.validate(data=data)

    def test_native_words_and_borrowed_arrays_are_reconciled(self):
        for field, index in (('itemWordsBefore', 4), ('itemWordsAfter', 3), ('blockWords', 6), ('blockWords', 4)):
            data = deepcopy(self.base[0]); native = data['rows'][0]['passes'][0]
            native[field][index] ^= 0x00400000
            with self.subTest(field=field, index=index), self.assertRaises(ValueError): self.validate(data=data)

    def test_every_actual_native_call_and_owned_plan_retirement_required(self):
        for change in ('nativeFlatCalls', 'nativeReturned', 'bufferReset', 'plansRetired', 'receipt'):
            data = deepcopy(self.base[0]); scenario = deepcopy(self.base[1])
            if change in ('nativeFlatCalls', 'nativeReturned', 'bufferReset'):
                data['rows'][0]['passes'][0][change] = 0 if change == 'nativeFlatCalls' else False
            elif change == 'plansRetired': data['summary']['plansRetired'] = 31
            else: scenario['orientedPolicyRows'] = 863
            with self.subTest(change=change), self.assertRaises(ValueError): self.validate(data=data, scenario=scenario)

    def test_scope_typed_fields_and_atlas_identity_cannot_be_forged(self):
        for change in ('scope', 'bool', 'flag', 'atlas'):
            data = deepcopy(self.base[0])
            if change == 'scope': data['scope'] = 'actual bloom framebuffer and live world'
            elif change == 'bool': data['rows'][0]['passes'][0]['nativeFlatCalls'] = True
            elif change == 'flag': data['rows'][0]['normalPresent'] = 1
            else: data['rows'][1]['passes'][0]['spriteBounds'][0] += .001
            with self.subTest(change=change), self.assertRaises(ValueError): self.validate(data=data)


class GeometryWorldTest(unittest.TestCase):
    def setUp(self):
        self.data, self.scenario, self.images = world_fixture()

    def test_complete_native_upload_shapes_and_ownership(self):
        summary = geometry._validate_world(self.data, self.scenario, self.images)
        self.assertEqual(12, len(summary['cases']))
        self.assertEqual(26, summary['ownedPlansRetired'])
        self.assertEqual(256, summary['nativeBackgroundCellsPerPublication'])

    def test_exact_ground_grid_rejects_missing_duplicate_displaced_and_reversed_faces(self):
        base = world_ground_words()
        for change in ('missing', 'duplicate', 'height', 'off_grid', 'reverse', 'uv_corner'):
            words = list(base)
            if change == 'missing': words = words[:-28]
            elif change == 'duplicate': words[28:56] = words[:28]
            elif change == 'height': words[1] = struct.unpack('<i', struct.pack('<f', 4.001))[0]
            elif change == 'off_grid': words[0] = struct.unpack('<i', struct.pack('<f', .001))[0]
            elif change == 'reverse': words[:28] = [word for vertex in (0, 3, 2, 1) for word in words[vertex * 7:(vertex + 1) * 7]]
            else: words[4] = struct.unpack('<i', struct.pack('<f', .14))[0]
            with self.subTest(change=change), self.assertRaises(ValueError): geometry._world_ground(words)
        rounded = list(base); rounded[0] = struct.unpack('<i', struct.pack('<f', -1.1920928955078125e-7))[0]
        self.assertEqual(256, len(geometry._world_ground(rounded)['topology']))

    def test_ground_layer_inventory_and_empty_fixture_classification_are_required(self):
        for change in ('missing', 'extra', 'fixture_object'):
            data = deepcopy(self.data)
            if change == 'missing': del data['cases'][0]['layers']['CUTOUT_MIPPED']
            elif change == 'extra': data['cases'][0]['layers']['UNREGISTERED'] = data['cases'][0]['layers']['CUTOUT_MIPPED']
            else:
                ground = data['cases'][0]['layers']['CUTOUT_MIPPED']
                ground['objects']['machine'] = [ground['words'][:28]]
            with self.subTest(change=change), self.assertRaises(ValueError):
                geometry._validate_world(data, self.scenario, self.images)

    def test_ground_topology_stable_but_native_lighting_can_change(self):
        data = deepcopy(self.data)
        ground = data['cases'][1]['layers']['CUTOUT_MIPPED']
        ground['words'][6] = 16 | 224 << 16
        digest = geometry.hashlib.sha256(struct.pack('<' + 'i' * len(ground['words']), *ground['words'])).hexdigest()
        ground['sha256'] = ground['cpuSha256'] = digest
        self.assertEqual(6, geometry._validate_world(data, self.scenario, self.images)['worldCases'])
        for vertex in range(4):
            offset = vertex * 7 + 4
            old_u = struct.unpack('<f', struct.pack('<i', ground['words'][offset]))[0]
            ground['words'][offset] = struct.unpack('<i', struct.pack('<f', .125 + .15625 - old_u))[0]
        digest = geometry.hashlib.sha256(struct.pack('<' + 'i' * len(ground['words']), *ground['words'])).hexdigest()
        ground['sha256'] = ground['cpuSha256'] = digest
        self.assertEqual(256, len(geometry._world_ground(ground['words'])['topology']))
        with self.assertRaises(ValueError): geometry._validate_world(data, self.scenario, self.images)

    def test_omitted_state_or_view_cannot_close_world_scope(self):
        for field in ('cases', 'cameras'):
            data = deepcopy(self.data); data[field].pop()
            with self.subTest(field=field), self.assertRaises(ValueError):
                geometry._validate_world(data, self.scenario, self.images)

    def test_full_buffer_and_cpu_hash_are_independently_reconciled(self):
        for field in ('sha256', 'cpuSha256', 'words', 'objects', 'vertices', 'litVertices'):
            data = deepcopy(self.data); layer = data['cases'][0]['layers']['SOLID']
            if field == 'words': layer[field][0] += 100
            elif field == 'objects': layer[field]['machine'].pop()
            elif field in ('sha256', 'cpuSha256'): layer[field] = '0' * 64
            else: layer[field] += 1
            with self.subTest(field=field), self.assertRaises(ValueError):
                geometry._validate_world(data, self.scenario, self.images)

    def test_native_face_admission_rejects_wrong_paint_uv_position_and_light(self):
        expected = geometry._world_expected('full', 'machine', 'SOLID', self.data['cases'][0]['spriteBounds'])[0]
        words = self.data['cases'][0]['layers']['SOLID']['objects']['machine'][0]
        for offset, replacement in ((0, 0), (3, -1), (4, 0), (6, 241)):
            candidate = list(words); candidate[offset] = replacement
            with self.subTest(offset=offset), self.assertRaises(ValueError):
                geometry._world_quad(candidate, expected, 'mutated')

    def test_no_owner_worker_or_gl_boundary_can_be_faked(self):
        for field, value in (('captureThread', 12), ('publicationThread', 12), ('workerThread', 11),
                             ('workerThread', 14), ('workerGlAbsent', False), ('generation', 2)):
            data = deepcopy(self.data); data['cases'][1][field] = value
            with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                geometry._validate_world(data, self.scenario, self.images)

    def test_actual_dynamic_variant_callbacks_are_required(self):
        for field in ('actualStateCalls', 'extendedStateCalls', 'modelCalls'):
            data = deepcopy(self.data)
            if field == 'modelCalls': del data[field]['1:machine:3:SOLID:worker']
            else: data[field] = 0
            with self.subTest(field=field), self.assertRaises(ValueError):
                geometry._validate_world(data, self.scenario, self.images)

    def test_world_camera_pose_interval_dimensions_and_unique_pixels(self):
        for field, value in (('yaw', 0), ('tick', 21), ('frame', 101), ('height', 539), ('direction', 'north')):
            data = deepcopy(self.data); data['cameras'][1][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                geometry._validate_world(data, self.scenario, self.images)
        images = dict(self.images); images['screenshots/geometry-world_south.png'] = images['screenshots/geometry-world_north.png']
        with self.assertRaises(ValueError): geometry._validate_world(self.data, self.scenario, images)

    def test_cleanup_raw_counts_and_borrowed_ownership_are_required(self):
        for field, value in (('ownedWorkerThreadIds', []), ('deletedBufferIds', [1, 2, 3]), ('ownedBufferIds', [1, 1, 2, 3]),
                             ('liveWorkers', 1), ('liveBuffers', 1), ('livePlans', 1), ('plansRetired', 11),
                             ('plansCreated', 6), ('borrowedAtlasAlive', False), ('borrowedAtlasTexture', 0)):
            scenario = dict(self.scenario); scenario[field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                geometry._validate_world(self.data, scenario, self.images)


class GeometryNumericToolsTest(unittest.TestCase):
    def test_adjacent_axis_normal_codes_cannot_masquerade_as_float_quantization(self):
        vertices = geometry._rectangle('EAST', (0, 0, 0), (1, 1, 1))
        for replacement in (126, 127 | 1 << 8, 126 | 1 << 8, 128):
            row = packed_quad(vertices, (1, 0, 0))
            for vertex in range(4): row['words'][vertex * 7 + 6] = replacement
            with self.subTest(replacement=replacement), self.assertRaises(ValueError):
                geometry._packed_quad(row, vertices, (1, 0, 0), (.25, .5, .5, .75), -1, 'adjacent normal')

    def setUp(self):
        self.sprite = (.25, .5, .5, .75)
        self.vertices = geometry._rectangle('DOWN', (-.25, .125, -.5), (.75, .875, .25), mirror_down=True)
        self.normal = (0, -1, 0)
        self.quad = packed_quad(self.vertices, self.normal)

    def validate_quad(self, row=None):
        return geometry._packed_quad(self.quad if row is None else row, self.vertices, self.normal,
                                     self.sprite, -1, 'fixture')

    def test_nonunit_reflected_and_sheared_samples_are_independently_decoded(self):
        for face in geometry.FACES:
            vertices = geometry._rectangle(face, (-.25, .125, -.5), (.75, .875, .25), mirror_down=True)
            for compound in (False, True):
                normal = geometry._compound_normal(face) if compound else geometry._normal(face)
                points = [geometry._compound_vertex(point) for point in vertices] if compound else vertices
                row = packed_quad(points, normal)
                with self.subTest(face=face, compound=compound):
                    self.assertEqual(28, len(geometry._packed_quad(row, points, normal, self.sprite, -1, face)))

    def test_uv_attachment_color_normal_padding_and_face_cannot_be_excused(self):
        for label, offset, value in (
            ('position', 0, 0), ('uv', 4, 0), ('color', 3, 0), ('normal', 6, 0),
            ('padding', 6, self.quad['words'][6] | (1 << 24)), ('nan', 0, 0x7fc00000),
            ('boolean', 0, True), ('word_overflow', 0, 2**31),
        ):
            row = deepcopy(self.quad)
            row['words'][offset] = value
            with self.subTest(label=label), self.assertRaises(ValueError):
                self.validate_quad(row)
        row = deepcopy(self.quad); row['face'] = 'UP'
        with self.assertRaises(ValueError): self.validate_quad(row)

    def test_duplicate_and_reverse_winding_are_rejected(self):
        row = deepcopy(self.quad)
        row['words'][7:14] = row['words'][:7]
        with self.assertRaises(ValueError): self.validate_quad(row)
        row = deepcopy(self.quad)
        chunks = [row['words'][i:i + 7] for i in range(0, 28, 7)]
        row['words'] = sum(reversed(chunks), [])
        with self.assertRaises(ValueError): self.validate_quad(row)

    def test_all_pipe_inputs_have_exact_closed_form_quad_material_counts(self):
        inputs = geometry._pipe_inputs()
        self.assertEqual(1280, len(inputs))
        self.assertEqual(1280, len({row[0] for row in inputs}))
        total = 0
        for name, width, connected, smaller, covered in inputs:
            rectangles = geometry._pipe_rectangles(width, connected, smaller, covered)
            count = 6 if width == 7 else 6 + 4 * connected.bit_count()
            opened = 6 if connected == 0 else connected.bit_count() - (connected & smaller).bit_count() + (connected.bit_count() == 1)
            with self.subTest(name=name):
                self.assertEqual(count, len(rectangles))
                self.assertEqual(opened, sum(row[3] for row in rectangles))
                for face, low, high, _ in rectangles:
                    axis = geometry.FACE_AXIS[geometry.FACES.index(face)]
                    self.assertTrue(all(high[other] > low[other] for other in range(3) if other != axis))
            total += count
        self.assertEqual(21120, total)

    def test_smaller_cap_precedes_cover_shift_and_disconnected_flags_have_no_effect(self):
        for direction in range(6):
            bit = 1 << direction
            full = geometry._pipe_rectangles(2, bit, bit, bit)[-1]
            smaller = geometry._pipe_rectangles(2, bit, bit, 0)[-1]
            self.assertEqual(full, smaller)
            self.assertEqual(geometry._pipe_rectangles(2, 0, bit, bit), geometry._pipe_rectangles(2, 0, 0, 0))

    def test_channel_order_and_signed_word_round_trip(self):
        self.assertEqual(-2130804991, geometry._color_word(0x80017ffe))
        self.assertEqual(bytes((1, 127, 254, 128)), struct.pack('<i', geometry._color_word(0x80017ffe)))
        self.assertEqual(-1, geometry._color_word(0xffffffff))

    def test_hash_binds_every_native_word(self):
        first = geometry._hash_quads([self.quad])
        changed = deepcopy(self.quad); changed['words'][27] ^= 1
        self.assertNotEqual(first, geometry._hash_quads([changed]))
        self.assertRegex(first, r'^[a-f0-9]{64}$')

    def test_typed_numeric_fields_reject_nonfinite_and_boolean_values(self):
        for value in (None, True, math.inf, -math.inf, math.nan, '1', 10**1000):
            with self.subTest(value=value), self.assertRaises(ValueError): geometry._number(value, 'value')
        for value in (None, True, 1.0, 2**31):
            with self.subTest(value=value), self.assertRaises(ValueError): geometry._integer(value, 'value')


class GeometryCompleteMatrixTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data, cls.parts = static_fixture()

    def test_complete_native_attribute_matrices(self):
        data, sprite = self.data, self.data['spriteBounds']
        self.assertEqual(12, geometry._validate_geometry(data['geometry'], sprite))
        self.assertEqual(1296, geometry._validate_colors(data['colors']))
        self.assertEqual(21120, geometry._validate_pipes(data['pipes'], self.parts, sprite))
        self.assertEqual(192, geometry._validate_frames(data['frames'], sprite))
        self.assertEqual(576, geometry._validate_machine_masks(data['masks'], sprite))
        self.assertEqual(192, geometry._validate_borders(data['borders'], sprite))

    def test_complete_native_artifact_summary(self):
        summary = geometry._validate_native_inputs(self.data, self.parts)
        self.assertEqual(21120, summary['nativePipeQuads'])
        self.assertEqual(96, summary['borderCases'])
        self.assertEqual('LITTLE_ENDIAN', summary['vertexByteOrder'])

    def test_representative_native_geometry_cannot_replace_complete_inventory(self):
        with self.assertRaises(ValueError): geometry._validate_geometry(self.data['geometry'][:6], self.data['spriteBounds'])
        with self.assertRaises(ValueError): geometry._validate_colors(self.data['colors'][:12])
        with self.assertRaises(ValueError): geometry._validate_pipes(self.data['pipes'][:64], self.parts, self.data['spriteBounds'])
        with self.assertRaises(ValueError): geometry._validate_frames(self.data['frames'][:6], self.data['spriteBounds'])
        with self.assertRaises(ValueError): geometry._validate_machine_masks(self.data['masks'][:64], self.data['spriteBounds'])
        with self.assertRaises(ValueError): geometry._validate_borders(self.data['borders'][:6], self.data['spriteBounds'])

    def test_color_tuple_ids_and_all_four_vertex_values_are_checked(self):
        for field, value in [('id', 'rgba_other'), ('observedWord', 1), ('nativeColorWords', [0, 0, 1, 0]),
                             ('red', True), ('diffuse', 1), ('tint', 0)]:
            rows = list(self.data['colors']); rows[0] = dict(rows[0]); rows[0][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError): geometry._validate_colors(rows)

    def test_pipe_part_order_counts_hashes_and_exact_input_masks(self):
        for change in ('part_order', 'missing_part', 'id', 'hash', 'connected', 'quads'):
            rows = list(self.data['pipes']); rows[0] = dict(rows[0]); parts = list(self.parts)
            if change == 'part_order': parts.reverse()
            elif change == 'missing_part': parts.pop()
            elif change == 'id': rows[0]['id'] = rows[1]['id']
            elif change == 'hash': rows[0]['sha256'] = '0' * 64
            elif change == 'connected': rows[0]['connected'] = 1
            else: rows[0]['quads'] = 5
            with self.subTest(change=change), self.assertRaises(ValueError):
                geometry._validate_pipes(rows, parts, self.data['spriteBounds'])

    def test_machine_general_and_cull_buckets_must_reconcile(self):
        for index, field, value in ((0, 'inset', 0), (1, 'faceBucketCounts', [0] * 6),
                                    (64, 'generalCount', 0), (64, 'quads', 5)):
            rows = list(self.data['masks']); rows[index] = dict(rows[index]); rows[index][field] = value
            with self.subTest(index=index, field=field), self.assertRaises(ValueError):
                geometry._validate_machine_masks(rows, self.data['spriteBounds'])

    def test_frame_empty_case_must_have_no_native_output(self):
        rows = list(self.data['frames']); rows[-1] = dict(rows[-1]); rows[-1]['nativeQuads'] = rows[0]['nativeQuads'][:1]
        with self.assertRaises(ValueError): geometry._validate_frames(rows, self.data['spriteBounds'])

    def test_border_orientation_complete_matrix_and_disconnected_rule(self):
        for field, value in (('connected', 0), ('blocked', 0), ('observed', 0), ('disconnected', 1), ('face', 1)):
            rows = list(self.data['borders']); rows[1] = dict(rows[1]); rows[1][field] = value
            with self.subTest(field=field), self.assertRaises(ValueError):
                geometry._validate_borders(rows, self.data['spriteBounds'])

    def test_profile_tolerances_cannot_be_increased_in_evidence(self):
        for field in ('positionTolerance', 'uvTolerance'):
            data = dict(self.data); data[field] = 1
            with self.subTest(field=field), self.assertRaises(ValueError):
                geometry._validate_native_inputs(data, self.parts)


class PixelsImage:
    """Synthetic immutable RGBA image; never an installed native observation."""
    def __init__(self, rgba):
        self.width = self.height = 128
        self.rgba = bytes(rgba)

    def pixel(self, x, y):
        offset = (y * 128 + x) * 4
        return tuple(self.rgba[offset:offset + 4])

    def rectangle_stats(self, x, y, width, height):
        pixels = [self.pixel(xx, yy) for yy in range(y, y + height) for xx in range(x, x + width)]
        return {'count': len(pixels), 'channelMin': [min(p[c] for p in pixels) for c in range(4)],
                'channelMax': [max(p[c] for p in pixels) for c in range(4)],
                'channelSum': [sum(p[c] for p in pixels) for c in range(4)]}


def pixels_state_fixture():
    import json
    state = {str(key): 0 for key in (36006, 36010, 36007, 35725, 34016, 2976, 2980, 2979,
                                    32969, 32968, 32971, 32970, 2932, 2885, 3009, 2900, 3333, 3317)}
    state.update({'enabled:' + str(key): False for key in (3042, 2929, 3008, 2896, 32826, 2884, 2912, 3089, 36281)})
    state.update({'depthWrite': True, 'clearDepth': 1.0, 'alphaReference': 0.1, 'viewport': '[0, 0, 960, 540]',
                  'color': '[1.0, 1.0, 1.0, 1.0]', 'clearColor': '[0.0, 0.0, 0.0, 1.0]',
                  'colorMask': '[true, true, true, true]', 'projection': json.dumps([0.0] * 16),
                  'modelView': json.dumps([0.0] * 16), 'texture:33984': 1, 'texture:33985': 2,
                  'textureEnabled:33984': True, 'textureEnabled:33985': False, 'lightmapX': 0.0, 'lightmapY': 0.0})
    return state


def pixels_fixture():
    """Declared synthetic producer records with separately assembled RGBA regions."""
    sprite = (0.0, 1.0, 0.0, 1.0)
    checker_colors = (0xffe02b41, 0xff36c977, 0xff385fe1, 0xfff0c331)
    checker, blend, images = [], [], {}
    for face_name in ('min_x', 'max_x', 'min_y', 'max_y', 'min_z', 'max_z'):
        face = geometry.BOX_TO_NATIVE[face_name]
        rgba = bytearray(bytes((0, 0, 0, 255)) * (128 * 128))
        for y in range(11, 117):
            for x in range(11, 117):
                argb = 0xffffffff if x < 18 or x >= 110 or y < 18 or y >= 110 else (
                    checker_colors[(0 if y < 64 else 2) + (0 if x < 64 else 1)])
                rgba[(y * 128 + x) * 4:(y * 128 + x) * 4 + 4] = bytes(geometry._pixels_rgba(argb))
        name = 'checker_' + face_name
        image = PixelsImage(rgba)
        images['screenshots/geometry-' + name + '.png'] = image
        probes = []
        for y, x in itertools.product(range(2), repeat=2):
            px, py = (32, 96)[x], (32, 96)[y]
            argb = checker_colors[y * 2 + x]
            probes.append({'x': px, 'y': py, 'expectedArgb': geometry._signed_word(argb), 'actualArgb': geometry._signed_word(argb)})
        checker.append({'id': name, 'face': face_name.upper(), 'probes': probes,
                        'nativeWords': packed_quad(geometry._rectangle(face, (0, 0, 0), (1, 1, 1), mirror_down=True),
                                                   geometry._normal(face), sprite)['words']})
    for alpha in (0, 1, 127, 128, 254, 255):
        # Hard-code the six registered expected boundary colors independently of
        # the collector's rational expression.
        expected = {0: 0xff255395, 1: 0xff265395, 127: 0xff7c4f93,
                    128: 0xff7c4f93, 254: 0xffd24b91, 255: 0xffd34b91}[alpha]
        rgba = bytearray(bytes((37, 83, 149, 255)) * (128 * 128))
        for y in range(11, 117):
            for x in range(11, 117):
                rgba[(y * 128 + x) * 4:(y * 128 + x) * 4 + 4] = bytes(geometry._pixels_rgba(expected))
        images['screenshots/geometry-blend_' + str(alpha) + '.png'] = PixelsImage(rgba)
        blend.append({'alpha': alpha, 'foregroundRgb': 0xd34b91, 'backgroundRgb': 0x255395, 'x': 64, 'y': 64,
                      'expectedArgb': geometry._signed_word(expected), 'actualArgb': geometry._signed_word(expected)})
    state = pixels_state_fixture()
    data = {'schema': 1, 'scope': 'finite-native-ITEM-framebuffer', 'width': 128, 'height': 128,
            'checkerColors': [geometry._signed_word(value) for value in checker_colors], 'spriteBounds': list(sprite),
            'checker': checker, 'blend': blend, 'channelTolerance': 1,
            'state': {'before': deepcopy(state), 'after': deepcopy(state), 'arrayBindingBefore': 0, 'arrayBindingAfter': 0,
                      'frontFaceBefore': 2305, 'frontFaceAfter': 2305, 'attributeDepthBefore': 0, 'attributeDepthAfter': 0,
                      'clientDepthBefore': 0, 'clientDepthAfter': 0},
            'ownedResources': {'textureIds': [101, 102, 103], 'framebufferId': 104, 'depthBufferId': 105,
                               'liveTextures': [False, False, False], 'liveFramebuffer': False, 'liveDepthBuffer': False}}
    scenario = {'pixelStateBefore': deepcopy(state), 'pixelStateAfter': deepcopy(state), 'checkerViews': 6, 'alphaPixelCases': 6}
    return data, images, scenario


class GeometryPixelOracleTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.base = pixels_fixture()

    def validate(self, data=None, images=None, scenario=None):
        return geometry._validate_pixels(data if data is not None else self.base[0],
                                         images if images is not None else self.base[1],
                                         scenario if scenario is not None else self.base[2])

    def test_complete_synthetic_framebuffer_matrix(self):
        result = self.validate()
        self.assertEqual(12, len(result['cases']))
        self.assertEqual('pixel:checker_min_x', result['cases'][0])
        self.assertEqual('pixel:blend_255', result['cases'][-1])
        self.assertEqual((6, 6), (result['checkerViews'], result['alphaPixelCases']))

    def test_missing_face_alpha_boundary_or_capture_rejects(self):
        for field in ('checker', 'blend'):
            data = deepcopy(self.base[0]); data[field].pop()
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(data=data)
        images = dict(self.base[1]); images.pop('screenshots/geometry-checker_min_z.png')
        with self.assertRaises(ValueError): self.validate(images=images)

    def test_framebuffer_region_changed_beyond_producer_probes_rejects(self):
        for name, x, y in (('checker_min_x', 40, 41), ('blend_127', 40, 41), ('checker_max_y', 14, 50)):
            images = dict(self.base[1]); path = 'screenshots/geometry-' + name + '.png'
            rgba = bytearray(images[path].rgba); offset = (y * 128 + x) * 4
            rgba[offset] = (rgba[offset] + 40) % 256; images[path] = PixelsImage(rgba)
            with self.subTest(name=name), self.assertRaises(ValueError): self.validate(images=images)

    def test_declared_probe_cannot_replace_actual_png_or_expected_equation(self):
        for field in ('actualArgb', 'expectedArgb'):
            data = deepcopy(self.base[0]); data['blend'][2][field] ^= 0x00020000
            with self.subTest(field=field), self.assertRaises(ValueError): self.validate(data=data)
        data = deepcopy(self.base[0]); data['checker'][0]['probes'][1] = deepcopy(data['checker'][0]['probes'][0])
        with self.assertRaises(ValueError): self.validate(data=data)

    def test_checker_orientation_and_native_uv_cannot_be_forged(self):
        data = deepcopy(self.base[0]); data['checker'][1]['uFlippedInView'] = True
        with self.assertRaises(ValueError): self.validate(data=data)
        data = deepcopy(self.base[0]); probes = data['checker'][4]['probes']
        probes[0]['expectedArgb'], probes[1]['expectedArgb'] = probes[1]['expectedArgb'], probes[0]['expectedArgb']
        with self.assertRaises(ValueError): self.validate(data=data)
        data = deepcopy(self.base[0]); data['checker'][0]['nativeWords'][4] = 0x3f000000
        with self.assertRaises(ValueError): self.validate(data=data)

    def test_exact_native_sprite_endpoints_reject_old_inset_and_adjacent_float_values(self):
        invalid = [[.000625, .999375, .000625, .999375]]
        for index, word in ((0, 1), (1, 0x3f7fffff), (2, 1), (3, 0x3f7fffff)):
            bounds = [0.0, 1.0, 0.0, 1.0]
            bounds[index] = struct.unpack('<f', struct.pack('<I', word))[0]
            invalid.append(bounds)
        for bounds in invalid:
            data = deepcopy(self.base[0]); data['spriteBounds'] = bounds
            with self.subTest(bounds=bounds), self.assertRaises(ValueError): self.validate(data=data)

    def test_all_framebuffer_alpha_including_unprobed_pixels_must_be_opaque(self):
        images = dict(self.base[1]); path = 'screenshots/geometry-blend_0.png'
        rgba = bytearray(images[path].rgba); rgba[(40 * 128 + 40) * 4 + 3] = 254; images[path] = PixelsImage(rgba)
        with self.assertRaises(ValueError): self.validate(images=images)

    def test_state_and_owned_resource_observations_are_complete(self):
        for change in ('empty_state', 'stack', 'buffer', 'texture_live', 'depth_live', 'texture_duplicate', 'receipt'):
            data = deepcopy(self.base[0]); scenario = deepcopy(self.base[2])
            if change == 'empty_state':
                data['state']['before'] = {}; data['state']['after'] = {}
                scenario['pixelStateBefore'] = {}; scenario['pixelStateAfter'] = {}
            elif change == 'stack': data['state']['clientDepthAfter'] = 1
            elif change == 'buffer': data['state']['arrayBindingAfter'] = 10
            elif change == 'texture_live': data['ownedResources']['liveTextures'][1] = True
            elif change == 'depth_live': data['ownedResources']['liveDepthBuffer'] = True
            elif change == 'texture_duplicate': data['ownedResources']['textureIds'][1] = 101
            else: scenario['pixelStateAfter']['lightmapX'] = 14
            with self.subTest(change=change), self.assertRaises(ValueError): self.validate(data=data, scenario=scenario)

    def test_booleans_and_nonfinite_values_cannot_masquerade_as_numeric_evidence(self):
        for change in ('width', 'alpha', 'state', 'live'):
            data = deepcopy(self.base[0])
            if change == 'width': data['width'] = True
            elif change == 'alpha': data['blend'][1]['alpha'] = True
            elif change == 'state': data['state']['before']['lightmapX'] = float('nan')
            else: data['ownedResources']['liveTextures'][0] = 0
            with self.subTest(change=change), self.assertRaises(ValueError): self.validate(data=data)
        scenario = deepcopy(self.base[2]); scenario['pixelStateBefore']['framebuffer'] = False
        with self.assertRaises(ValueError): self.validate(scenario=scenario)




def lighting_fixture():
    """Invented native-layout data for collector tests; never installed-run evidence."""
    sprite = (.25, .5, .5, .75)
    material, tint_a, tint_b = 0x7f9fc76d, 0x31b347d5, geometry._signed_word(0xcce3af29)
    def tinted(tint):
        values = [round((material >> shift & 255) * (tint >> shift & 255) / 255) for shift in (16, 8, 0)]
        return values[0] | values[1] << 8 | values[2] << 16 | 127 << 24
    def block_words(face, color, light=(0, 0), local=False):
        encoded = packed_quad(geometry._rectangle(face, (0, 0, 0), (1, 1, 1)),
                              geometry._normal(face), sprite, color)['words']
        vertices = [encoded[index:index + 7] for index in range(0, 28, 7)]
        if face == 'UP':
            start = next(index for index, vertex in enumerate(vertices)
                         if tuple(geometry._float_word(value) for value in vertex[:3]) == (0, 1, 0))
            vertices = vertices[start:] + vertices[:start]
        words = []
        for vertex in vertices:
            for axis in range(3):
                value = geometry._float_word(vertex[axis]) + (0 if local else (2, 12, 4)[axis])
                vertex[axis] = struct.unpack('<i', struct.pack('<f', value))[0]
            vertex[6] = light[0] | light[1] << 16
            words.extend(vertex)
        return words
    rows = []
    gray = {'asymmetric_flat', 'asymmetric_smooth', 'automatic_unlit', 'automatic_self_lit', 'actual_world'}
    for label in geometry.LIGHTING_ROW_IDS:
        face, color, light, row_material = 'UP', geometry._color_word(material), (0, 0), material
        tint = tint_a if label in ('tint_a', 'deliberate_tint_failure') else tint_b if label == 'tint_b' else None
        if label in ('tint_a', 'tint_b'):
            color = tinted(tint)
        if label in gray:
            color, light, row_material = -1, (0, 32), -1
        if label.startswith('axis_'):
            light = (16, 208) if label == 'axis_16_208' else (224, 32)
        elif label == 'emissive_enabled':
            light = (240, 240)
        elif label.startswith('direction_'):
            face = geometry.BOX_TO_NATIVE[label.removeprefix('direction_')]
            intensity = {'DOWN': 128, 'UP': 255, 'NORTH': 204, 'SOUTH': 204, 'WEST': 153, 'EAST': 153}[face]
            color, row_material = intensity | intensity << 8 | intensity << 16 | 127 << 24, 0x7fffffff
        words = block_words(face, color, light, label.startswith('local_origin_'))
        smooth = label in ('asymmetric_smooth', 'automatic_unlit', 'actual_world')
        mode = 'AUTO' if label in ('automatic_unlit', 'automatic_self_lit', 'actual_world') else 'SMOOTH' if smooth else 'FLAT'
        row = {'id': label, 'scope': 'actual_world' if label == 'actual_world' else 'finite_view',
               'mode': mode, 'vertices': 4, 'strideBytes': 28, 'words': words,
               'materialArgb': row_material, 'tintArgb': tint, 'failure': None,
               'flatCalls': int(not smooth), 'smoothCalls': int(smooth)}
        if label in ('asymmetric_smooth', 'automatic_unlit'):
            for vertex, value in enumerate((180, 205, 220, 245)):
                words[vertex * 7 + 3] = geometry._signed_word(value | value << 8 | value << 16 | 255 << 24)
        if label.startswith('axis_'):
            row.update(requestedBlockCoordinate=light[0], requestedSkyCoordinate=light[1])
        elif label.startswith('direction_'):
            row.update(face=label.removeprefix('direction_').upper(), expectedRgb=intensity,
                       itemWords=packed_quad(geometry._rectangle(face, (0, 0, 0), (1, 1, 1)),
                                             geometry._normal(face), sprite, 0x7fffffff)['words'])
        elif label.startswith('local_origin_'):
            coordinate = (-30000000, -17, -16, -1, 0, 15, 16, 29999999)[int(label.removeprefix('local_origin_'))]
            row.update(origin=[coordinate, 64, -coordinate], bufferTranslation=[-float(coordinate), -64.0, float(coordinate)])
        elif label == 'actual_world':
            row.update(nativeWorldState='orthlib_coverage_probe:geometry_machine[variant=0]', worldCombinedLight=15 << 20)
        elif label == 'deliberate_tint_failure':
            row.update(vertices=0, words=[], failure='java.lang.IllegalStateException: synthetic deliberate tint failure')
        elif label in ('untinted_after_tint_failure', 'fresh_owned_renderer_recovery'):
            row['unexpectedTintCallbacks'] = 0
        rows.append(row)
    finite_view = []
    for x, y, z in itertools.product(range(-1, 2), repeat=3):
        state = ('orthlib_coverage_probe:geometry_machine[variant=0]' if (x, y, z) == (0, 0, 0) else
                 'minecraft:stone[variant=stone]' if y >= 0 and ((x == 1 and z >= 0) or (z == 1 and x == 0)) else
                 'minecraft:air')
        finite_view.append({'offset': [x, y, z], 'state': state,
                            'combinedLight': ((15 if z < 0 else 2) << 20) | ((3 if x < 0 else 0) << 4)})
    return {'schema': 'orthlib.coverage.native-lighting.v1', 'forgeLightPipelineEnabled': True,
            'nativeByteOrder': 'LITTLE_ENDIAN', 'position': [2, 12, 4], 'spriteBounds': list(sprite),
            'finiteView': finite_view, 'inputLightConvention': 'skyLevel << 20 | max(blockLevel, minimum) << 4',
            'outputLightConvention': 'BLOCK UV1 low unsigned short = block coordinate; high = sky coordinate',
            'exceptionBoundary': geometry._LIGHTING_BOUNDARY, 'tintCallsBeforeA': 10, 'tintCallsAfterA': 11,
            'tintCallsAfterB': 12, 'failureCallbackCount': 1, 'reusedUnexpectedTintCallbacks': 0,
            'freshUnexpectedTintCallbacks': 0, 'immediateFailureFollowupClean': True,
            'reusedRendererClassification': 'clean', 'observedTintCalls': 3, 'rows': rows,
            'checks': [{'id': label, 'passed': True, 'detail': 'Synthetic collector test assertion only'}
                       for label in geometry.LIGHTING_CHECK_IDS]}


class GeometryLightingToolsTest(unittest.TestCase):
    def setUp(self):
        self.data = lighting_fixture()
        self.sprite = (.25, .5, .5, .75)

    def row(self, label):
        return next(row for row in self.data['rows'] if row['id'] == label)

    def validate(self):
        return geometry._validate_lighting(self.data, self.sprite)

    def test_complete_native_layout_corpus_is_scoped(self):
        result = self.validate()
        self.assertEqual(result['lightingRows'], 29)
        self.assertEqual(result['localOriginRows'], 8)
        self.assertEqual(len(result['cases']), 29)
        self.assertFalse(result['failedRendererReuseAdmitted'])
        self.assertFalse(result['chunkWorkerPublicationClaimed'])

    def test_omitted_or_relabelled_native_rows_rejected(self):
        for label in geometry.LIGHTING_ROW_IDS:
            with self.subTest(label=label):
                saved = self.data
                self.data = deepcopy(saved)
                self.data['rows'].remove(self.row(label))
                with self.assertRaises(ValueError): self.validate()

                self.data = saved
        self.row('local_origin_0')['id'] = 'local_origin_8'
        with self.assertRaises(ValueError): self.validate()

    def test_tint_alpha_is_material_alpha_and_channels_are_multiplicative(self):
        for offset, replacement in ((3, 0x319fc76d), (10, 0x7f000000)):
            with self.subTest(offset=offset):
                self.setUp()
                self.row('tint_a')['words'][offset] = replacement
                with self.assertRaises(ValueError): self.validate()

    def test_swapped_or_out_of_range_native_light_axes_rejected(self):
        for word in (208 | 16 << 16, 241, 0x10000000):
            with self.subTest(word=word):
                self.setUp(); self.row('axis_16_208')['words'][6] = word
                with self.assertRaises(ValueError): self.validate()

    def test_local_origin_collapse_wrong_translation_or_uv_rejected(self):
        for mutation in ('collapsed', 'translation', 'uv', 'origin'):
            with self.subTest(mutation=mutation):
                self.setUp(); row = self.row('local_origin_0')
                if mutation == 'collapsed': row['words'][14] = row['words'][0]
                if mutation == 'translation': row['bufferTranslation'][0] *= -1
                if mutation == 'uv': row['words'][4] = row['words'][5]
                if mutation == 'origin': row['origin'][0] += 1
                with self.assertRaises(ValueError): self.validate()

    def test_native_failed_renderer_residue_is_classified_not_admitted(self):
        reuse = self.row('untinted_after_tint_failure')
        reuse['words'][3] ^= 255
        self.data.update(immediateFailureFollowupClean=False, reusedRendererClassification='residue')
        self.assertEqual(self.validate()['reusedRendererClassification'], 'residue')
        self.data['immediateFailureFollowupClean'] = True
        with self.assertRaises(ValueError): self.validate()

    def test_native_failed_renderer_failure_is_retained_and_recomputed(self):
        reuse = self.row('untinted_after_tint_failure')
        reuse.update(failure='java.lang.RuntimeException: synthetic followup failure', vertices=0, words=[])
        self.data.update(immediateFailureFollowupClean=False, reusedRendererClassification='failed')
        self.assertEqual(self.validate()['reusedRendererClassification'], 'failed')
        self.data['reusedRendererClassification'] = 'clean'
        with self.assertRaises(ValueError): self.validate()

    def test_unexpected_reuse_callback_cannot_be_hidden(self):
        self.row('untinted_after_tint_failure')['unexpectedTintCallbacks'] = 1
        self.data.update(reusedUnexpectedTintCallbacks=1, observedTintCalls=4,
                         immediateFailureFollowupClean=False, reusedRendererClassification='residue')
        self.assertEqual(self.validate()['reusedRendererClassification'], 'residue')
        self.data['observedTintCalls'] = 3
        with self.assertRaises(ValueError): self.validate()

    def test_fresh_owned_renderer_requires_identical_baseline_and_no_callback(self):
        for mutation in ('bytes', 'callback', 'failure'):
            with self.subTest(mutation=mutation):
                self.setUp(); row = self.row('fresh_owned_renderer_recovery')
                if mutation == 'bytes': row['words'][3] ^= 1
                if mutation == 'callback': row['unexpectedTintCallbacks'] = 1
                if mutation == 'failure': row['failure'] = 'java.lang.RuntimeException: synthetic failure'
                with self.assertRaises(ValueError): self.validate()

    def test_finite_inputs_and_occlusion_response_are_independently_checked(self):
        for mutation in ('light', 'occluder', 'offset', 'flat_ao', 'uniform_ao'):
            with self.subTest(mutation=mutation):
                self.setUp()
                if mutation == 'light': self.data['finiteView'][0]['combinedLight'] = 0
                if mutation == 'occluder': self.data['finiteView'][0]['state'] = 'minecraft:stone[variant=stone]'
                if mutation == 'offset': self.data['finiteView'][0]['offset'] = [0, 0, 0]
                if mutation == 'flat_ao': self.row('asymmetric_smooth')['words'] = list(self.row('asymmetric_flat')['words'])
                if mutation == 'uniform_ao':
                    words = self.row('asymmetric_smooth')['words']
                    for index in range(3, 28, 7): words[index] = words[3]
                with self.assertRaises(ValueError): self.validate()

    def test_native_normals_routing_and_complete_checks_required(self):
        for mutation in ('normal', 'auto', 'world', 'check', 'failure'):
            with self.subTest(mutation=mutation):
                self.setUp()
                if mutation == 'normal': self.row('direction_min_x')['itemWords'][6] = 0
                if mutation == 'auto': self.row('automatic_self_lit').update(flatCalls=0, smoothCalls=1)
                if mutation == 'world': self.row('actual_world')['scope'] = 'finite_view'
                if mutation == 'check': self.data['checks'].pop()
                if mutation == 'failure': self.row('deliberate_tint_failure')['failure'] = None
                with self.assertRaises(ValueError): self.validate()


def registered_fixture():
    """Assemble all independently generated synthetic observations for entry tests."""
    main, pipes = static_fixture()
    blocked, blocked_parts, blocked_scenario = blocked_fixture()
    material, material_parts, material_catalog = material_fixture()
    shared_sprites = {row['nativeName']: tuple(row[key] for key in ('minU', 'maxU', 'minV', 'maxV'))
                      for row in material['spriteCatalog'].values()}
    shared_sprites['minecraft:blocks/stone'] = tuple(main['spriteBounds'])
    oriented, oriented_scenario = oriented_fixture(shared_sprites)
    pixels, pixel_images, pixel_scenario = pixels_fixture()
    lighting = lighting_fixture()
    world, scenario, images = world_fixture(material_catalog)
    scenario.update(blocked_scenario); scenario.update(oriented_scenario); scenario.update(pixel_scenario)
    scenario.update({'geometryCases': 12, 'nativeColorCases': 1296, 'nativePipeCases': 1280, 'nativePipeQuads': 21120,
                     'nativeFrameCases': 64, 'machineMaskCases': 128, 'borderCases': 96, 'vertexByteOrder': 'LITTLE_ENDIAN',
                     'partialMaskCases': 768, 'materialCases': 20744, 'materialParts': 44,
                     'materialNativeQuads': material['quads'], 'materialEmissionQuads': material['emissionQuads'],
                     'materialPlansCreated': material['plansCreated'], 'materialPlansRetired': material['plansRetired'],
                     'lighting_tint_calls': lighting['observedTintCalls'], 'lighting_forge_pipeline': True})
    images.update(pixel_images); images['screenshots/main-menu.png'] = WorldImage(90)
    artifacts = {f'data/geometry-pipe_part{index}.json': part for index, part in enumerate(pipes)}
    artifacts.update({f'data/geometry-blocked_part{index}.json': part for index, part in enumerate(blocked_parts)})
    artifacts.update(material_parts)
    artifacts.update({'data/geometry-native_inputs.json': main, 'data/geometry-blocked_templates.json': blocked,
                      'data/geometry-partial_masks.json': boundary_fixture(), 'data/geometry-material_policy.json': material,
                      'data/geometry-oriented.json': oriented, 'data/geometry-pixels.json': pixels,
                      'data/geometry-lighting.json': lighting, 'data/geometry-world.json': world})
    profile = {'cases': list(geometry.NATIVE_CASES), 'checks': list(geometry.GROUP_CHECKS),
               'artifacts': list(geometry.ARTIFACTS), 'screenshots': list(geometry.SCREENSHOTS),
               'captureShapes': deepcopy(geometry.CAPTURE_SHAPES)}
    return profile, scenario, artifacts, images


class GeometryRegisteredGroupTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.profile, cls.scenario, cls.artifacts, cls.images = registered_fixture()

    def test_complete_registered_group_preserves_actual_scope(self):
        result = geometry.validate(self.profile, self.scenario, self.artifacts, self.images)
        self.assertEqual(53, len(result['cases']))
        self.assertEqual(64, len(self.artifacts))
        self.assertEqual(326472, result['materials']['materialNativeQuads'])
        self.assertEqual(864, result['oriented']['orientedPolicyRows'])
        self.assertEqual(11, result['clientThreadId'])
        for field in ('libraryMatrixComplete', 'ownerMigrationQualified', 'fullPackQualified', 'cclRemovalQualified'):
            self.assertIs(result[field], False)

    def test_representative_profile_cannot_omit_any_matrix_capture_or_case(self):
        for field in ('cases', 'checks', 'artifacts', 'screenshots'):
            profile = dict(self.profile); profile[field] = profile[field][:-1]
            with self.subTest(field=field), self.assertRaises(ValueError):
                geometry.validate(profile, self.scenario, self.artifacts, self.images)
        for name in geometry.ARTIFACTS:
            artifacts = dict(self.artifacts); del artifacts[name]
            with self.subTest(artifact=name), self.assertRaises(ValueError):
                geometry.validate(self.profile, self.scenario, artifacts, self.images)

    def test_malformed_entry_observations_raise_value_error(self):
        for candidate in (None, [], 0, True):
            with self.subTest(candidate=candidate), self.assertRaises(ValueError):
                geometry.validate(self.profile, candidate, self.artifacts, self.images)
        artifacts = dict(self.artifacts); artifacts['data/geometry-native_inputs.json'] = {}
        with self.assertRaises(ValueError): geometry.validate(self.profile, self.scenario, artifacts, self.images)
        images = dict(self.images); images[geometry.SCREENSHOTS[0]] = None
        with self.assertRaises(ValueError): geometry.validate(self.profile, self.scenario, self.artifacts, images)


if __name__ == '__main__':
    unittest.main()
