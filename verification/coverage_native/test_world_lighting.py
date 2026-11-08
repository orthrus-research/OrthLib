"""Analytic and adversarial checks; these tests do not qualify a native run."""
import copy
import importlib.util
from pathlib import Path
import struct
import unittest

spec=importlib.util.spec_from_file_location('world_lighting',Path(__file__).with_name('world_lighting.py'))
oracle=importlib.util.module_from_spec(spec)
spec.loader.exec_module(oracle)


def uniform(levels=(0,0),ao=1.,translucent=True):
    return {offset:dict(levels=levels,ao=ao,translucent=translucent) for offset in oracle.OFFSETS}


def world_rows(case):
    result=[]
    caches={offset:oracle._seed(offset,case['regime']) for offset in oracle.WORLD_OFFSETS}
    for offset in oracle.WORLD_OFFSETS:
        block=oracle._physical(case['site'],offset); opaque=block in ('stone','glowstone')
        levels=caches[offset]
        kernel=offset in oracle.OFFSETS
        if block=='glass':
            neighbors=[tuple(a+b for a,b in zip(offset,delta)) for delta in ((0,1,0),(1,0,0),(-1,0,0),(0,0,1),(0,0,-1))]
            combined=tuple(max(caches[pos][channel] for pos in neighbors) for channel in (0,1))
        else: combined=levels
        result.append(dict(offset=list(offset),state='minecraft:stone[variant=stone]' if block=='stone' else 'minecraft:'+block,
                           block='minecraft:'+block,sky=levels[1],blockLight=levels[0],kernel=kernel,
                           combined0=combined[0]*16+(combined[1]*16<<16) if kernel else None,
                           ao=oracle._f32(.2) if opaque else 1.,opacity=255 if opaque else 0,
                           lightValue=15 if block=='glowstone' else 0,fullCube=opaque,opaque=opaque,
                           neighborBrightness=block=='glass',blocksFaces=[opaque]*6))
    return result


def word(value):
    return struct.unpack('<i',struct.pack('<f',value))[0]


def source_words(role,bounds,projected=True):
    positions=(oracle.FACADE if projected else oracle.BODY) if role=='facade' else oracle.BODY if role=='body' else oracle.OVERLAY
    colors=oracle.FACADE_COLORS if role=='facade' else (0xff90a0b0 if role=='body' else 0xffcc8040,)*4
    uv=((.125,.25),(.125,.875),(.75,.875),(.75,.25)) if role=='facade' else [(point[0],point[2]) for point in positions]
    result=[]
    for index,position in enumerate(positions):
        result.extend(word(coordinate) for coordinate in position)
        result.append(oracle._signed(sum(value<<(channel*8) for channel,value in enumerate(oracle._rgba(colors[index])))))
        result.extend(word(bounds[channel*2]+(bounds[channel*2+1]-bounds[channel*2])*uv[index][channel]) for channel in (0,1))
        if role=='facade': result.extend((oracle.FACADE_LIGHT[index][0]+(oracle.FACADE_LIGHT[index][1]<<16),0x5a007f00))
        else: result.append(0x7f00)
    return result


def generation(index):
    bounds=[.125,.25,.25,.375] if index==0 else [.25,.375,.5,.625]
    return dict(generation=index,sprite='minecraft:blocks/stone',spriteIdentity=101+index,atlasIdentity=201+index,
                spriteBounds=bounds,atlasTexture=301+index,freshReference=True,
                facadeSource=source_words('facade',bounds,False),facadeProjected=source_words('facade',bounds))


def native_output(case,role,tile=0):
    gen=generation(case['generation']); samples,kernel=oracle._world(world_rows(case),case)
    smooth=case['mode']=='smooth' or case['mode']=='auto' and case['site']<2
    source=source_words(role,gen['spriteBounds']); stride=8 if role=='facade' else 7
    positions=oracle.BODY if role=='body' else oracle.OVERLAY if role=='overlay' else oracle.FACADE
    colors=oracle.FACADE_COLORS if role=='facade' else (0xff90a0b0 if role=='body' else 0xffcc8040,)*4
    raw=[]
    for index,position in enumerate(positions):
        floors=oracle.FACADE_LIGHT[index] if role=='facade' else (240,240) if role=='overlay' and case['emissive'] else (0,0)
        color,light=oracle.expected_corner(kernel,kernel[(0,0,0)]['blocks'],position,colors[index],floors,smooth,
                                         oracle._world_levels(samples,(0,1,0),samples[(0,0,0)]['minimum']))
        raw.extend(source[index*stride:index*stride+3]);raw.append(oracle._signed(sum(value<<(8*channel) for channel,value in enumerate(color))))
        raw.extend(source[index*stride+4:index*stride+6]);raw.append(light[0]+(light[1]<<16))
    queries=[]
    for offset in oracle.OFFSETS if smooth else ((0,0,0),*oracle.FACES):
        if smooth: queries.append(dict(method='state',offset=list(offset),thread=11,state=samples[offset]['state']))
        minimum=samples[offset if smooth else (0,0,0)]['minimum']
        level=oracle._world_levels(samples,offset,minimum)
        queries.append(dict(method='light',offset=list(offset),thread=11,minimum=minimum,value=level[0]*16+(level[1]*16<<16)))
    return dict(itemWordsBefore=[source],itemWordsAfter=[source.copy()],sourceStride=stride,sourceFace='UP',sourceTint=-1,sourceDiffuse=False,
                spriteIdentity=gen['spriteIdentity'],blockWords=raw,vertices=4,rendered=True,flatCalls=int(not smooth),smoothCalls=int(smooth),
                queries=queries,ownerThread=11,resetVertices=0,sourceUnchanged=True,role=role,tile=tile)


class NativeMathTests(unittest.TestCase):
    def test_constant_field_reproduces_exact_light_at_all_fixture_vertices(self):
        for level in (0,1,7,15):
            samples=uniform((level,15-level))
            for position in (*oracle.BODY,*oracle.OVERLAY,*oracle.FACADE):
                self.assertEqual((16*level,16*(15-level)),oracle.smooth_light(samples,[True]*6,position))

    def test_opaque_zero_repair_uses_neighbor_levels(self):
        self.assertEqual(0,oracle._combined_level([0,0,0,0],[False]*4))
        self.assertEqual(6.5,oracle._combined_level([0,8,4,0],[False]*4))
        self.assertEqual(3,oracle._combined_level([0,8,4,0],[True]*4))

    def test_axis_neighbor_raise_respects_center_side_blocking(self):
        samples=uniform()
        samples[(0,0,0)]['levels']=(15,9)
        blocked=oracle.light_stencil(samples,[True]*6)
        unblocked=oracle.light_stencil(samples,[False]*6)
        self.assertEqual({(0.,0.)},set(blocked.values()))
        self.assertEqual({(3.5,2.)},set(unblocked.values()))

    def test_corner_ao_is_independent_bilinear_average(self):
        samples=uniform()
        samples[(-1,1,-1)]['ao']=.2
        self.assertAlmostEqual(.8,oracle.ambient(samples,oracle.BODY[0]))
        self.assertEqual(1.,oracle.ambient(samples,oracle.BODY[2]))

    def test_overlay_and_facade_have_distinct_vertical_interpolation(self):
        samples=uniform(ao=.2)
        for offset in oracle.OFFSETS:
            if offset[1]==1: samples[offset]['ao']=.8
        self.assertAlmostEqual(.8,oracle.ambient(samples,oracle.BODY[0]))
        self.assertAlmostEqual(.2+.6*oracle._f32(1.001),oracle.ambient(samples,oracle.OVERLAY[0]))
        self.assertAlmostEqual(.2+.6*oracle.FACADE_Y,oracle.ambient(samples,oracle.FACADE[0]))
        self.assertEqual(.875244140625,oracle.FACADE_Y)

    def test_source_per_channel_max_and_alpha_preservation(self):
        color,light=oracle.expected_corner(uniform((2,1),.2),[True]*6,oracle.FACADE[0],0x315080c0,(16,64),True,(2,1))
        self.assertEqual((16,26,38,49),color)
        self.assertEqual((32,64),light)
        self.assertEqual(((80,128,192,49),(32,64)),oracle.expected_corner(uniform(),[True]*6,oracle.FACADE[0],0x315080c0,(16,64),False,(2,1)))

    def test_full_light_floor_leaves_smooth_color_unchanged(self):
        samples=uniform((2,3),.2)
        plain=oracle.expected_corner(samples,[True]*6,oracle.OVERLAY[0],0xffcc8040,(0,0),True,(2,3))
        emissive=oracle.expected_corner(samples,[True]*6,oracle.OVERLAY[0],0xffcc8040,(240,240),True,(2,3))
        self.assertEqual(plain[0],emissive[0])
        self.assertEqual((240,240),emissive[1])

    def test_native_lightmap_half_texel_mapping_and_bilinear(self):
        texels=[(x*16,z*16,x+z,255) for z in range(16) for x in range(16)]
        self.assertEqual((0.,0.,0.,255.),oracle.lightmap_sample(texels,0,0))
        self.assertEqual((240.,240.,30.,255.),oracle.lightmap_sample(texels,240,240))
        self.assertEqual((24.,40.,4.,255.),oracle.lightmap_sample(texels,24,40))

    def test_light_coordinates_interpolate_before_texture_lookup(self):
        texels=[(255 if x==1 else 0,0,0,255) for z in range(16) for x in range(16)]
        color=[(255,255,255,255)]*4
        light=[(0,0),(0,0),(32,0),(32,0)]
        self.assertEqual((255,0,0,255),oracle.expected_pixel(color,light,texels,.5,.5,0))

    def test_fixed_diagonal_retains_nonaffine_facade_colors(self):
        values=[(0,),(40,),(200,),(80,)]
        self.assertEqual((100.,),oracle._interpolate(values,.5,.5,0))
        self.assertEqual((60.,),oracle._interpolate(values,.5,.5,1))

    def test_type_boundaries_reject_boolean_and_nonfinite(self):
        for value in (True,float('nan'),float('inf'),10**1000):
            with self.assertRaises(ValueError): oracle._number(value,0,15,'sample')
        with self.assertRaises(ValueError): oracle._integer(True,0,15,'sample')
        with self.assertRaises(ValueError): oracle._fields({'a':1,'unexpected':2},('a',),'row')

    def test_physical_neighborhood_has_hand_calculated_body_ao(self):
        case=oracle.cases(0)[2]
        _,kernel=oracle._world(world_rows(case),case)
        expected=[(144,160,176,255),(115,128,141,255),(58,64,70,255),(115,128,141,255)]
        for point,color in zip(oracle.BODY,expected):
            found,_=oracle.expected_corner(kernel,[True]*6,point,0xff90a0b0,(0,0),True,(0,0))
            self.assertEqual(color,found)

    def test_flat_light_has_hand_calculated_lit_and_self_lit_axes(self):
        for part,expected in ((0,(0,0)),(1,(240,128)),(4,(240,0)),(5,(240,128))):
            output=native_output(oracle.cases(part)[0],'body')
            self.assertEqual([expected]*4,[(output['blockWords'][i*7+6]&65535,output['blockWords'][i*7+6]>>16) for i in range(4)])


class WorldProtocolTests(unittest.TestCase):
    def test_glass_combined_light_uses_recorded_outer_shell(self):
        case=oracle.cases(3)[0]
        rows=world_rows(case); samples,_=oracle._world(rows,case)
        offset=(1,1,1)
        actual=oracle._world_levels(samples,offset,0)
        five=[tuple(a+b for a,b in zip(offset,delta)) for delta in ((0,1,0),(1,0,0),(-1,0,0),(0,0,1),(0,0,-1))]
        self.assertEqual(tuple(max(oracle._seed(pos,'lit')[channel] for pos in five) for channel in (0,1)),actual)
        self.assertNotEqual(oracle._seed(offset,'lit'),actual)

    def test_world_rejects_changed_seed_or_invented_combined_answer(self):
        case=oracle.cases(3)[0]
        for mutation in ('seed','combined','kernel','property','missing','duplicate','bool'):
            with self.subTest(mutation=mutation):
                rows=world_rows(case)
                if mutation=='seed': rows[0]['sky']=(rows[0]['sky']+1)%16
                elif mutation=='combined': rows[93]['combined0']=0
                elif mutation=='kernel': rows[0]['kernel']=True
                elif mutation=='property': rows[62]['ao']=1.
                elif mutation=='missing': rows.pop()
                elif mutation=='duplicate': rows[0]=copy.deepcopy(rows[1])
                else: rows[0]['blockLight']=True
                with self.assertRaises(ValueError): oracle._world(rows,case)

    def test_generation_rejects_unprojected_and_lost_native_attributes(self):
        for index in (1,3,6,7):
            gen=generation(0)
            if index==1: gen['facadeProjected'][index]=word(.875)
            else: gen['facadeProjected'][index]^=1
            with self.subTest(index=index),self.assertRaises(ValueError): oracle._generation(gen,0)

    def test_all_native_dispatch_variants_validate(self):
        for part in range(16):
            for case in oracle.cases(part):
                samples,kernel=oracle._world(world_rows(case),case)
                for role in ('body','overlay','facade'):
                    oracle._output(native_output(case,role),case,role,0,generation(case['generation']),samples,kernel,11)

    def test_rejects_query_omission_thread_value_minimum_or_order(self):
        case=oracle.cases(4)[0]; samples,kernel=oracle._world(world_rows(case),case)
        for change in ('omission','thread','minimum','value','order','bool'):
            row=native_output(case,'facade')
            if change=='omission': row['queries'].pop()
            elif change=='thread': row['queries'][0]['thread']=12
            elif change=='minimum': row['queries'][0]['minimum']=0
            elif change=='value': row['queries'][0]['value']=0
            elif change=='order': row['queries'][0],row['queries'][1]=row['queries'][1],row['queries'][0]
            else: row['queries'][0]['thread']=True
            with self.subTest(change=change),self.assertRaises(ValueError):
                oracle._output(row,case,'facade',0,generation(0),samples,kernel,11)

    def test_rejects_changed_source_output_floor_route_and_stale_sprite(self):
        for mode_index in (0,2):
            case=oracle.cases(0)[mode_index]; samples,kernel=oracle._world(world_rows(case),case)
            for change in ('source','color','light','route','sprite','position','uv','alpha'):
                row=native_output(case,'facade')
                if change=='source': row['itemWordsAfter'][0][7]^=1
                elif change=='color': row['blockWords'][3]+=2
                elif change=='light': row['blockWords'][6]-=1
                elif change=='route': row['flatCalls'],row['smoothCalls']=row['smoothCalls'],row['flatCalls']
                elif change=='sprite': row['spriteIdentity']+=1
                elif change=='position': row['blockWords'][1]=word(.875)
                elif change=='uv': row['blockWords'][4]^=1
                else: row['blockWords'][3]^=1<<24
                with self.subTest(mode=mode_index,change=change),self.assertRaises(ValueError):
                    oracle._output(row,case,'facade',0,generation(0),samples,kernel,11)

    def test_fullbright_floor_is_exact_even_for_smooth_route(self):
        case=oracle.cases(0)[3]; samples,kernel=oracle._world(world_rows(case),case)
        row=native_output(case,'overlay'); row['blockWords'][6]-=1
        with self.assertRaises(ValueError): oracle._output(row,case,'overlay',0,generation(0),samples,kernel,11)

    def test_nested_boolean_does_not_masquerade_as_numeric_receipt(self):
        with self.assertRaises(ValueError): oracle._same([{'value':True}],[{'value':1}],'typed evidence')


if __name__=='__main__':
    unittest.main()
