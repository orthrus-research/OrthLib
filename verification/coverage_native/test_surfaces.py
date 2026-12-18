"""Pure Python checks for the independent surfaces evidence collector."""
import importlib.util
from copy import deepcopy
from pathlib import Path
import unittest
import hashlib
import struct
import itertools
import json
from functools import lru_cache


SPEC = importlib.util.spec_from_file_location("coverage_surfaces_test", Path(__file__).with_name("surfaces.py"))
surface = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(surface)


def packed(points):
    result = []
    for point in points:
        result += [surface._float_word(value) for value in point]
        result += [-14671840, surface._float_word(0.25), surface._float_word(0.75), 15728880]
    return result


def facade_receipt():
    atlas = [.25, .5, .125, .375]
    rows = []
    for side in surface.FACADE_SIDES:
        for name in surface.FACADE_VECTORS:
            source = surface._facade_source(side, name, atlas)
            limits = surface._plate(side)
            words, cleared = surface._project_words(source, side, limits, atlas, 8)
            positions = [[surface._word_float(words[v * 8 + axis], "p") for axis in range(3)] for v in range(4)]
            uv = [[surface._word_float(words[v * 8 + 4 + axis], "uv") for axis in range(2)] for v in range(4)]
            planar = not name.endswith("_nonplanar")
            rows.append({"side": side, "case": name, "source_packed": source,
                "source_after_packed": source.copy(), "result_storage_distinct": True,
                "actual_packed": words, "source_tint": 3, "actual_tint": -1 if cleared else 3,
                "expected_tint": -1 if cleared else 3, "source_face": side, "actual_face": side,
                "source_diffuse": surface.FACADE_SIDES.index(side) % 2 == 0,
                "actual_diffuse": surface.FACADE_SIDES.index(side) % 2 == 0,
                "plate_minimum": dict(zip(('x', 'y', 'z'), limits[:3])),
                "plate_maximum": dict(zip(('x', 'y', 'z'), limits[3:])),
                "source_xyz": [surface._point(side, p) for p in surface.FACADE_VECTORS[name]],
                "expected_xyz": positions, "actual_xyz": deepcopy(positions), "expected_uv": uv, "actual_uv": deepcopy(uv),
                "expected_geometric_normal": surface._normal(positions), "actual_geometric_normal": surface._normal(positions),
                "relative_fourth_plane_residual": surface._residual(positions), "mesh_quad_admitted": planar,
                "expected_mesh_quad_admission": planar, "expected_argb": [surface._signed(v) for v in surface._ARGB],
                "expected_packed_light": list(surface._LIGHT), "expected_normal_and_padding_bytes": list(surface._NORMAL)})
    tint_source = surface._facade_source('NORTH', 'full_front', atlas)
    tint_result = tint_source.copy()
    for v, color in enumerate((0x80000000, 0x40000040, 0xc0008000, 0xffc00000)):
        tint_result[v * 8 + 3] = surface._signed(color)
    wall, _ = surface._project_words(surface._facade_source('NORTH', 'full_wall', atlas), 'NORTH', surface._plate('NORTH'), atlas, 8)
    tint = {'lookup_argb': 0x004080c0, 'source_tint': 3, 'result_tint': 3, 'source_packed': tint_source,
            'source_after_packed': tint_source.copy(), 'result_packed': tint_result, 'wall_tint': -1,
            'wall_source_packed': wall, 'wall_result_packed': wall.copy(),
            'lookup_calls_after_tint': 1, 'lookup_calls_after_wall': 1}
    replacement = [.375, .625, .125, .375]
    collection = {'initial_bucket_requests': ['GENERAL', *surface.FACADE_SIDES],
        'initial_tints': list(range(7)), 'refresh_tints': [19], 'initial_ao': True, 'refresh_ao': False,
        'old_snapshot_retained_original_sprite': True, 'refreshed_sprite_is_replacement': True,
        'initial_quad_count': 7, 'refresh_quad_count': 1, 'reentrant_rejections': 1, 'excess_input_quads': 1025,
        'excess_rejections': 1, 'post_exception_recovery_quad_count': 7,
        'old_sprite_bounds': atlas.copy(), 'new_sprite_bounds': replacement,
        'old_uv_word': surface._float_word(surface._interpolate(*atlas[:2], .125)),
        'new_uv_word': surface._float_word(surface._interpolate(*replacement[:2], .125))}
    base = [-9, 64, -7]
    lights = []
    def light(p): return ((p[1] & 15) << 20) | ((p[0] & 15) << 4)
    for index, side in enumerate(surface.FACADE_SIDES):
        axis, boundary = surface._FACES[side]
        inward, outward = base.copy(), base.copy()
        inward[axis] -= 1 if boundary else -1
        outward[axis] += 1 if boundary else -1
        lights.append({'side': side, 'inward_request': inward, 'inward_delegated': base.copy(),
            'outward_request': outward, 'outward_delegated': outward.copy(), 'inward_value': light(base),
            'outward_value': light(outward), 'base_value': light(base), 'minimum_light': 7,
            'outside_delegate_calls_before': (index + 1) * 4, 'outside_delegate_calls_after': (index + 1) * 4})
    view = {'base': base, 'post_exception_recovered_dirt': True, 'light_rows': lights,
            'outside_rejections': 6, 'budget_admitted_calls': 128, 'budget_rejections': 1, 'reentrant_rejections': 1}
    return {'numeric_tolerance': 2e-7, 'native_layout': dict(surface._LAYOUT),
            'source_atlas_bounds': atlas, 'vectors': rows, 'tint': tint, 'collection': collection, 'view': view,
            'native_light_consumer_uv1': [[0, 0], [64 / 65535, 480 / 65535], [480 / 65535, 64 / 65535], [480 / 65535, 480 / 65535]]}


class Image:
    def __init__(self, width, height, color=(200, 201, 202, 255), rgba=None):
        self.width, self.height = width, height
        self.rgba = rgba if rgba is not None else bytes(color) * (width * height)

    def pixel(self, x, y):
        offset = (y * self.width + x) * 4
        return tuple(self.rgba[offset:offset + 4])


def image_hash(size):
    return hashlib.sha256(bytes((200, 201, 202, 255)) * size * size).hexdigest()


def item_quad(side, bounds=(0, 0, 0, 1, 1, 1), atlas=(.25, .5, .25, .5), paint=-1, transform=None, normal=None):
    x0, y0, z0, x1, y1, z1 = bounds
    # Explicit test vectors, separate from the collector's unordered Cartesian
    # corner and cyclic-winding checks.
    points = {
        'WEST': [(x0,y0,z0), (x0,y0,z1), (x0,y1,z1), (x0,y1,z0)],
        'EAST': [(x1,y0,z0), (x1,y1,z0), (x1,y1,z1), (x1,y0,z1)],
        'DOWN': [(x0,y0,z0), (x1,y0,z0), (x1,y0,z1), (x0,y0,z1)],
        'UP': [(x0,y1,z0), (x0,y1,z1), (x1,y1,z1), (x1,y1,z0)],
        'NORTH': [(x0,y0,z0), (x0,y1,z0), (x1,y1,z0), (x1,y0,z0)],
        'SOUTH': [(x0,y0,z1), (x1,y0,z1), (x1,y1,z1), (x0,y1,z1)],
    }[side]
    axis = surface._FACES[side][0]
    normal = normal or surface._normal_for(side)
    color = (paint & 0xff00ff00) | (paint >> 16 & 255) | (paint & 255) << 16
    result = []
    for point in points:
        u = point[2] if axis == 0 else point[0]
        if side in ('NORTH', 'EAST'): u = 1 - u
        v = point[2] if axis == 1 else 1 - point[1]
        xyz = transform(point) if transform else point
        result += [surface._float_word(c) for c in xyz]
        result += [surface._signed(color), surface._float_word(atlas[0] + (atlas[1] - atlas[0]) * u),
                   surface._float_word(atlas[2] + (atlas[3] - atlas[2]) * v),
                   sum((value * 127 & 255) << (axis * 8) for axis, value in enumerate(normal))]
    return result


def state_snapshot(extra=False):
    result = {('integer:' if extra else '') + str(key): 0 for key in (surface._EXTRA_INTS if extra else surface._STATE_INTS)}
    result.update({'enabled:' + str(key): False for key in (surface._EXTRA_ENABLES if extra else surface._STATE_ENABLES)})
    if extra:
        result.update({'textureArray:33984': False, 'textureArray:33985': False, 'polygonFactor': 0., 'polygonUnits': 0.})
    else:
        result.update({'texture:33984': 0, 'texture:33985': 0, 'textureEnabled:33984': True, 'textureEnabled:33985': True,
                       'depthWrite': True, 'clearDepth': 1., 'alphaReference': .1, 'lightmapX': 0., 'lightmapY': 0.})
        for key, size in {'viewport': 4, 'color': 4, 'clearColor': 4, 'colorMask': 4, 'projection': 16, 'modelView': 16}.items():
            result[key] = json.dumps([True if key == 'colorMask' else 1] * size)
    return result


def cover_exit():
    return {'observed': True, 'restored': True, 'layer_before': 'null', 'layer_after': 'null',
            'state_before': state_snapshot(), 'state_after': state_snapshot(),
            'extra_before': state_snapshot(True), 'extra_after': state_snapshot(True)}


@lru_cache(maxsize=1)
def covers_fixture():
    rows, tile = [], 0
    sprite = [.25, .5, .25, .5]
    for index, input_row in enumerate(surface._cover_inputs()):
        side, thickness = input_row['side'], input_row['thickness']
        axis, high = surface._FACES[side]
        bounds = [0, 0, 0, 1, 1, 1]
        bounds[axis if high else axis + 3] = 1 - thickness if high else thickness
        draw = input_row['present'] and input_row['layerAdmitted']
        plates, fronts = (6 if draw and thickness else 0), int(draw)
        backs = int(draw and not thickness and input_row['holderBacks'] and input_row['coverBacks'])
        row = {'id': 'cover_case_' + str(index), 'input': input_row, 'expected_plate_quads': plates,
               'expected_front_quads': fronts, 'expected_back_quads': backs,
               'collision': bounds if input_row['present'] and thickness else None, 'native_quads': [],
               'vertices': (plates + fronts + backs) * 4, 'render_case': None, 'tile': -1}
        if draw:
            for face in surface._BOX_SIDES if plates else ():
                row['native_quads'].append({'role': 'plate', 'face': face,
                    'words': item_quad(face, bounds, sprite, input_row['plateArgb'])})
            def forward(p):
                p = list(p); p[axis] += .001 if high else -.001
                return p
            row['native_quads'].append({'role': 'front', 'face': side, 'words': item_quad(side, transform=forward)})
            if backs:
                nx, ny, nz = surface._normal_for(side)
                def reverse(p):
                    x, y, z = p
                    return [x, 1 + ny - y, 1 - z] if axis == 1 else [1 + nx - x, y, 1 + nz - z]
                row['native_quads'].append({'role': 'back', 'face': surface.FACADE_SIDES[surface.FACADE_SIDES.index(side) ^ 1],
                    'words': item_quad(side, transform=reverse, normal=[-v for v in surface._normal_for(side)])})
            row.update({'render_case': 'cover_' + row['id'], 'tile': tile, 'pixel_sha256': image_hash(64),
                        'foreground': 4096, 'native_light_words': [0x00f000f0], 'request_rejection': 'REQUEST_CHANGED',
                        'capture_state_restored': True})
            tile += 1
        rows.append(row)
    sprites = {key: {'name': 'minecraft:blocks/' + name, 'min_u': .25, 'max_u': .5, 'min_v': .25, 'max_v': .5}
               for key, name in [('plate_sprite', 'iron_block'), ('front_sprite', 'stone')]}
    return {'schema': 1, 'rows': rows, 'tile_size': 64, 'columns': 24, 'rendered': 576,
            'background_argb': surface._signed(0xff1f2b3b), 'exception_exit': cover_exit(), **sprites}, {
                'screenshots/surfaces-covers.png': Image(1536, 1536)}


@lru_cache(maxsize=1)
def facade_native_fixture():
    rows, sprite = [], [.25, .5, .25, .5]
    sheet = bytearray(bytes((200, 201, 202, 255)) * 1152 * 2304)
    face_on = {'DOWN': ('WEST', 'EAST'), 'UP': ('NORTH', 'SOUTH'), 'NORTH': ('DOWN', 'UP'),
               'SOUTH': ('WEST', 'EAST'), 'WEST': ('NORTH', 'SOUTH'), 'EAST': ('DOWN', 'UP')}
    for side, variant, smooth, view in itertools.product(surface.FACADE_SIDES, (*surface.FACADE_VECTORS, 'tinted_front'), (False, True), surface.FACADE_SIDES):
        source = surface._facade_source(side, 'full_front' if variant == 'tinted_front' else variant, sprite)
        projected, _ = surface._project_words(source, side, surface._plate(side), sprite, 8)
        words = []
        for vertex in range(4):
            words += projected[vertex * 8:vertex * 8 + 3] + [-1] + projected[vertex * 8 + 4:vertex * 8 + 6] + [0x00f000f0]
        model = side.lower() + '_' + variant
        points = []
        for vertex in range(4):
            x, y, z = (surface._word_float(projected[vertex * 8 + axis], 'fixture position') - .5 for axis in range(3))
            points.append({'SOUTH': (x, y), 'NORTH': (-x, y), 'WEST': (z, y), 'EAST': (-z, y),
                           'UP': (x, -z), 'DOWN': (x, z)}[view])
        extent = [min(p[0] for p in points), max(p[0] for p in points), min(p[1] for p in points), max(p[1] for p in points)]
        fit = variant == 'inset_wall' and view in face_on[side]
        dx, dy = (extent[1] - extent[0]) / 8, (extent[3] - extent[2]) / 8
        frustum = [extent[0] - dx, extent[1] + dx, extent[2] - dy, extent[3] + dy] if fit else [-.7, .7, -.7, .7]
        foreground, digest = 4096, image_hash(64)
        if variant == 'inset_wall':
            tile = bytearray(bytes((31, 43, 59, 255)) * 64 * 64)
            if fit:
                for y in range(6, 58):
                    tile[(y * 64 + 6) * 4:(y * 64 + 58) * 4] = bytes((200, 201, 202, 255)) * 52
            foreground, digest = (2704 if fit else 0), hashlib.sha256(tile).hexdigest()
            index = len(rows)
            for y in range(64):
                start = ((index // 18 * 64 + y) * 1152 + index % 18 * 64) * 4
                sheet[start:start + 256] = tile[y * 256:(y + 1) * 256]
        rows.append({'id': 'facade_' + model + ('_smooth_' if smooth else '_flat_') + view.lower(),
                     'model': model, 'smooth': smooth, 'view': view, 'tile': len(rows), 'vertices': 4,
                     'block_words': words, 'foreground': foreground, 'pixel_sha256': digest,
                     'view_reads': 7, 'capture_state_restored': True,
                     'framing_policy': 'inset_wall_fit_xy' if fit else 'unit_block', 'frustum': frustum, 'projected_extent': extent})
    diagnostics = [{'model': rows[first]['model'], 'first_tile': first, 'tiles': 12,
                    'foreground': sum(row['foreground'] for row in rows[first:first + 12]), 'visible': True,
                    'emission_valid': True, 'state_restored': True, 'emission_failure_cases': []} for first in range(0, 648, 12)]
    return {'schema': 1, 'rows': rows, 'tile_size': 64, 'columns': 18, 'forge_light_pipeline_enabled': True,
            'background_argb': surface._signed(0xff1f2b3b), 'model_diagnostics': diagnostics,
            'emission_valid': True, 'visibility_valid': True, 'state_restored': True,
            'framing_scope': surface._FACADE_FRAMING_SCOPE}, {'screenshots/surfaces-facades.png': Image(1152, 2304, rgba=bytes(sheet))}, sprite


@lru_cache(maxsize=1)
def damage_fixture():
    geometry, stages, cases, stage_words, images = [], [], [], {}, {}
    atlas = [.25, .5, .25, .5]
    for kind_index, (kind, bounds) in enumerate(surface._DAMAGE_BOUNDS.items()):
        visual = bounds + surface._DAMAGE_EXCLUDED[kind]
        geometry.append({'kind': kind, 'collision_bounds': bounds, 'visual_bounds': visual,
                         'collision_quads': len(bounds) * 6, 'visual_quads': len(visual) * 6,
                         'actual_connections': 36 if kind == 'pipe' else 0, 'visual_connections': 63 if kind == 'pipe' else 0})
        source = [item_quad(side, box) for box, side in itertools.product(bounds, surface._BOX_SIDES)]
        for stage in range(10):
            destroy = [stage / 16, (stage + 1) / 16, .75, .8125]
            output = [item_quad(side, box, destroy) for box, side in itertools.product(bounds, surface._BOX_SIDES)]
            stages.append({'kind': kind, 'stage': stage, 'stride': 7, 'destroy_name': 'minecraft:blocks/destroy_stage_' + str(stage),
                           'source_sprite': atlas, 'destroy_sprite': destroy, 'source_packed': source,
                           'source_after_packed': deepcopy(source), 'damage_packed': output, 'result_storage_distinct': [True] * len(source)})
            block = []
            for quad in output:
                for vertex in range(4):
                    block += quad[vertex * 7:vertex * 7 + 6] + [0x00f000f0]
            stage_words[kind, stage] = block
        position = [-18 + kind_index * 6, 12, -12]
        for view_index, view in enumerate(surface.FACADE_SIDES):
            for stage in range(10):
                words = stage_words[kind, stage]
                digest = hashlib.sha256(struct.pack('<' + 'i' * len(words), *words)).hexdigest()
                direction = surface._normal_for(view)
                cases.append({'id': f'damage_{kind}_{view.lower()}_stage_{stage}', 'kind': kind, 'view': view, 'stage': stage,
                              'position': position, 'sheet_x': view_index * 96, 'sheet_y': stage * 96,
                              'client_eye': [position[a] + .5 + direction[a] * 5 for a in range(3)],
                              'client_rotation': [dict(NORTH=0, SOUTH=180, WEST=-90, EAST=90, UP=0, DOWN=0)[view],
                                                  90 if view == 'UP' else -90 if view == 'DOWN' else 0],
                              'callbacks': 1, 'armed_frame': len(cases) * 2 + 1, 'native_frame': len(cases) * 2 + 2, 'native_state_restored': True,
                              'capture_state_restored': True, 'callback_vertices': len(words) // 7,
                              'capture_vertices': len(words) // 7, 'callback_packed': words, 'capture_packed': words.copy(),
                              'callback_packed_sha256': digest, 'capture_packed_sha256': digest,
                              'tile_sha256': image_hash(96), 'foreground': 96 * 96})
        images['screenshots/surfaces-damage_' + kind + '.png'] = Image(576, 960)
    images['screenshots/surfaces-damage_world.png'] = Image(960, 540)
    return {'schema': 1, 'scope': 'isolated_native_damage_collision_matrix', 'tile_size': 96, 'complete': True,
            'geometry': geometry, 'stages': stages, 'cases': cases, 'native_callbacks': 180, 'generations': 2,
            'plans_created': 12, 'plans_retired': 12, 'borrowed_atlas_texture_at_start': 9,
            'borrowed_atlas_texture_at_teardown': 10, 'borrowed_atlas_alive': True,
            'ordinary_before': image_hash(96), 'ordinary_after': image_hash(96),
            'exit': {'empty_mesh_rejected': True, 'invalid_stage_rejected': True, 'empty_native_vertices': 0,
                     'throw_observed': True, 'buffer_vertices_after': 0, 'state_restored': True}}, images


def _transparency_geometry(camera, block, origin):
    quads = []
    for side, bounds, paint in ([(side, [.1, .1, .25, .9, .9, .4], 0x80ff0000) for side in surface._BOX_SIDES]
                               + [(side, [0, 0, .65, 1, 1, .651], 0x800000ff) for side in ('NORTH', 'SOUTH')]):
        words = item_quad(side, bounds, paint=paint)
        for vertex in range(4):
            for axis in range(3):
                words[vertex * 7 + axis] = surface._float_word(surface._word_float(words[vertex * 7 + axis], 'p') + block[axis] - origin[axis])
            words[vertex * 7 + 6] = 0x00f000f0
        centroid = [sum(surface._word_float(words[v * 7 + a], 'p') for v in range(4)) / 4 for a in range(3)]
        distance = sum((centroid[a] + origin[a] - camera[a]) ** 2 for a in range(3))
        quads.append((distance, centroid, words))
    return sorted(quads, key=lambda q: q[0], reverse=True)


@lru_cache(maxsize=1)
def transparency_fixture():
    block, origin, owner, frames, images = [72, 9, 8], [64, 0, 0], 1, [], {}
    for name, request in (('north', 1), ('south', 2), ('reload', 6)):
        camera = [72.5, 9.5, 4 if name == 'north' else 13]
        quads = _transparency_geometry(camera, block, origin)
        words = sum((q[2] for q in quads), [])
        coordinates = {'center': [96, 96], 'cutout': [166 if name == 'north' else 26, 96], 'outside': [4, 4]}
        pixels = {'center': [128, 63, 64, 255] if name == 'north' else [64, 63, 128, 255],
                  'cutout': [255, 255, 0, 255], 'outside': [16, 32, 48, 255]}
        raw = bytearray(bytes((16, 32, 48, 255)) * 192 * 192)
        for key, (x, y) in coordinates.items(): raw[(y * 192 + x) * 4:(y * 192 + x + 1) * 4] = bytes(pixels[key])
        path = 'screenshots/surfaces-transparency_' + name + '.png'
        images[path] = Image(192, 192, rgba=bytes(raw))
        frames.append({'id': name, 'request': request, 'generation': 2 if name == 'reload' else 1,
                       'camera': camera, 'chunkOrigin': origin, 'blockPosition': block, 'vertexCount': 32,
                       'cpuWords': words, 'gpuWords': words.copy(), 'quadCentroids': [q[1] for q in quads],
                       'quadDistanceSquared': [q[0] for q in quads],
                       'rgbaByQuad': [[q[2][3] >> shift & 255 for shift in (0, 8, 16, 24)] for q in quads],
                       'cpuGpuEqual': True, 'capture': path, 'coordinateConvention': 'top-left PNG pixels',
                       'sampleCoordinates': coordinates, 'pixels': pixels, 'framebufferId': 10, 'framebufferTextureId': 11,
                       'framebufferDepthId': 12, 'framebufferDepthDeleted': True,
                       'framebufferDeleted': True, 'stateRestored': True, 'glError': 0})
    attempts = []
    for request in range(1, 7):
        rebuild, published, generation = request != 2, request in (1, 2, 4, 6), 2 if request == 6 else 1
        attempts.append({'request': request, 'kind': 'REBUILD_CHUNK' if rebuild else 'RESORT_TRANSPARENCY',
                         'worldIdentity': 998, 'worldIncarnation': 1, 'atlasGeneration': generation,
                         'captureThread': owner, 'workerThread': 10 + request % 2,
                         'publicationThread': owner if published else 0, 'publicationRequest': request if published else 0,
                         'publicationGeneration': generation if published else 0, 'publicationIncarnation': int(published),
                         'publicationWorldMatches': published, 'held': request in (3, 5), 'cpuComplete': True,
                         'returned': True, 'published': published, 'cacheCaptured': rebuild,
                         'cacheCaptureThread': owner if rebuild else 0, 'cacheMinimum': [63, -1, -1] if rebuild else None,
                         'cacheMaximum': [80, 16, 16] if rebuild else None, 'cachePadding': int(rebuild),
                         'compiledIdentity': 1000 + max(0, request - 2), 'reusedCompiledState': not rebuild,
                         'nativeTaskStatus': 'DONE', 'camera': [72.5, 9.5, 4 if request == 1 else 13]})
    images['screenshots/surfaces-transparency_world.png'] = Image(960, 540)
    life = {'workers': [{'id': i, 'name': 'Chunk Batcher ' + str(i), 'aliveAfterClose': False} for i in (10, 11)],
            'buffers': [{'id': i, 'aliveAfterClose': False} for i in range(4, 8)], 'workersStopped': True,
            'buffersDeleted': True, 'retired': True, 'retirementIncarnation': 2, 'stalePublications': 0,
            'plansCreated': 6, 'plansClosed': 6, 'worldAbsentAtPlanRetirement': True, 'atlasTextureBeforeClose': 27,
            'atlasTextureAfterClose': 27, 'atlasRetained': True,
            'plans': [{'generation': generation, 'kind': kind, 'identity': 100 + index,
                       'usableBeforeClose': True, 'usableAfterClose': False}
                      for index, (generation, kind) in enumerate(itertools.product((1, 2), ('SOLID', 'CUTOUT', 'TRANSLUCENT')))]}
    return {'schema': 'orthlib.coverage.transparency/1', 'ownerThread': owner, 'chunkOrigin': origin, 'blockPosition': block,
            'generationBeforeReload': 1, 'generationAfterReload': 2, 'frames': frames, 'attempts': attempts,
            'publications': [1, 2, 4, 6], 'lifecycle': life, 'worldCapture': 'screenshots/surfaces-transparency_world.png'}, images


def collision_fixture():
    first, epsilon, rows, gates = [-4., 7., -3., -3., 8., -2.], 1e-5, [], []
    for side in surface.FACADE_SIDES:
        axis, high = surface._FACES[side]
        for index, label in enumerate(('touching', 'half_epsilon', 'epsilon', 'twice_epsilon')):
            depth = [0, epsilon / 2, epsilon, epsilon * 2][index]
            second = first.copy()
            if high:
                second[axis] = second[axis + 3] - depth; second[axis + 3] = second[axis] + 1
            else:
                second[axis + 3] = second[axis] + depth; second[axis] = second[axis + 3] - 1
            rows.append({'id': 'cover_collision_' + side.lower() + '_' + label, 'face': side, 'depth': depth,
                         'first': first, 'second': second, 'epsilon': epsilon, 'expected': index == 3,
                         'actual': index == 3, 'reverse': index == 3, 'native_strict': index > 0})
    for thickness, count in itertools.product((-.125, 0., .0625), (0, 1)):
        gates.append({'thickness': thickness, 'supplied_count': count, 'expected': thickness > 0 and count == 1,
                      'actual': thickness > 0 and count == 1})
    return {'schema': 1, 'epsilon': epsilon, 'source_sha256': '0942fc3d118a0f7eb210a9bf881468cdd8fcc09621b0a6e7677937e03a197d7c',
            'rows': rows, 'gates': gates}


def facade_reload_fixture():
    data, images = {'schema': 1, 'identity_policy': 'Sequential IDs from IdentityHashMap; object reference identity, not identityHashCode'}, {}
    for moment, generation in (('before', 1), ('after', 2)):
        source, native = [], []
        for index, side in enumerate(surface.FACADE_SIDES):
            sprite = [.25, .5, .25, .5]
            words = surface._facade_source(side, 'full_front', sprite)
            for vertex in range(4):
                words[vertex * 8 + 3] = -1; words[vertex * 8 + 6] = 0x00f000f0
                words[vertex * 8 + 7] = sum((v * 127 & 255) << (a * 8) for a, v in enumerate(surface._normal_for(side)))
            words, _ = surface._project_words(words, 'NORTH', surface._plate('NORTH'), sprite, 8)
            source.append({'face': side, 'tint': -1, 'diffuse': True, 'sprite_name': 'minecraft:blocks/stone',
                           'sprite_identity': generation * 10, 'quad_identity': generation * 10 + index + 1,
                           'stride_words': 8, 'words': words, 'atlas_bounds': sprite})
            for vertex in range(4):
                native += words[vertex * 8:vertex * 8 + 3] + [-1] + words[vertex * 8 + 4:vertex * 8 + 6] + [0x00f000f0]
        case = 'facade_reload_' + moment
        data[moment] = {'generation': generation, 'model_identity': generation * 10 + 7,
                        'particle_identity': generation * 10, 'source_quads': source, 'source_quad_count': 6,
                        'native_emitted_words': native, 'vertices': 24, 'foreground': 96 * 96,
                        'pixel_sha256': image_hash(96), 'restored': True, 'capture': case,
                        'size': 96, 'view': 'NORTH', 'position': [0, 9, 0], 'background_argb': surface._signed(0xff1f2b3b)}
        images['screenshots/surfaces-' + case + '.png'] = Image(96, 96)
    data.update({field: True for field in ('generation_changed', 'model_reference_changed', 'sprite_references_changed',
                                         'borrowed_source_unchanged', 'same_rgba')})
    data['old_source_after_reload'] = [quad['words'].copy() for quad in data['before']['source_quads']]
    return data, images


def world_fixture():
    before = {'variants': {str(i): 7 for i in range(14)}, 'workers': {}, 'native_threads': {'Client thread': 98},
              'generation_variants': {f'1:{i}': 7 for i in range(14)}, 'generations': 1}
    after = {'variants': {str(i): 14 for i in range(14)}, 'workers': {'Chunk Batcher 1': 98},
             'native_threads': {'Client thread': 98, 'Chunk Batcher 1': 98},
             'generation_variants': {f'{g}:{i}': 7 for g in (1, 2) for i in range(14)}, 'generations': 2}
    return {'schema': 1, 'complete': True, 'atlas_after_retirement_alive': True, 'world_dispatch': before,
            'final_models': after, 'plans_created': 24, 'plans_retired': 24,
            'ordinary_before': image_hash(96), 'ordinary_after': image_hash(96)}, {
                'screenshots/surfaces-world_samples.png': Image(960, 540),
                'screenshots/surfaces-unrelated_before.png': Image(96, 96),
                'screenshots/surfaces-unrelated_after.png': Image(96, 96)}


def sibling_test(name):
    spec = importlib.util.spec_from_file_location('surfaces_integration_' + name, Path(__file__).with_name(name + '.py'))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


@lru_cache(maxsize=1)
def full_fixture():
    artifacts, images = {}, {'screenshots/main-menu.png': Image(960, 540)}
    for name, factory in [('covers_native', covers_fixture), ('damage', damage_fixture), ('transparency', transparency_fixture),
                          ('facades_reload', facade_reload_fixture), ('surface_world', world_fixture)]:
        data, captures = factory()
        artifacts['data/surfaces-' + name + '.json'] = deepcopy(data)
        images.update(captures)
    data, captures, _ = facade_native_fixture()
    artifacts['data/surfaces-facades_native.json'] = deepcopy(data); images.update(captures)
    artifacts['data/surfaces-facades_numeric.json'] = facade_receipt()
    artifacts['data/surfaces-cover_collision.json'] = collision_fixture()
    for helper in ('coverextra', 'tile_dispatch'):
        data, captures = sibling_test('test_' + helper).fixture()
        artifacts[surface._helper(helper).DATA_PATH] = data; images.update(captures)
    # Align actual owner evidence shared across the two independently generated
    # helper test fixtures; do not bypass either helper's validation.
    transparency = artifacts['data/surfaces-transparency.json']
    owner = artifacts['data/surfaces-tile_dispatch.json']['ownerThread']
    world = artifacts['data/surfaces-tile_dispatch.json']['frames'][0]['normal']['worldIdentity']
    transparency['ownerThread'] = owner
    for attempt in transparency['attempts']:
        attempt['worldIdentity'] = world
        for key in ('captureThread', 'publicationThread', 'cacheCaptureThread'):
            if attempt[key] == 1: attempt[key] = owner
    return surface.metadata(), artifacts, images


class FacadeMathTest(unittest.TestCase):
    def test_front_plate_projection_preserves_uv_and_other_channels(self):
        source = packed([[0, 0, 1], [1, 0, 1], [1, 1, 1], [0, 1, 1]])
        result, cleared = surface._project_words(source, "SOUTH", [0, 0, 0.75, 1, 1, 1], [0, 1, 0, 1])
        self.assertFalse(cleared)
        self.assertEqual(source, result)

    def test_opposite_depth_retains_soft_residual(self):
        source = packed([[0, 0, 0], [1, 0, 0], [1, 1, 0], [0, 1, 0]])
        result, cleared = surface._project_words(source, "SOUTH", [0, 0, 0.75, 1, 1, 1], [0, 1, 0, 1])
        self.assertFalse(cleared)
        self.assertEqual(surface._f32(0.75 * 511 / 512), surface._word_float(result[2], "z"))
        for vertex in range(4):
            self.assertEqual(source[vertex * 7 + 3:vertex * 7 + 7], result[vertex * 7 + 3:vertex * 7 + 7])

    def test_intermediate_tangent_plane_remaps_uv_and_preserves_channels(self):
        source = packed([[0, 0, 0], [0, 1, 0], [0, 1, 1], [0, 0, 1]])
        result, cleared = surface._project_words(source, "SOUTH", [0, 0, 0.75, 1, 1, 1], [0.125, 0.625, 0.25, 0.75])
        self.assertTrue(cleared)
        self.assertEqual(surface._f32(1 / 256), surface._word_float(result[0], "x"))
        self.assertEqual(surface._f32(1 / 256), surface._word_float(result[1], "y"))
        self.assertEqual(surface._interpolate(0.125, 0.625, 1 / 256), surface._word_float(result[4], "u"))
        for vertex in range(4):
            self.assertEqual(source[vertex * 7 + 3], result[vertex * 7 + 3])
            self.assertEqual(source[vertex * 7 + 6], result[vertex * 7 + 6])
        self.assertEqual(0.0, surface._word_float(source[0], "source x"))

    def test_invalid_numeric_and_layout_inputs_reject(self):
        source = packed([[0, 0, 0], [1, 0, 0], [1, 1, 0], [0, 1, 0]])
        for side, plate, sprite, stride, position, uv in (
            ("UNKNOWN", [0, 0, 0, 1, 1, 1], [0, 1, 0, 1], 7, 0, 4),
            ("SOUTH", [0, 0, 1, 1, 1, 0], [0, 1, 0, 1], 7, 0, 4),
            ("SOUTH", [0, 0, 0, 1, 1, 1], [0, 0, 0, 1], 7, 0, 4),
            ("SOUTH", [0, 0, 0, 1, 1, 1], [0, 1, 0, 1], 7, 0, 2),
        ):
            with self.subTest(side=side, plate=plate, sprite=sprite, uv=uv), self.assertRaises(ValueError):
                surface._project_words(source, side, plate, sprite, stride, position, uv)
        for bad in (True, 2**31, -(2**31)-1, 0x7f800000):
            with self.subTest(value=bad), self.assertRaises(ValueError):
                surface._word_float(bad, "bad")


class FacadeReceiptTest(unittest.TestCase):
    def test_complete_numeric_receipt_reconciles_all48_vectors(self):
        summary = surface._validate_facade_numeric(facade_receipt())
        self.assertEqual(48, summary['numericVectors'])
        self.assertEqual(1536, summary['packedWordComparisons'])
        self.assertEqual(12, summary['nonplanarNativeOnlyVectors'])
        self.assertFalse(summary['productionFacadeApiQualified'])

    def test_missing_duplicated_reordered_or_arbitrary_source_vector_rejects(self):
        for change in ('missing', 'duplicate', 'reordered', 'source'):
            data = facade_receipt()
            if change == 'missing': data['vectors'].pop()
            elif change == 'duplicate': data['vectors'][1] = deepcopy(data['vectors'][0])
            elif change == 'reordered': data['vectors'].reverse()
            else: data['vectors'][0]['source_packed'][0] = surface._float_word(.125)
            with self.subTest(change=change), self.assertRaises(ValueError): surface._validate_facade_numeric(data)

    def test_packed_geometry_color_light_normal_and_uv_corruption_rejects(self):
        for word in range(8):
            data = facade_receipt()
            data['vectors'][0]['actual_packed'][word] ^= 1
            with self.subTest(word=word), self.assertRaises(ValueError): surface._validate_facade_numeric(data)

    def test_native_planarity_and_metadata_cannot_hide_behind_numeric_result(self):
        for field, bad in [('mesh_quad_admitted', True), ('expected_mesh_quad_admission', True),
                           ('result_storage_distinct', False), ('source_diffuse', False), ('actual_tint', -1),
                           ('actual_geometric_normal', [1, 0, 0]), ('relative_fourth_plane_residual', 0)]:
            data = facade_receipt()
            data['vectors'][6][field] = bad
            with self.subTest(field=field), self.assertRaises(ValueError): surface._validate_facade_numeric(data)

    def test_source_mutation_and_alpha_loss_rejects(self):
        for target in ('source_after_packed', 'result_packed'):
            data = facade_receipt()
            data['tint'][target][3] = surface._signed(0xff000000)
            with self.subTest(target=target), self.assertRaises(ValueError): surface._validate_facade_numeric(data)

    def test_bucket_refresh_rejection_and_view_observations_are_independent(self):
        for group, field, bad in [('collection', 'initial_bucket_requests', ['GENERAL'] * 7),
                                  ('collection', 'new_uv_word', 0), ('collection', 'reentrant_rejections', 0),
                                  ('view', 'budget_admitted_calls', 127), ('view', 'outside_rejections', 5),
                                  ('view', 'post_exception_recovered_dirt', False)]:
            data = facade_receipt(); data[group][field] = bad
            with self.subTest(group=group, field=field), self.assertRaises(ValueError): surface._validate_facade_numeric(data)
        data = facade_receipt(); data['view']['light_rows'][0]['inward_delegated'] = [-9, 63, -7]
        with self.assertRaises(ValueError): surface._validate_facade_numeric(data)


class NativeSurfaceTest(unittest.TestCase):
    def test_complete_cover_native_matrix(self):
        data, images = covers_fixture()
        summary = surface._validate_covers(data, images)
        self.assertEqual((576, 2304, 2304, 48, 768), (len(summary['cases']), summary['policyInputs'], summary['plates'], summary['backs'], summary['collisions']))

    def test_cover_absence_collision_and_owner_rejection_cannot_be_replaced_with_counts(self):
        original, images = covers_fixture()
        for mutation in ('duplicate', 'collision', 'missing', 'source', 'stale', 'state', 'tile', 'normal', 'paint', 'uv'):
            data = deepcopy(original)
            drawable = next(row for row in data['rows'] if row['render_case'])
            if mutation == 'duplicate': data['rows'][1] = deepcopy(data['rows'][0])
            elif mutation == 'collision': data['rows'][0]['collision'] = [0, 0, 0, 1, 1, 1]
            elif mutation == 'missing': data['rows'].pop()
            elif mutation == 'source': drawable['native_quads'][0]['words'][0] = surface._float_word(.25)
            elif mutation == 'stale': drawable['request_rejection'] = 'ATLAS_CHANGED'
            elif mutation == 'state': drawable['capture_state_restored'] = False
            elif mutation == 'tile': drawable['pixel_sha256'] = '0' * 64
            elif mutation == 'normal': drawable['native_quads'][0]['words'][6] = 0
            elif mutation == 'paint': drawable['native_quads'][0]['words'][3] = 0
            else: drawable['native_quads'][0]['words'][4] ^= 1
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_covers(data, images)

    def test_cover_exception_snapshot_requires_full_exact_state(self):
        for mutation in ('empty', 'different', 'type', 'layer', 'not_observed'):
            data = cover_exit()
            if mutation == 'empty': data['state_before'] = data['state_after'] = {}
            elif mutation == 'different': data['extra_after']['polygonUnits'] = 1
            elif mutation == 'type': data['extra_after']['enabled:32884'] = 0
            elif mutation == 'layer': data['layer_after'] = 'SOLID'
            else: data['observed'] = False
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_cover_exit(data)

    def test_quad_winding_bowtie_and_duplicate_vertices_reject(self):
        words = item_quad('NORTH')
        surface._item_quad(words, [0, 0, 0, 1, 1, 1], 'NORTH', [.25, .5, .25, .5])
        for order in ((0, 3, 2, 1), (0, 2, 1, 3), (0, 1, 2, 2)):
            malformed = sum((words[index * 7:index * 7 + 7] for index in order), [])
            with self.subTest(order=order), self.assertRaises(ValueError):
                surface._item_quad(malformed, [0, 0, 0, 1, 1, 1], 'NORTH', [.25, .5, .25, .5])

    def test_all_facades_smooth_flat_and_cardinal_views_reconcile(self):
        data, images, sprite = facade_native_fixture()
        summary = surface._validate_facade_native(data, images, sprite)
        self.assertEqual(648, len(summary['cases']))
        self.assertFalse(summary['finalAoColorQualified'])

    def test_facade_native_view_inventory_uv_light_and_actual_png_are_required(self):
        original, images, sprite = facade_native_fixture()
        for mutation in ('view', 'smooth', 'bounded_reads', 'position', 'uv', 'light', 'pixels', 'pipeline'):
            data = deepcopy(original)
            row = data['rows'][0]
            if mutation == 'view': row['view'] = 'SOUTH'
            elif mutation == 'smooth': row['smooth'] = True
            elif mutation == 'bounded_reads': row['view_reads'] = 129
            elif mutation == 'position': row['block_words'][0] = surface._float_word(.5)
            elif mutation == 'uv': row['block_words'][4] ^= 1
            elif mutation == 'light': row['block_words'][6] = 0x00000100
            elif mutation == 'pixels': row['foreground'] = 4095
            else: data['forge_light_pipeline_enabled'] = False
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_facade_native(data, images, sprite)

    def test_all_damage_native_stages_views_collision_choices_reconcile(self):
        data, images = damage_fixture()
        summary = surface._validate_damage(data, images)
        self.assertEqual(180, len(summary['cases']))
        self.assertEqual(30, summary['stageModels'])

    def test_damage_rejects_nonactual_collision_stage_alias_mutation_and_native_fabrication(self):
        original, images = damage_fixture()
        for mutation in ('visual_geometry', 'stage_sprite', 'borrowed_source', 'alias', 'native_frame', 'native_words', 'native_digest', 'tile', 'callback', 'exit'):
            data = deepcopy(original)
            if mutation == 'visual_geometry': data['geometry'][2]['actual_connections'] = 63
            elif mutation == 'stage_sprite': data['stages'][0]['destroy_name'] = 'minecraft:blocks/destroy_stage_1'
            elif mutation == 'borrowed_source': data['stages'][0]['source_after_packed'][0][0] ^= 1
            elif mutation == 'alias': data['stages'][0]['result_storage_distinct'][0] = False
            elif mutation == 'native_frame': data['cases'][0]['native_frame'] = data['cases'][0]['armed_frame']
            elif mutation == 'native_words': data['cases'][0]['capture_packed'][0] = surface._float_word(.5)
            elif mutation == 'native_digest': data['cases'][0]['callback_packed_sha256'] = '0' * 64
            elif mutation == 'tile': data['cases'][0]['tile_sha256'] = '0' * 64
            elif mutation == 'callback': data['cases'][0]['callbacks'] = 0
            else: data['exit']['buffer_vertices_after'] = 4
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_damage(data, images)


class FacadeDiagnosticFramingTest(unittest.TestCase):
    def test_fixed_pair_inventory_and_exact_dyadic_projection_anchor(self):
        data, images, sprite = facade_native_fixture()
        summary = surface._validate_facade_native(data, images, sprite)
        self.assertEqual(24, summary['diagnosticMagnifiedViews'])
        self.assertEqual(48, summary['edgeOnInsetViews'])
        self.assertFalse(summary['diagnosticFramingWorldAppearanceQualified'])
        pairs = {'down': {'WEST', 'EAST'}, 'up': {'NORTH', 'SOUTH'}, 'north': {'DOWN', 'UP'},
                 'south': {'WEST', 'EAST'}, 'west': {'NORTH', 'SOUTH'}, 'east': {'DOWN', 'UP'}}
        for side, views in pairs.items():
            rows = [row for row in data['rows'] if row['model'] == side + '_inset_wall']
            fitted = [row for row in rows if row['framing_policy'] == 'inset_wall_fit_xy']
            self.assertEqual(4, len(fitted)); self.assertEqual(views, {row['view'] for row in fitted})
            self.assertTrue(all(row['foreground'] == 2704 for row in fitted))
            self.assertTrue(all(row['foreground'] == 0 for row in rows if row not in fitted))
        row = next(row for row in data['rows'] if row['id'] == 'facade_down_inset_wall_flat_west')
        self.assertEqual([-.46875, .46875, -3071 / 8192, -3061 / 8192], row['frustum'])
        self.assertEqual([-.375, .375, -1535 / 4096, -1531 / 4096], row['projected_extent'])
        # The old unit camera has a width of just 64/(1.4*1024) pixels on
        # the thin axis, and its interval contains no pixel centre.
        low, high = row['projected_extent'][2:]
        old_low, old_high = (low + .7) / 1.4 * 64, (high + .7) / 1.4 * 64
        self.assertAlmostEqual(64 / (1.4 * 1024), old_high - old_low)
        self.assertGreater(__import__('math').ceil(old_low - .5), __import__('math').floor(old_high - .5))

    def test_old_camera_forged_extent_changed_margin_and_unregistered_fit_reject(self):
        original, images, sprite = facade_native_fixture()
        fit_index = next(i for i, row in enumerate(original['rows']) if row['framing_policy'] == 'inset_wall_fit_xy')
        edge_index = next(i for i, row in enumerate(original['rows']) if row['model'].endswith('_inset_wall') and row['framing_policy'] == 'unit_block')
        for mutation in ('old_unit', 'margin', 'extent', 'other_model', 'edge_on', 'scope'):
            data = deepcopy(original); row = data['rows'][fit_index]
            if mutation == 'old_unit': row.update(framing_policy='unit_block', frustum=[-.7, .7, -.7, .7])
            elif mutation == 'margin': row['frustum'][0] -= .125
            elif mutation == 'extent':
                row['projected_extent'][0] -= .125; row['frustum'][0] -= .125
            elif mutation == 'other_model': data['rows'][0]['framing_policy'] = 'inset_wall_fit_xy'
            elif mutation == 'edge_on': data['rows'][edge_index]['framing_policy'] = 'inset_wall_fit_xy'
            else: data['framing_scope'] = 'Native world appearance'
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_facade_native(data, images, sprite)

    def test_rehashed_wrong_raster_cannot_hide_behind_valid_camera_and_counts(self):
        original, images, sprite = facade_native_fixture()
        fit_index = next(i for i, row in enumerate(original['rows']) if row['framing_policy'] == 'inset_wall_fit_xy')
        edge_index = next(i for i, row in enumerate(original['rows']) if row['model'].endswith('_inset_wall') and row['framing_policy'] == 'unit_block')
        path = 'screenshots/surfaces-facades.png'
        background, opaque = bytes((31, 43, 59, 255)), bytes((200, 201, 202, 255))
        for mutation in ('shift', 'blank_old_raster', 'hole', 'outside', 'edge_on_pixel'):
            data, altered = deepcopy(original), dict(images)
            index = edge_index if mutation == 'edge_on_pixel' else fit_index
            tile = bytearray(background * 64 * 64)
            if mutation not in ('blank_old_raster', 'edge_on_pixel'):
                for y in range(6, 58):
                    for x in range(6, 58):
                        shifted = x + 1 if mutation == 'shift' else x
                        tile[(y * 64 + shifted) * 4:(y * 64 + shifted + 1) * 4] = opaque
            if mutation in ('hole', 'outside'): tile[(12 * 64 + 12) * 4:(12 * 64 + 13) * 4] = background
            if mutation in ('outside', 'edge_on_pixel'): tile[0:4] = opaque
            rgba = bytearray(images[path].rgba)
            for y in range(64):
                start = ((index // 18 * 64 + y) * 1152 + index % 18 * 64) * 4
                rgba[start:start + 256] = tile[y * 256:(y + 1) * 256]
            altered[path] = Image(1152, 2304, rgba=bytes(rgba))
            row = data['rows'][index]
            row['pixel_sha256'] = hashlib.sha256(tile).hexdigest()
            row['foreground'] = sum(tile[at:at + 4] != background for at in range(0, len(tile), 4))
            first = index // 12 * 12
            data['model_diagnostics'][index // 12]['foreground'] = sum(r['foreground'] for r in data['rows'][first:first + 12])
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_facade_native(data, altered, sprite)

    def test_complete_model_diagnostics_must_reconcile_actual_rows(self):
        original, images, sprite = facade_native_fixture()
        for mutation in ('missing', 'duplicate', 'first_tile', 'count', 'visible', 'state', 'emission', 'failures', 'aggregate'):
            data = deepcopy(original)
            if mutation == 'missing': data['model_diagnostics'].pop()
            elif mutation == 'duplicate': data['model_diagnostics'][1] = deepcopy(data['model_diagnostics'][0])
            elif mutation == 'first_tile': data['model_diagnostics'][1]['first_tile'] = 0
            elif mutation == 'count': data['model_diagnostics'][0]['foreground'] -= 1
            elif mutation == 'visible': data['model_diagnostics'][0]['visible'] = False
            elif mutation == 'state': data['model_diagnostics'][0]['state_restored'] = False
            elif mutation == 'emission': data['model_diagnostics'][0]['emission_valid'] = False
            elif mutation == 'failures': data['model_diagnostics'][0]['emission_failure_cases'] = [data['rows'][0]['id']]
            else: data['visibility_valid'] = False
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_facade_native(data, images, sprite)


class NativeTransparencyTest(unittest.TestCase):
    def test_native_sort_upload_composition_and_lifecycle_reconcile(self):
        data, images = transparency_fixture()
        summary = surface._validate_transparency(data, images)
        self.assertEqual(['transparency_north', 'transparency_south', 'transparency_reload'], summary['cases'])
        self.assertEqual(2, summary['rejectedStaleTasks'])
        self.assertFalse(summary['itemPathQualified'])

    def test_native_attempt_thread_generation_cache_and_publication_are_independent(self):
        original, images = transparency_fixture()
        for request, field, bad in [(1, 'captureThread', 10), (1, 'workerThread', 1), (2, 'compiledIdentity', 2000),
                                    (2, 'cacheCaptured', True), (3, 'published', True), (3, 'returned', False),
                                    (4, 'publicationRequest', 3), (5, 'worldIdentity', 997), (6, 'atlasGeneration', 1)]:
            data = deepcopy(original); data['attempts'][request - 1][field] = bad
            with self.subTest(request=request, field=field), self.assertRaises(ValueError): surface._validate_transparency(data, images)

    def test_sorted_native_distance_order_is_recomputed_not_trusted(self):
        original, images = transparency_fixture()
        for mutation in ('gpu', 'centroid', 'distance', 'quad', 'camera', 'color'):
            data = deepcopy(original); frame = data['frames'][0]
            if mutation == 'gpu': frame['gpuWords'][0] ^= 1
            elif mutation == 'centroid': frame['quadCentroids'][0][0] += 1
            elif mutation == 'distance': frame['quadDistanceSquared'][0] += 1
            elif mutation == 'quad':
                frame['cpuWords'][:28] = frame['cpuWords'][28:56]
                frame['gpuWords'] = frame['cpuWords'].copy()
            elif mutation == 'camera': frame['camera'][2] = 13
            else:
                frame['cpuWords'][3] = frame['gpuWords'][3] = -1
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_transparency(data, images)
        # Reorder and update every derivative, including GPU data, to defeat
        # collector implementations that merely compare recorded derivatives.
        data = deepcopy(original); frame = data['frames'][0]
        frame['cpuWords'] = sum([frame['cpuWords'][q * 28:(q + 1) * 28] for q in reversed(range(8))], [])
        frame['gpuWords'] = frame['cpuWords'].copy()
        for field in ('quadCentroids', 'quadDistanceSquared', 'rgbaByQuad'): frame[field].reverse()
        with self.assertRaises(ValueError): surface._validate_transparency(data, images)

    def test_actual_png_pixels_and_alpha_composite_are_checked(self):
        original, images = transparency_fixture()
        for mutation in ('reported_pixel', 'sample_position', 'pixel_and_log', 'delete', 'depth', 'state', 'gl_error'):
            data, altered = deepcopy(original), dict(images)
            row = data['frames'][0]
            if mutation == 'reported_pixel': row['pixels']['center'] = [64, 63, 128, 255]
            elif mutation == 'sample_position': row['sampleCoordinates']['center'] = [95, 96]
            elif mutation == 'pixel_and_log':
                row['pixels']['center'] = [64, 63, 128, 255]
                raw = bytearray(altered[row['capture']].rgba)
                offset = (96 * 192 + 96) * 4; raw[offset:offset + 4] = bytes(row['pixels']['center'])
                altered[row['capture']] = Image(192, 192, rgba=bytes(raw))
            elif mutation == 'delete': row['framebufferDeleted'] = False
            elif mutation == 'depth': row['framebufferDepthDeleted'] = False
            elif mutation == 'state': row['stateRestored'] = False
            else: row['glError'] = 1281
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_transparency(data, altered)

    def test_lifetime_resources_cannot_hide_behind_aggregate_success_flags(self):
        original, images = transparency_fixture()
        for mutation in ('worker', 'buffer', 'plan', 'world', 'atlas', 'stale', 'inventory'):
            data = deepcopy(original); life = data['lifecycle']
            if mutation == 'worker': life['workers'][0]['aliveAfterClose'] = True
            elif mutation == 'buffer': life['buffers'][0]['aliveAfterClose'] = True
            elif mutation == 'plan': life['plans'][0]['usableAfterClose'] = True
            elif mutation == 'world': life['worldAbsentAtPlanRetirement'] = False
            elif mutation == 'atlas': life['atlasTextureAfterClose'] = 28
            elif mutation == 'stale': data['publications'] = [1, 2, 3, 4, 6]
            else: data['frames'].pop()
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_transparency(data, images)


class ReloadAndCollisionTest(unittest.TestCase):
    def test_explicit_collision_tolerance_rejects_touch_and_small_penetration(self):
        data = collision_fixture()
        result = surface._validate_cover_collision(data)
        self.assertEqual(24, result['boundaryRows'])
        self.assertFalse(result['genericAabbParityQualified'])
        for index in range(24):
            changed = deepcopy(data); changed['rows'][index]['actual'] = not changed['rows'][index]['actual']
            with self.subTest(index=index), self.assertRaises(ValueError): surface._validate_cover_collision(changed)

    def test_collision_cannot_substitute_native_strict_parity_or_skip_supply_gate(self):
        for mutation in ('duplicate', 'strict_parity', 'no_supplied_box', 'negative_thickness', 'epsilon', 'source'):
            data = collision_fixture()
            if mutation == 'duplicate': data['rows'][1] = deepcopy(data['rows'][0])
            elif mutation == 'strict_parity': data['rows'][1]['actual'] = True
            elif mutation == 'no_supplied_box': data['gates'][4]['actual'] = True
            elif mutation == 'negative_thickness': data['gates'][1]['actual'] = True
            elif mutation == 'epsilon': data['epsilon'] = 1e-4
            else: data['source_sha256'] = '0' * 64
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_cover_collision(data)

    def test_actual_facade_reload_requires_new_identity_retained_source_and_same_pixels(self):
        data, images = facade_reload_fixture()
        summary = surface._validate_facade_reload(data, images)
        self.assertEqual(['facade_reload_before', 'facade_reload_after'], summary['cases'])
        for mutation in ('same_generation', 'same_model', 'same_sprite', 'same_quad', 'mutated_source', 'uv', 'native', 'pixels'):
            changed = deepcopy(data)
            if mutation == 'same_generation': changed['after']['generation'] = 1
            elif mutation == 'same_model': changed['after']['model_identity'] = changed['before']['model_identity']
            elif mutation == 'same_sprite': changed['after']['particle_identity'] = changed['before']['particle_identity']
            elif mutation == 'same_quad': changed['after']['source_quads'][0]['quad_identity'] = changed['before']['source_quads'][0]['quad_identity']
            elif mutation == 'mutated_source': changed['old_source_after_reload'][0][0] ^= 1
            elif mutation == 'uv': changed['after']['source_quads'][0]['words'][4] ^= 1
            elif mutation == 'native': changed['after']['native_emitted_words'][0] = surface._float_word(.5)
            else: changed['after']['pixel_sha256'] = '0' * 64
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_facade_reload(changed, images)


class CombinedSurfaceTest(unittest.TestCase):
    def test_complete_group_reconciles_real_helpers_and_every_declared_case(self):
        profile, artifacts, images = full_fixture()
        result = surface.validate(profile, {}, artifacts, images)
        self.assertEqual(profile['cases'], result['cases'])
        self.assertEqual((1945, 77, 36, 10), tuple(len(profile[key]) for key in ('cases', 'checks', 'screenshots', 'artifacts')))
        self.assertEqual(40, result['clientThreadId'])
        self.assertFalse(result['fullR3Qualified'])
        self.assertFalse(result['ownerMigrationQualified'])

    def test_profile_rejects_representative_only_matrix_and_reordered_receipt_inventory(self):
        profile, artifacts, images = full_fixture()
        for field in ('cases', 'checks', 'screenshots', 'artifacts', 'captureShapes'):
            changed = deepcopy(profile)
            if field == 'captureShapes': changed[field]['screenshots/surfaces-covers.png'] = [64, 64]
            else: changed[field].pop(0)
            with self.subTest(field=field), self.assertRaises(ValueError): surface.validate(changed, {}, artifacts, images)
        for field in ('cases', 'screenshots', 'artifacts'):
            changed = deepcopy(profile); changed[field].reverse()
            with self.subTest(reordered=field), self.assertRaises(ValueError): surface.validate(changed, {}, artifacts, images)

    def test_cross_artifact_native_owner_world_and_reload_generations_must_agree(self):
        profile, original, images = full_fixture()
        for mutation in ('world', 'damage_generation', 'tile_generation'):
            artifacts = deepcopy(original)
            if mutation == 'world':
                for attempt in artifacts['data/surfaces-transparency.json']['attempts']: attempt['worldIdentity'] += 1
            elif mutation == 'damage_generation':
                data = artifacts['data/surfaces-damage.json']; data['generations'] = 1
                data['plans_created'] = data['plans_retired'] = 6
            else:
                data = artifacts['data/surfaces-tile_dispatch.json']
                for frame in data['frames']:
                    for route in ('normal', 'fast'):
                        frame[route]['atlasGeneration'] = 2
                        frame[route]['bodyPlanIdentity'] += 4
                        frame[route]['coverPlanIdentity'] += 4
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface.validate(profile, {}, artifacts, images)

    def test_world_requires_current_generation_all14_models_with_monotonic_observations(self):
        data, images = world_fixture()
        result = surface._validate_surface_world(data, images)
        self.assertEqual(14, result['nativeModelVariants'])
        # An immediate owner-thread build is supported and must not be
        # relabelled as forced worker execution.
        self.assertFalse(result['forcedWorkerDispatchQualified'])
        for mutation in ('variant', 'generation_variant', 'rollback', 'thread', 'plans', 'unrelated_pixels'):
            changed = deepcopy(data)
            if mutation == 'variant': changed['world_dispatch']['variants']['13'] = 0
            elif mutation == 'generation_variant': del changed['final_models']['generation_variants']['2:13']
            elif mutation == 'rollback': changed['final_models']['variants']['0'] = 1
            elif mutation == 'thread': changed['world_dispatch']['native_threads'] = {}
            elif mutation == 'plans': changed['plans_retired'] = 12
            else: changed['ordinary_after'] = '0' * 64
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_surface_world(changed, images)

    def test_reviewed_integer_camera_and_sequential_frame_boundaries(self):
        with self.assertRaises(ValueError): surface._number(10**10000, 'unbounded integer')
        original, images = transparency_fixture()
        for mutation in ('request_bool', 'generation_bool', 'held_camera', 'origin', 'block'):
            data = deepcopy(original)
            if mutation == 'request_bool': data['attempts'][0]['request'] = True
            elif mutation == 'generation_bool': data['frames'][0]['generation'] = True
            elif mutation == 'held_camera': data['attempts'][2]['camera'] = [300, 300, 300]
            elif mutation == 'origin': data['chunkOrigin'] = [0, 0, 0]
            else: data['blockPosition'] = [8, 9, 8]
            with self.subTest(mutation=mutation), self.assertRaises(ValueError): surface._validate_transparency(data, images)
        damage, images = damage_fixture(); changed = deepcopy(damage)
        for row in changed['cases']: row['armed_frame'], row['native_frame'] = 1, 2
        with self.assertRaises(ValueError): surface._validate_damage(changed, images)


if __name__ == "__main__":
    unittest.main()
