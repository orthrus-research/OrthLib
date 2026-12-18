"""Adversarial receipt and independent native surface lifecycle oracles."""
from __future__ import annotations

import hashlib
import copy
import json
import importlib.util
import struct
from pathlib import Path
from types import SimpleNamespace
import unittest


SPEC = importlib.util.spec_from_file_location("surface_lifecycle_test", Path(__file__).with_name("surface_lifecycle.py"))
lifecycle = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(lifecycle)


def depth_fixture(order="far_first"):
    """Separate seven-rectangle depth-buffer simulation for the oracle tests."""
    rectangles = [(role, rectangle) for role, values in lifecycle._DEPTH_RECTANGLES.items() for rectangle in values]
    if order == "near_first": rectangles.reverse()
    rgba = bytearray(bytes((31, 43, 59, 255)) * 128 * 128)
    depths = [1.] * (128 * 128)
    for role, (x0, y0, x1, y1, z) in rectangles:
        color = lifecycle._rgba(lifecycle._DEPTH_COLORS[role])
        depth = .5 + z / 20
        for y in range(128):
            sy = 1.1 - (y + .5) * 1.2 / 128
            if not y0 <= sy <= y1: continue
            for x in range(128):
                sx = -.1 + (x + .5) * 1.2 / 128
                index = y * 128 + x
                if x0 <= sx <= x1 and depth <= depths[index]:
                    rgba[index * 4:(index + 1) * 4] = bytes(color)
                    depths[index] = depth
    return SimpleNamespace(width=128, height=128, rgba=bytes(rgba)), depths


def rectangle_words(rectangle, color, sprite):
    def word(value): return struct.unpack('<i', struct.pack('<f', value))[0]
    x0, y0, x1, y1, z = rectangle
    packed = []
    for x, y in ((x0, y0), (x0, y1), (x1, y1), (x1, y0)):
        packed += [word(x), word(y), word(z), lifecycle._color_word(color),
                   word(lifecycle._interpolate(sprite[0], sprite[1], 1-x)),
                   word(lifecycle._interpolate(sprite[2], sprite[3], 1-y)), 0x00810000]
    return packed


def state_fixture(extra=False):
    ints = lifecycle._EXTRA_INTS if extra else lifecycle._STATE_INTS
    result = {('integer:' if extra else '') + str(key): 0 for key in ints}
    result.update({'enabled:' + str(key): False for key in (lifecycle._EXTRA_ENABLES if extra else lifecycle._STATE_ENABLES)})
    if extra:
        result.update({'textureArray:33984': False, 'textureArray:33985': False, 'polygonFactor': 0., 'polygonUnits': 0.})
    else:
        result.update({'texture:33984': 0, 'texture:33985': 0, 'textureEnabled:33984': False, 'textureEnabled:33985': False,
                       'depthWrite': True, 'clearDepth': 1., 'alphaReference': .1, 'lightmapX': 0., 'lightmapY': 0.})
        for name, value in (('viewport', [0,0,960,540]), ('color', [1.,1.,1.,1.]), ('clearColor', [0.,0.,0.,1.]),
                            ('colorMask', [True]*4), ('projection', [1. if i%5 == 0 else 0. for i in range(16)]),
                            ('modelView', [1. if i%5 == 0 else 0. for i in range(16)])):
            result[name] = json.dumps(value)
    return result


def restored_fields():
    return dict(state_before=state_fixture(), state_after=state_fixture(), extra_before=state_fixture(True), extra_after=state_fixture(True), state_restored=True)


def depth_rows_fixture():
    rows, images = [], {}
    for phase, generation, sprite_id in (('before',1,10), ('after',2,11)):
        for order_name in ('far_first','near_first'):
            case = 'depth_'+phase+'_'+order_name
            image, depths = depth_fixture(order_name)
            image_depths = [lifecycle._f32(value) for value in depths]
            sprite = [.25,.5,.125,.375]
            order = list(lifecycle._DEPTH_RECTANGLES)
            if order_name == 'near_first': order.reverse()
            sources, packed = [], []
            for role in order:
                quads = [rectangle_words(rect, lifecycle._DEPTH_COLORS[role], sprite) for rect in lifecycle._DEPTH_RECTANGLES[role]]
                sources.append(dict(part=role,argb=lifecycle._DEPTH_COLORS[role]-2**32,rectangles=[list(r) for r in lifecycle._DEPTH_RECTANGLES[role]],source_words=quads))
                packed += sum(quads,[])
            for start in range(6,len(packed),7): packed[start] = 0x00f000f0
            samples=[]
            for name,x,y in lifecycle._DEPTH_PATCHES:
                cx,cy=lifecycle._depth_patch_center(x,y)
                coordinates=[(px,py) for py in range(cy-2,cy+3) for px in range(cx-2,cx+3)]
                samples.append(dict(name=name,point=[x,y],coordinate=[cx,cy],rgba=[list(lifecycle._pixel(image,px,py)) for px,py in coordinates],depth=[image_depths[py*128+px] for px,py in coordinates]))
            rows.append(dict(id=case,capture=case,generation=generation,sprite_identity=sprite_id,sprite_name=lifecycle._WHITE_SPRITE,sprite_bounds=sprite,
                order=order,sources=sources,vertices=28,emitted_words=packed,depth=image_depths,size=128,pixel_sha256=hashlib.sha256(image.rgba).hexdigest(),samples=samples,
                framebuffer=21,texture=22,depth_buffer=23,framebuffer_deleted=True,texture_deleted=True,depth_deleted=True,**restored_fields()))
            images['screenshots/surface_lifecycle-'+case+'.png']=image
    return rows,images


def admission_fixture(case, captured, current, index, stale=False):
    absence=case=='absence_omitted'; written=case in ('present_written','replacement_written')
    prefix=[]
    for point in ((3,3,3),(4,3,3),(4,4,3),(3,4,3)):
        prefix += [struct.unpack('<i',struct.pack('<f',v))[0] for v in point]+[-13426159,0,0,0x00200030]
    after=prefix.copy()
    if written:
        suffix=rectangle_words(lifecycle._COVER_RECTANGLES[captured],lifecycle._COVER_COLORS[captured],[.25,.5,.125,.375])
        for vertex in range(4):
            for axis,offset in enumerate((24,12,0)): suffix[vertex*7+axis]=lifecycle._float_word(lifecycle._float(suffix[vertex*7+axis])+offset)
            suffix[vertex*7+6]=0x00f000f0
        after+=suffix
    return dict(id=case,captured_meta=captured,current_meta=current,captured_state_identity=100+captured,current_state_identity=100+current,
        same_state_reference=captured==current,captured_state_text='orthlib_coverage_probe:surface_lifecycle_scene[cover='+str(captured)+']',
        current_state_text='orthlib_coverage_probe:surface_lifecycle_scene[cover='+str(current)+']',world_identity=20,captured_world_identity=20,
        current_atlas_identity=31 if stale else 30,captured_atlas_identity=30,captured_generation=1,plan_identity=None if absence else 306 if stale else 305 if captured==2 else 304,
        plan_usable_captured_atlas=not absence,plan_usable_current_atlas=not absence and not stale,sink_identity=200+index,draw_mode=7,format='native BLOCK diagnostic',block_format=True,stride_bytes=28,
        translation=[0.,0.,0.],prefix_before=prefix,sink_after=after,vertices_before=4,vertices_after=8 if written else 4,
        result='WRITTEN' if written else 'ABSENT_OWNER_OMISSION' if absence else 'REJECTED',reason=None if written or absence else 'ATLAS_CHANGED' if stale else 'REQUEST_CHANGED',
        emitted_vertices=4 if written else 0,prefix_preserved=True,unchanged=not written,absence=absence,thread=9)


def collision_words(sprite):
    quads=[]
    for face,corners in enumerate(lifecycle._CUBE_POINTS):
        words=[]
        for corner in corners:
            x,y,z=(.125+.75*v for v in corner)
            u,v=(z,1-y) if face<2 else (x,z) if face<4 else (x,1-y)
            if face in (1,4): u=1-u
            words += [lifecycle._float_word(q) for q in (x,y,z)]+[-1,lifecycle._float_word(lifecycle._interpolate(*sprite[:2],u)),lifecycle._float_word(lifecycle._interpolate(*sprite[2:],v)),lifecycle._CUBE_NORMALS[face]]
        quads.append(words)
    return quads


def full_fixture():
    depth,images=depth_rows_fixture()
    cover=[admission_fixture(case,*states,index) for index,(case,states) in enumerate(zip(lifecycle._COVER_CASES,((0,0),(0,1),(1,1),(0,2),(2,2))))]
    damage=[]
    for phase,generation,destroy,armed,frame in (('before',1,12,5,7),('after',2,13,9,10)):
        source=collision_words([.25,.5,.125,.375]); projected=copy.deepcopy(source)
        for quad in projected:
            for vertex in range(4):
                for axis,(old,new) in enumerate(((.25,.5),(.125,.625))):
                    value=lifecycle._float(quad[vertex*7+4+axis]); quad[vertex*7+4+axis]=lifecycle._float_word(new+(value-old)*.5)
        block=sum(projected,[])
        for index in range(6,len(block),7): block[index]=0x00f000f0
        rgba=bytearray(bytes(lifecycle._BACKGROUND)*128*128)
        for y in range(30,98):
            for x in range(30,98): rgba[(y*128+x)*4:(y*128+x+1)*4]=bytes((90,90,90,255) if (x//8+y//8)%2 else (220,220,220,255))
        image=SimpleNamespace(width=128,height=128,rgba=bytes(rgba))
        images['screenshots/surface_lifecycle-damage_'+phase+'.png']=image
        images['screenshots/surface_lifecycle-damage_world_'+phase+'.png']=SimpleNamespace(width=960,height=540,rgba=bytes((0,0,0,255))*960*540)
        damage.append(dict(id='damage_'+phase,generation=generation,stage=6,thread=9,frame=frame,armed_frame=armed,partial_ticks=.5,world_identity=20,position=[24,12,0],tile_identity=400,
            destroy_identity=destroy,callback_vertices=24,callback_words=block,callback_number=generation,
            stack_classes=[lifecycle._SCENE_CLASS+'$Renderer','net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher','net.minecraft.client.renderer.RenderGlobal','net.minecraft.client.renderer.EntityRenderer','net.minecraft.client.Minecraft'],
            capture_words=block.copy(),capture_vertices=24,capture_foreground=68*68,capture_state_restored=True,capture_pixel_sha256=hashlib.sha256(image.rgba).hexdigest(),
            source_model_identity=500+generation,selected_model_identity=500+generation,source_words=source,damage_words=projected,quad_sprite_identities=[destroy]*6,fresh_selection=True,
            source_sprite_bounds=[.25,.5,.125,.375],destroy_sprite_bounds=[.5,.625,.625,.75],destroy_name='minecraft:blocks/destroy_stage_6',
            callback_source_model_identity=500+generation,callback_damage_model_identity=600+generation,callback_sprite_identities=[destroy]*6,callback_atlas_identity=29+generation,callback_request_identity=102,
            **restored_fields()))
    images['screenshots/main-menu.png']=images['screenshots/surface_lifecycle-damage_world_before.png']
    routes=[('depth_before',1,0)]*2+[('admission_'+case,1,frame) for case,frame in zip(lifecycle._COVER_CASES,(0,2,2,5,5))]
    routes += [('native_ordinary',1,5),('native_damage',1,6),('damage_capture_before',1,7),('admission_stale_atlas_rejected',1,7),
               ('depth_after',2,7),('depth_after',2,7),('native_ordinary',2,8),('native_damage',2,9),('damage_capture_after',2,10)]
    events=[dict(event=event,route=route,generation=generation,active=active,thread=9,frame=frame) for route,generation,frame in routes for event,active in (('enter',1),('leave',0))]
    data=dict(schema=1,complete=True,owner_thread=9,position=[24,12,0],depth=depth,cover=cover,
        transitions=[dict(requested=i,before=i-1,after=i,changed=True,server_thread=8,server_thread_name='Server thread',client_meta=i,client_state_identity=100+i,client_thread=9) for i in (1,2)],
        damage=damage,stale_atlas=admission_fixture('stale_atlas_rejected',2,2,5,True),reader_events=events,readers_at_reload=0,readers_at_retirement=0,
        retirement=[dict(generation=g,plan_index=i,plan_identity=300+(g-1)*10+i,usable_before=True,usable_after=False,readers=0,world_absent=True) for g in (1,2) for i in range(7)],
        generation_before=1,generation_after=2,sprite_before=10,sprite_after=11,destroy_before=12,destroy_after=13,atlas_texture=55,atlas_alive=True,reader_scope=lifecycle._READER_SCOPE,
        reload_frame=7,after_ordinary_generation=2,after_ordinary_frame=9)
    return lifecycle.metadata(),{}, {lifecycle._DATA_PATH:data},images


class ReceiptPrimitivesTest(unittest.TestCase):
    def test_native_lightmap_sentinel_has_argument_two_in_low_short(self):
        # Selected BufferBuilder.lightmap(II) SHORT bytecode writes argument2
        # at offset+0, then argument1 at offset+2; pin the actual byte sequence.
        expected=struct.unpack('<i',bytes.fromhex('30002000'))[0]
        self.assertEqual([expected]*4,lifecycle._sentinel()[6::7])
        self.assertNotEqual(32 | 48 << 16,expected)

    def test_integer_boolean_overflow_and_nonfinite_receipts_reject(self):
        for value in (True, False, 1.5, -1, 2**63):
            with self.subTest(integer=value), self.assertRaises(ValueError): lifecycle._integer(value, "test")
        for value in (True, float("nan"), float("inf"), -float("inf"), 10**10000):
            with self.subTest(kind=type(value).__name__), self.assertRaises(ValueError): lifecycle._number(value, "test")

    def test_exact_receipt_equality_does_not_confuse_boolean_and_integer(self):
        lifecycle._same({"value": [1, True]}, {"value": [1, True]}, "record")
        for value in ({"value": [True, True]}, {"value": [1.0, True]}, {"value": [1, 1]}):
            with self.subTest(value=value), self.assertRaises(ValueError): lifecycle._same(value, {"value": [1, True]}, "record")

    def test_native_words_decode_little_endian_and_reject_nonfinite_bits(self):
        self.assertEqual(1., lifecycle._float(0x3f800000))
        self.assertEqual(-2.5, lifecycle._float(-1071644672))
        self.assertEqual(hashlib.sha256(bytes.fromhex("04030201ffffffff")).hexdigest(),
                         lifecycle._words_hash([0x01020304, -1]))
        for word in (True, 2**31, -(2**31) - 1, 0x7f800000, 0x7fc00000):
            with self.subTest(word=word), self.assertRaises(ValueError): lifecycle._float(word)

    def test_pixel_regions_check_actual_rgba_and_exact_alpha(self):
        image = SimpleNamespace(width=3, height=2, rgba=bytes((20, 40, 60, 255)) * 6)
        lifecycle._region(image, [0, 0, 3, 2], (20, 40, 60, 255), "constant")
        for region, color in (([0, 0, 0, 1], (20, 40, 60, 255)), ([2, 0, 2, 2], (20, 40, 60, 255)),
                              ([0, 0, 3, 2], (22, 40, 60, 255)), ([0, 0, 3, 2], (20, 40, 60, 254))):
            with self.subTest(region=region, color=color), self.assertRaises(ValueError): lifecycle._region(image, region, color, "wrong")


class DepthOracleTest(unittest.TestCase):
    def test_declared_occlusion_regions_have_independent_winners_and_depth(self):
        expected = {"base": ("base", .53), "frame": ("frame", .52), "border": ("border", .51),
                    "cap_over_border": ("cap", .5025), "cap_over_frame": ("cap", .5025),
                    "border_over_frame": ("border", .51), "outside": ("outside", 1.)}
        for name, x, y in lifecycle._DEPTH_PATCHES:
            px, py = lifecycle._depth_patch_center(x, y)
            for dx in range(-2, 3):
                for dy in range(-2, 3):
                    actual, depth = lifecycle._depth_pixel(px + dx, py + dy)
                    with self.subTest(region=name, dx=dx, dy=dy):
                        self.assertEqual(expected[name][0], actual)
                        self.assertAlmostEqual(expected[name][1], depth, places=15)

    def test_pixel_centers_use_top_left_y_and_outside_is_not_base(self):
        self.assertEqual((37, 90), lifecycle._depth_patch_center(.25, .25))
        self.assertEqual((5, 63), lifecycle._depth_patch_center(-.05, .5))
        self.assertEqual(("outside", 1.), lifecycle._depth_pixel(0, 0))
        self.assertEqual(("outside", 1.), lifecycle._depth_pixel(127, 127))
        self.assertEqual(("cap", .5025), lifecycle._depth_pixel(64, 64))
        for x, y in ((-1, 0), (0, 128), (True, 0)):
            with self.subTest(x=x, y=y), self.assertRaises(ValueError): lifecycle._depth_pixel(x, y)

    def test_all_pixels_and_depths_match_for_opposite_submission_orders(self):
        far, far_depth = depth_fixture('far_first')
        near, near_depth = depth_fixture('near_first')
        self.assertEqual(far.rgba, near.rgba); self.assertEqual(far_depth, near_depth)
        counts = lifecycle._depth_image(far, far_depth)
        self.assertEqual({'outside': 5148, 'base': 3254, 'frame': 3874, 'border': 2080, 'cap': 2028}, counts)
        self.assertEqual(counts, lifecycle._depth_image(near, near_depth))

    def test_matching_color_log_cannot_hide_wrong_actual_depth_or_occlusion(self):
        image, depths = depth_fixture()
        for change in ('occluded_cap', 'false_depth', 'wrong_outside_depth', 'alpha', 'outside', 'missing_depth'):
            raw, actual_depth = bytearray(image.rgba), depths.copy()
            x, y = lifecycle._depth_patch_center(.5, .5)
            index = y * 128 + x
            if change == 'occluded_cap': raw[index*4:(index+1)*4] = bytes(lifecycle._rgba(lifecycle._DEPTH_COLORS['base']))
            elif change == 'false_depth': actual_depth[index] = .53
            elif change == 'wrong_outside_depth':
                # This symmetric scene does not distinguish a whole-image Y flip.
                actual_depth[0] = actual_depth[index]
            elif change == 'alpha': raw[index*4+3] = 254
            elif change == 'outside': raw[:4] = bytes(lifecycle._rgba(lifecycle._DEPTH_COLORS['base']))
            else: actual_depth.pop()
            changed = SimpleNamespace(width=128, height=128, rgba=bytes(raw))
            with self.subTest(change=change), self.assertRaises(ValueError): lifecycle._depth_image(changed, actual_depth)


class NativeRectangleTest(unittest.TestCase):
    def test_literal_interpolation_anchor_retains_native_float_rounding(self):
        low=struct.unpack('<f',struct.pack('<I',0x3803126f))[0]
        high=struct.unpack('<f',struct.pack('<I',0x3efffbe7))[0]
        self.assertEqual(0x3eccca58,lifecycle._float_word(lifecycle._interpolate(low,high,.8)))
        self.assertEqual(0x3eccca57,lifecycle._float_word(low+(high-low)*.8))

    def test_item_and_block_formats_have_distinct_last_word_semantics(self):
        sprite = [.25, .5, .125, .375]
        for role, rectangles in lifecycle._DEPTH_RECTANGLES.items():
            for rectangle in rectangles:
                source = rectangle_words(rectangle, lifecycle._DEPTH_COLORS[role], sprite)
                lifecycle._rectangle_source(source, rectangle, lifecycle._DEPTH_COLORS[role], sprite)
                emitted = source.copy()
                for vertex in range(4): emitted[vertex*7+6] = 0x00f000f0
                lifecycle._block_from_source(emitted, source, 'native rectangle')
                self.assertEqual([0x00810000]*4, source[6::7])
                self.assertEqual([0x00f000f0]*4, emitted[6::7])

    def test_source_geometry_color_uv_normal_and_block_mutations_reject(self):
        rectangle, color, sprite = (0, 0, 1, 1, .6), 0xffcc3030, [.25, .5, .125, .375]
        source = rectangle_words(rectangle, color, sprite)
        for component in range(7):
            changed = source.copy(); changed[component] ^= 1
            with self.subTest(source_component=component), self.assertRaises(ValueError):
                lifecycle._rectangle_source(changed, rectangle, color, sprite)
        emitted = source.copy()
        for vertex in range(4): emitted[vertex*7+6] = 0x00f000f0
        for component, value in ((0, 0x3f000000), (3, -1), (4, 0), (6, 0x00ff00ff)):
            changed = emitted.copy(); changed[component] = value
            with self.subTest(block_component=component), self.assertRaises(ValueError):
                lifecycle._block_from_source(changed, source, 'native rectangle')


class LifecycleReceiptTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls): cls.fixture=full_fixture()

    def verify(self, fixture=None): return lifecycle.validate(*(fixture or self.fixture))

    def mutations_reject(self, mutations):
        for label, mutate in mutations:
            fixture=copy.deepcopy(self.fixture)
            mutate(fixture[2][lifecycle._DATA_PATH],fixture[3])
            with self.subTest(label=label), self.assertRaises(ValueError): self.verify(fixture)

    def test_complete_synthetic_receipt_has_exact_12_case_scope(self):
        result=self.verify()
        self.assertEqual(12,len(result['cases']))
        self.assertEqual((65536,65536,28),(result['depth']['rgbaPixels'],result['depth']['depthSamples'],result['depth']['sampleRegions']))
        self.assertEqual(14,result['retirement']['plansRetired'])
        self.assertFalse(result['completeR3MatrixQualified'])
        self.assertFalse(result['finalLightingColorParityQualified'])

    def test_profile_inventory_does_not_accept_omitted_or_duplicate_cases(self):
        for key in ('cases','screenshots','artifacts'):
            fixture=copy.deepcopy(self.fixture); fixture[0][key].pop()
            with self.subTest(key=key),self.assertRaises(ValueError): self.verify(fixture)
        fixture=copy.deepcopy(self.fixture);fixture[0]['cases'][-1]=fixture[0]['cases'][0]
        with self.assertRaises(ValueError): self.verify(fixture)

    def test_depth_schema_inventory_and_source_mutations_reject(self):
        self.mutations_reject([
            ('missing',lambda d,i:d['depth'].pop()),
            ('duplicate',lambda d,i:d['depth'].__setitem__(1,copy.deepcopy(d['depth'][0]))),
            ('old_sprite',lambda d,i:d['depth'][2].__setitem__('sprite_identity',10)),
            ('bool_generation',lambda d,i:d['depth'][0].__setitem__('generation',True)),
            ('same_order',lambda d,i:d['depth'][1].__setitem__('order',d['depth'][0]['order'])),
            ('source_geometry',lambda d,i:d['depth'][0]['sources'][0]['source_words'][0].__setitem__(0,1)),
            ('native_output',lambda d,i:d['depth'][0]['emitted_words'].__setitem__(3,-1)),
        ])

    def test_depth_patches_and_whole_maps_cannot_be_self_consistent_only(self):
        def wrong_both(d,i):
            row=d['depth'][0];sample=row['samples'][0];cx,cy=sample['coordinate'];index=(cy-2)*128+cx-2
            row['depth'][index]=.5025;sample['depth'][0]=.5025
        self.mutations_reject([
            ('wrong_global_and_patch_depth',wrong_both),
            ('moved_patch',lambda d,i:d['depth'][0]['samples'][0].__setitem__('coordinate',[64,64])),
            ('reported_rgba',lambda d,i:d['depth'][0]['samples'][0]['rgba'][0].__setitem__(0,1)),
            ('unobserved_depth_retirement',lambda d,i:d['depth'][0].__setitem__('depth_deleted',False)),
            ('state_change',lambda d,i:d['depth'][0]['state_after'].__setitem__('depthWrite',False)),
        ])

    def test_same_sprite_object_cannot_move_with_consistently_repacked_uvs(self):
        fixture=copy.deepcopy(self.fixture);row=fixture[2][lifecycle._DATA_PATH]['depth'][1]
        row['sprite_bounds']=[.125,.375,.125,.375]
        for source in row['sources']:
            for words in source['source_words']:
                for index in range(4,len(words),7):words[index]=lifecycle._float_word(lifecycle._float(words[index])-.125)
        for index in range(4,len(row['emitted_words']),7):row['emitted_words'][index]=lifecycle._float_word(lifecycle._float(row['emitted_words'][index])-.125)
        with self.assertRaises(ValueError):self.verify(fixture)

    def test_concrete_state_and_server_transition_mutations_reject(self):
        self.mutations_reject([
            ('server_on_client',lambda d,i:d['transitions'][0].__setitem__('server_thread',9)),
            ('no_actual_change',lambda d,i:d['transitions'][0].__setitem__('changed',False)),
            ('client_state_wrong',lambda d,i:d['transitions'][1].__setitem__('client_state_identity',101)),
            ('same_state_token',lambda d,i:d['cover'][1].__setitem__('current_state_identity',100)),
            ('absence_plan',lambda d,i:d['cover'][2].__setitem__('plan_identity',304)),
            ('new_plan_for_stale',lambda d,i:d['cover'][3].__setitem__('plan_identity',305)),
        ])

    def test_nonempty_native_sink_and_rejection_boundary_mutations_reject(self):
        self.mutations_reject([
            ('prefix_changed',lambda d,i:d['cover'][1]['sink_after'].__setitem__(0,0)),
            ('empty_sink',lambda d,i:d['cover'][1].__setitem__('vertices_before',0)),
            ('local_not_world',lambda d,i:d['cover'][0]['sink_after'].__setitem__(28,lifecycle._float_word(.125))),
            ('replacement_reuses_A',lambda d,i:d['cover'][4].__setitem__('sink_after',d['cover'][0]['sink_after'])),
            ('wrong_format',lambda d,i:d['cover'][0].__setitem__('block_format',False)),
            ('wrong_stride',lambda d,i:d['cover'][0].__setitem__('stride_bytes',32)),
            ('wrong_reason',lambda d,i:d['stale_atlas'].__setitem__('reason','REQUEST_CHANGED')),
            ('stale_usable',lambda d,i:d['stale_atlas'].__setitem__('plan_usable_current_atlas',True)),
        ])

    def test_swapped_lightmap_arguments_reject_even_when_entire_prefix_is_preserved(self):
        fixture=copy.deepcopy(self.fixture);row=fixture[2][lifecycle._DATA_PATH]['cover'][1]
        for vertex in range(4):
            row['prefix_before'][vertex*7+6]=0x00300020
            row['sink_after'][vertex*7+6]=0x00300020
        with self.assertRaises(ValueError):self.verify(fixture)

    def test_real_destroy_callback_admission_and_route_mutations_reject(self):
        self.mutations_reject([
            ('enum_only_draw',lambda d,i:d['damage'][0].__setitem__('stack_classes',[lifecycle._SCENE_CLASS+'$Renderer'])),
            ('wrong_stage',lambda d,i:d['damage'][0].__setitem__('stage',5)),
            ('old_model',lambda d,i:d['damage'][1].__setitem__('callback_source_model_identity',501)),
            ('old_atlas',lambda d,i:d['damage'][1].__setitem__('callback_atlas_identity',30)),
            ('wrong_request',lambda d,i:d['damage'][1].__setitem__('callback_request_identity',100)),
            ('old_destroy_sprite',lambda d,i:d['damage'][1]['callback_sprite_identities'].__setitem__(0,12)),
            ('same_frame',lambda d,i:d['damage'][1].__setitem__('armed_frame',5)),
            ('unobserved_frame',lambda d,i:d['damage'][1].__setitem__('frame',11)),
            ('zero_callback_ordinal',lambda d,i:d['damage'][0].__setitem__('callback_number',0)),
            ('fabricated_callback_ordinal',lambda d,i:d['damage'][0].__setitem__('callback_number',999)),
            ('reused_destroy_model',lambda d,i:d['damage'][1].__setitem__('callback_damage_model_identity',601)),
            ('unhashable_stack_member',lambda d,i:d['damage'][0]['stack_classes'].__setitem__(0,[])),
        ])

    def test_destroy_geometry_uv_and_material_mutations_reject(self):
        self.mutations_reject([
            ('wrong_collision',lambda d,i:d['damage'][0]['source_words'][0].__setitem__(0,0)),
            ('wrong_stage_uv',lambda d,i:d['damage'][0]['damage_words'][0].__setitem__(4,0)),
            ('callback_geometry',lambda d,i:d['damage'][0]['callback_words'].__setitem__(0,0)),
            ('capture_geometry',lambda d,i:d['damage'][0]['capture_words'].__setitem__(0,0)),
            ('callback_alpha',lambda d,i:d['damage'][0]['callback_words'].__setitem__(3,0)),
            ('color_as_light',lambda d,i:d['damage'][0]['callback_words'].__setitem__(6,-1)),
        ])

    def test_damage_pixels_reject_rehashed_blank_or_spilled_composite(self):
        for mode in ('blank','flat','outside'):
            fixture=copy.deepcopy(self.fixture);data=fixture[2][lifecycle._DATA_PATH]
            for phase_index,phase in enumerate(('before','after')):
                path='screenshots/surface_lifecycle-damage_'+phase+'.png';raw=bytearray(fixture[3][path].rgba)
                if mode=='blank':raw=bytearray(bytes(lifecycle._BACKGROUND)*128*128)
                elif mode=='flat':
                    for y in range(30,98):
                        for x in range(30,98):raw[(y*128+x)*4:(y*128+x+1)*4]=bytes((200,200,200,255))
                else:raw[:4]=bytes((200,200,200,255))
                image=SimpleNamespace(width=128,height=128,rgba=bytes(raw));fixture[3][path]=image
                data['damage'][phase_index]['capture_pixel_sha256']=hashlib.sha256(raw).hexdigest()
                data['damage'][phase_index]['capture_foreground']=sum(tuple(raw[q:q+4])!=lifecycle._BACKGROUND for q in range(0,len(raw),4))
            with self.subTest(mode=mode),self.assertRaises(ValueError):self.verify(fixture)

    def test_reader_inventory_pairing_and_retirement_mutations_reject(self):
        self.mutations_reject([
            ('lost_reader_pair',lambda d,i:d['reader_events'].__delitem__(slice(0,2))),
            ('unreleased_reader',lambda d,i:d['reader_events'][1].__setitem__('active',1)),
            ('wrong_reader_owner',lambda d,i:d['reader_events'][0].__setitem__('thread',8)),
            ('reader_at_reload',lambda d,i:d.__setitem__('readers_at_reload',1)),
            ('world_alive',lambda d,i:d['retirement'][0].__setitem__('world_absent',False)),
            ('plan_closed_early',lambda d,i:d['retirement'][6].__setitem__('usable_before',False)),
            ('unretired_plan',lambda d,i:d['retirement'].pop()),
            ('retired_wrong_plan',lambda d,i:d['retirement'][4].__setitem__('plan_identity',799)),
            ('atlas_deleted',lambda d,i:d.__setitem__('atlas_alive',False)),
            ('unhashable_reader_route',lambda d,i:d['reader_events'][0].__setitem__('route',{})),
        ])

    def test_damage_composite_reader_must_match_completed_callback_frame(self):
        fixture=copy.deepcopy(self.fixture)
        for row in fixture[2][lifecycle._DATA_PATH]['reader_events']:
            if row['route']=='damage_capture_before':row['frame']=8
        with self.assertRaises(ValueError): self.verify(fixture)

    def test_synchronous_state_transition_and_reload_frames_cannot_drift(self):
        for route,frame in (('admission_present_written',1),('admission_absence_omitted',3),
                            ('admission_old_present_replacement_rejected',4),('depth_after',8)):
            fixture=copy.deepcopy(self.fixture)
            for row in fixture[2][lifecycle._DATA_PATH]['reader_events']:
                if row['route']==route:row['frame']=frame
            with self.subTest(route=route),self.assertRaises(ValueError):self.verify(fixture)
        fixture=copy.deepcopy(self.fixture);fixture[2][lifecycle._DATA_PATH]['damage'][1]['armed_frame']=8
        with self.assertRaises(ValueError):self.verify(fixture)

    def test_earlier_startup_generation_is_retired_without_fabricating_readers(self):
        fixture=copy.deepcopy(self.fixture);data=fixture[2][lifecycle._DATA_PATH]
        for key in ('generation_before','generation_after','after_ordinary_generation'):data[key]+=1
        for group in ('depth','damage','reader_events','retirement'):
            for row in data[group]:row['generation']+=1
        for row in data['cover']+[data['stale_atlas']]:row['captured_generation']+=1
        data['retirement'][:0]=[dict(generation=1,plan_index=i,plan_identity=700+i,usable_before=True,usable_after=False,readers=0,world_absent=True) for i in range(7)]
        self.assertEqual(21,self.verify(fixture)['retirement']['plansRetired'])

    def test_post_reload_ordinary_wait_binds_actual_generation_frame_and_reader(self):
        def remove_ordinary(data,images):
            data['reader_events'][:]=[row for row in data['reader_events'] if not(row['route']=='native_ordinary' and row['generation']==2)]
        def earlier_ordinary(data,images):
            at=next(i for i,row in enumerate(data['reader_events']) if row['route']=='native_ordinary' and row['generation']==2)
            earlier=copy.deepcopy(data['reader_events'][at:at+2])
            for row in earlier:row['frame']-=1
            data['reader_events'][at:at]=earlier
        self.mutations_reject([
            ('old_ordinary_generation',lambda d,i:d.__setitem__('after_ordinary_generation',1)),
            ('ordinary_before_reload',lambda d,i:d.__setitem__('after_ordinary_frame',7)),
            ('fabricated_ordinary_frame',lambda d,i:d.__setitem__('after_ordinary_frame',8)),
            ('wrong_reload_frame',lambda d,i:d.__setitem__('reload_frame',8)),
            ('unobserved_ordinary_reader',remove_ordinary),
            ('omitted_wait_observation',lambda d,i:d.pop('after_ordinary_frame')),
            ('ignored_first_ordinary_callback',earlier_ordinary),
        ])

    def test_native_wait_remains_bounded_at_1200_completed_frames(self):
        for delay in (1,50,1200,1201):
            fixture=copy.deepcopy(self.fixture);data=fixture[2][lifecycle._DATA_PATH]
            ordinary=7+delay;data['after_ordinary_frame']=ordinary
            data['damage'][1]['armed_frame']=ordinary;data['damage'][1]['frame']=ordinary+2
            for row in data['reader_events']:
                if row['generation']!=2:continue
                if row['route']=='native_ordinary':row['frame']=ordinary-1
                elif row['route']=='native_damage':row['frame']=ordinary+1
                elif row['route']=='damage_capture_after':row['frame']=ordinary+2
            with self.subTest(delay=delay):
                if delay<=1200:self.verify(fixture)
                else:
                    with self.assertRaises(ValueError):self.verify(fixture)

    def test_flat_callback_and_smooth_capture_lighting_are_not_equated(self):
        fixture=copy.deepcopy(self.fixture)
        for row in fixture[2][lifecycle._DATA_PATH]['damage']:
            for vertex in range(24):
                row['capture_words'][vertex*7+3]=lifecycle._color_word(0xff808080)
                row['capture_words'][vertex*7+6]=0x00e000e0
        self.verify(fixture)


if __name__ == "__main__":
    unittest.main()
