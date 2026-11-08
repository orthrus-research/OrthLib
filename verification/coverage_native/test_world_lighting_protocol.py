"""Complete synthetic protocol checks, never evidence of a native game run.

The pixel producer here uses an affine RGB texture and explicit triangle
interpolation, independently of the collector's lightmap/pixel functions.
The native rounding equations have separate analytic tests in the companion
test module; this corpus exercises all artifact, scope and image bindings.
"""
from __future__ import annotations

import copy
import hashlib
import importlib.util
import json
import math
from pathlib import Path
from types import SimpleNamespace
import unittest


def _module(name):
    spec=importlib.util.spec_from_file_location('protocol_'+name,Path(__file__).with_name(name+'.py'))
    value=importlib.util.module_from_spec(spec); spec.loader.exec_module(value)
    return value


fixtures=_module('test_world_lighting')
oracle=fixtures.oracle
OWNER=11
SERVER=52
WORLD=903


def basic_state():
    scalar=(36006,36010,36007,35725,34016,2976,2980,2979,32969,32968,32971,32970,2932,2885,3009,2900,3333,3317)
    state={str(key):0 for key in scalar}
    state.update({'enabled:'+str(key):False for key in (3042,2929,3008,2896,32826,2884,2912,3089,36281)})
    state.update(depthWrite=True,clearDepth=1.,alphaReference=.1,viewport=json.dumps([0,0,960,540]),
                 color=json.dumps([1.,1.,1.,1.]),clearColor=json.dumps([0.,0.,0.,0.]),
                 colorMask=json.dumps([True]*4),projection=json.dumps(oracle.IDENTITY),modelView=json.dumps(oracle.IDENTITY),
                 lightmapX=0.,lightmapY=0.)
    for unit in (33984,33985):
        state['texture:'+str(unit)]=7+unit-33984
        state['textureEnabled:'+str(unit)]=True
    return state


def extra_state():
    state={key:0 for key in ('arrayBuffer','elementBuffer','vertexArray','packBuffer','unpackBuffer','attributeDepth','clientAttributeDepth')}
    state.update(frontFace=2305,clientActiveTexture=33984,fixedTextureUnits=2,dither=True)
    for unit in (33984,33985):
        state['textureDepth:'+str(unit)]=1
        state['textureMatrix:'+str(unit)]=oracle.IDENTITY.copy()
        state['textureEnvironment:'+str(unit)]=8448
        state['textureEnables:'+str(unit)]=[False,True,False,False,False,False,False,False]
    state.update({'pixel:'+str(key):4 if key in (3333,3317) else 0 for key in oracle.PIXEL_KEYS})
    return state


def pixel_metadata(outputs,part):
    rgba=[component for z in range(16) for x in range(16) for component in (12*x+4*z,4*x+12*z,8*x+8*z,255)]
    digest=hashlib.sha256(bytes(rgba)).hexdigest()
    lightmap=dict(borrowedTexture=30+part//8,width=16,height=16,minFilter=9729,magFilter=9729,wrapS=10496,wrapT=10496,
                  rgba=rgba,sha256=digest,texelOrder='row-major low-T row first; R,G,B,A unsigned bytes',textureMatrix=oracle.LIGHTMAP_MATRIX.copy())
    basic=basic_state(); extra=extra_state()
    record=dict(before=basic,after=copy.deepcopy(basic),extraBefore=extra,extraAfter=copy.deepcopy(extra),restored=True)
    return dict(schema='orthlib.coverage.world-lighting-pixels.v1',
                scope='Native final BLOCK attributes with borrowed native lightmap and owned constant-white base texture; atlas artwork is intentionally excluded',
                tileSize=96,backgroundArgb=0,primitive='TRIANGLES',sourcePrimitive='native BLOCK quad',indices=[0,1,2,0,2,3],
                projection=[-.1,1.1,-1.1,.1,-4.,4.],modelView='positive 90 degree X rotation; PNG horizontal=x and downward=z',
                unitEdgePixels=[8,88],pixelCenterToLocal='x=(pixelX+0.5)/80-0.1; z=(pixelY+0.5)/80-0.1',
                shadeModel=7425,textureEnvironmentMode=8448,
                baseTexture=dict(size=[1,1],rgba=[255]*4,minFilter=9728,magFilter=9728,wrapS=33071,wrapT=33071,textureMatrix=oracle.IDENTITY.copy()),
                lightmap=lightmap,gammaSetting=0.,anaglyphEnabled=False,
                disabledCapabilities=['fog','lighting','blend','alphaTest','cull','depth','framebufferSrgb','dither'],
                admittedRectangles=[dict(id='body',xz=[0.,1.],y=1.),dict(id='overlay',xz=[.25,.75],y=oracle._f32(1.001)),
                                    dict(id='facade',xz=[0.,1.],y=oracle.FACADE_Y)],
                closed=True,draws=[dict(index=index,blockWords=output['blockWords'].copy(),borrowedTexture=lightmap['borrowedTexture'],
                                       borrowedUnchanged=True,lightmapSha256=digest,configuredTexture0Matrix=oracle.IDENTITY.copy(),
                                       configuredTexture1Matrix=oracle.LIGHTMAP_MATRIX.copy(),stateRecord=0)
                                   for index,output in enumerate(outputs)],
                stateRecords=[record],operations=[dict(operation=name,stateRecord=0) for name in ('open',*(f'draw_{i}' for i in range(18)),'close')],
                borrowedUnchanged=True,allStateRestored=True,
                ownedResources=dict(whiteTexture=100+part*2,colorTexture=101+part*2,framebuffer=200+part,depthBuffer=300+part,
                                    liveWhiteTexture=False,liveFramebuffer=False,liveColorTexture=False,liveDepthBuffer=False),
                borrowedTextureStillLive=True)


def raster_sheet(outputs):
    """Independent affine-lightmap shader, fixed triangle order, native words."""
    pixels=bytearray(576*288*4)
    for tile,output in enumerate(outputs):
        words=output['blockWords']
        colors=[tuple(words[vertex*7+3]>>(8*channel)&255 for channel in range(4)) for vertex in range(4)]
        lights=[(words[vertex*7+6]&65535,words[vertex*7+6]>>16&65535) for vertex in range(4)]
        low,high=(.25,.75) if output['role']=='overlay' else (0.,1.)
        for y in range(96):
            z=(y+.5)/80-.1
            if not low<z<high: continue
            v=(z-low)/(high-low)
            for x in range(96):
                xx=(x+.5)/80-.1
                if not low<xx<high: continue
                u=(xx-low)/(high-low)
                weights=(1-v,v-u,u,0) if u<=v else (1-u,0,v,u-v)
                color=[sum(weights[j]*colors[j][i] for j in range(4)) for i in range(4)]
                block,sky=[sum(weights[j]*lights[j][i] for j in range(4)) for i in range(2)]
                # The retained 16x16 texels are affine; bilinear filtering
                # evaluates these closed forms at (block/16,sky/16).
                light=(.75*block+.25*sky,.25*block+.75*sky,.5*block+.5*sky,255.)
                result=bytes(math.floor(c*l/255+.5) for c,l in zip(color,light))
                start=((tile//6*96+y)*576+tile%6*96+x)*4
                pixels[start:start+4]=result
    return SimpleNamespace(width=576,height=288,rgba=bytes(pixels))


def corpus():
    meta=oracle.metadata()
    generations=[fixtures.generation(index) for index in range(2)]
    artifacts={}; images={}; first_sheets={}
    for part in range(16):
        generation=generations[part//8]
        rows=[]; outputs=[]
        for case_index,case in enumerate(oracle.cases(part)):
            world=fixtures.world_rows(case)
            draws=[]
            for draw,role in enumerate(('body','overlay','facade')):
                output=fixtures.native_output(case,role,case_index*3+draw)
                draws.append(output); outputs.append(output)
            rows.append(dict(id=case['id'],mode=case['mode'],emissive=case['emissive'],worldIdentity=WORLD,
                             worldBefore=world,worldAfter=copy.deepcopy(world),outputs=draws))
        artifacts[f'data/world_lighting-part_{part:02d}.json']=dict(schema=1,part=part,generation=part//8,site=part%8//2,
            regime='lit' if part%2 else 'dark',center=list(oracle.CENTERS[part%8//2]),generationInput=copy.deepcopy(generation),
            cases=rows,pixels=pixel_metadata(outputs,part),clientThread=OWNER,serverThread=SERVER,scope=oracle.SCOPE)
        if part<8: first_sheets[part]=raster_sheet(outputs)
        images[f'screenshots/world_lighting-part_{part:02d}.png']=first_sheets[part%8]
    settings=dict(ao=1,gamma=.4,anaglyph=False,rendererAnaglyph=False)
    artifacts['data/world_lighting-summary.json']=dict(schema=1,cases=96,draws=288,parts=16,generations=generations,
        retirements=[dict(generation=index,bodyUsable=False,overlayUsable=False,retiredBucketCounts=[0]*14,
                          facadeSourceAfter=generation['facadeSource'].copy(),facadeSourceUnchanged=True,ownerThread=OWNER)
                     for index,generation in enumerate(generations)],
        plansCreated=4,plansRetired=4,livePlans=0,resourceReloads=1,borrowedAtlasTexture=generations[1]['atlasTexture'],
        borrowedAtlasAlive=True,serverThread=SERVER,clientThread=OWNER,settingsBefore=settings,settingsAfter=copy.deepcopy(settings))
    images['screenshots/main-menu.png']=SimpleNamespace(width=960,height=540,rgba=bytes(960*540*4))
    scenario=dict(worldLightingCases=96,worldLightingDraws=288,worldLightingParts=16)
    return meta,scenario,artifacts,images


class CompleteProtocolTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.profile,cls.scenario,cls.artifacts,cls.images=corpus()

    def validate_mutation(self,change):
        data=copy.deepcopy(self.artifacts)
        change(data)
        with self.assertRaises(ValueError): oracle.validate(self.profile,self.scenario,data,self.images)

    def test_complete_96_case_288_draw_pixel_corpus(self):
        result=oracle.validate(self.profile,self.scenario,self.artifacts,self.images)
        self.assertEqual(self.profile['cases'],result['cases'])
        self.assertEqual(288,result['nativeDraws'])
        self.assertEqual(1152,result['nativeVertices'])
        self.assertEqual(288*96*96,result['checkedPixels'])
        self.assertLessEqual(result['maximumPixelChannelError'],1)
        self.assertGreaterEqual(result['minimumDarkEmissiveContrast'],8)
        self.assertFalse(result['donorSpecialLighterParityQualified'])
        self.assertFalse(result['completeR3MatrixQualified'])

    def test_missing_part_rejected(self):
        self.validate_mutation(lambda data:data.pop('data/world_lighting-part_15.json'))

    def test_missing_capture_rejected(self):
        images=self.images.copy(); images.pop('screenshots/world_lighting-part_15.png')
        with self.assertRaises(ValueError): oracle.validate(self.profile,self.scenario,self.artifacts,images)

    def test_representative_case_subset_rejected(self):
        self.validate_mutation(lambda data:data['data/world_lighting-part_00.json']['cases'].pop())

    def test_duplicated_case_rejected(self):
        def change(data):
            rows=data['data/world_lighting-part_00.json']['cases']; rows[1]['id']=rows[0]['id']
        self.validate_mutation(change)

    def test_omitted_shell_cell_rejected(self):
        self.validate_mutation(lambda data:data['data/world_lighting-part_00.json']['cases'][0]['worldBefore'].pop())

    def test_client_server_owner_alias_rejected(self):
        self.validate_mutation(lambda data:data['data/world_lighting-summary.json'].__setitem__('serverThread',OWNER))

    def test_part_owner_disagrees_with_summary_rejected(self):
        self.validate_mutation(lambda data:data['data/world_lighting-part_00.json'].__setitem__('clientThread',OWNER+1))

    def test_world_identity_changes_between_cases_rejected(self):
        self.validate_mutation(lambda data:data['data/world_lighting-part_00.json']['cases'][1].__setitem__('worldIdentity',WORLD+1))

    def test_reload_reuses_sprite_rejected(self):
        def change(data):
            rows=data['data/world_lighting-summary.json']['generations']; rows[1]['spriteIdentity']=rows[0]['spriteIdentity']
        self.validate_mutation(change)

    def test_retirement_missing_face_bucket_rejected(self):
        self.validate_mutation(lambda data:data['data/world_lighting-summary.json']['retirements'][0]['retiredBucketCounts'].pop())

    def test_settings_restoration_changed_rejected(self):
        self.validate_mutation(lambda data:data['data/world_lighting-summary.json']['settingsAfter'].__setitem__('gamma',.8))

    def test_lightmap_hash_mismatch_rejected(self):
        def change(data): data['data/world_lighting-part_00.json']['pixels']['lightmap']['rgba'][0]=9
        self.validate_mutation(change)

    def test_symmetrically_omitted_host_state_rejected(self):
        def change(data):
            record=data['data/world_lighting-part_00.json']['pixels']['stateRecords'][0]
            for key in ('before','after'): del record[key]['viewport']
        self.validate_mutation(change)

    def test_unretired_owned_resource_rejected(self):
        self.validate_mutation(lambda data:data['data/world_lighting-part_00.json']['pixels']['ownedResources'].__setitem__('liveColorTexture',True))

    def test_native_interior_pixel_changed_rejected(self):
        images=self.images.copy(); name='screenshots/world_lighting-part_00.png'; source=images[name]
        pixels=bytearray(source.rgba); pixels[(10*576+10)*4]=40
        images[name]=SimpleNamespace(width=576,height=288,rgba=bytes(pixels))
        with self.assertRaises(ValueError): oracle.validate(self.profile,self.scenario,self.artifacts,images)

    def test_rgb_just_beyond_two_byte_tolerance_rejected(self):
        images=self.images.copy(); name='screenshots/world_lighting-part_00.png'; source=images[name]
        pixels=bytearray(source.rgba); pixels[(10*576+10)*4]=3
        images[name]=SimpleNamespace(width=576,height=288,rgba=bytes(pixels))
        with self.assertRaises(ValueError): oracle.validate(self.profile,self.scenario,self.artifacts,images)

    def test_foreground_alpha_253_rejected(self):
        images=self.images.copy(); name='screenshots/world_lighting-part_00.png'; source=images[name]
        pixels=bytearray(source.rgba); pixels[(10*576+10)*4+3]=253
        images[name]=SimpleNamespace(width=576,height=288,rgba=bytes(pixels))
        with self.assertRaises(ValueError): oracle.validate(self.profile,self.scenario,self.artifacts,images)

    def test_nonblank_picture_cannot_replace_lighting_output(self):
        images=self.images.copy(); images['screenshots/world_lighting-part_00.png']=SimpleNamespace(width=576,height=288,rgba=b'\xff'*(576*288*4))
        with self.assertRaises(ValueError): oracle.validate(self.profile,self.scenario,self.artifacts,images)


if __name__=='__main__':
    unittest.main()
