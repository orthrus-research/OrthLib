"""Independent C04/C11 actual-world lighting and framebuffer oracle.

The equations below describe the selected Cleanroom native pipeline, not a
replacement lighting engine.  Input world light caches, facade attributes and
borrowed lightmap texels remain separate from the native output being checked.
Reference: cleanroom-userdev 0.7.14-alpha loader-sources BlockInfo,
VertexLighterFlat/SmoothAo and LightUtil (exact source hashes in SOURCE_HASHES).
"""
from __future__ import annotations

import itertools
import hashlib
import importlib.util
from pathlib import Path
import math
import struct

SOURCE_HASHES = {
    'BlockInfo': '36f53a721eccf6742dce5dfb191c506ea68e6938d4ef8e21e48db38dce5801fc',
    'VertexLighterFlat': '12e131264805bda25481a7e44db2ed8c12a2abdd72f0ee210a11c3429e0c5141',
    'VertexLighterSmoothAo': '537e1af1fdd2b04bcad8b2f49ecfb73165196eb6c15408bbedc6e075cca8ef52',
}
OFFSETS = tuple(itertools.product(range(-1, 2), repeat=3))
WORLD_OFFSETS = tuple(itertools.product(range(-2,3),repeat=3))
FACES = ((0,-1,0),(0,1,0),(0,0,-1),(0,0,1),(-1,0,0),(1,0,0))
BODY = ((0.,1.,0.),(0.,1.,1.),(1.,1.,1.),(1.,1.,0.))
OVERLAY = ((.25,1.001,.25),(.25,1.001,.75),(.75,1.001,.75),(.75,1.001,.25))
FACADE_Y = .875+(1-.875)/512
FACADE = ((0.,FACADE_Y,0.),(0.,FACADE_Y,1.),(1.,FACADE_Y,1.),(1.,FACADE_Y,0.))
FACADE_COLORS = (0xff5080c0,0xff90c040,0xffc06090,0xff40a0e0)
FACADE_LIGHT = ((16,32),(32,16),(48,64),(64,48))
# Registered before native execution.  The real-valued independent equations
# avoid duplicating native float instruction order.  One packed unit covers its
# float32 evaluation plus nearest-integer packing, for these fixed coordinates.
CORNER_RGB_ERROR = 1
CORNER_LIGHT_ERROR = 1
PIXEL_ERROR = 2
CENTERS = ((4,12,4),(12,12,4),(4,12,12),(12,12,12))
SCOPE = ('Actual WorldClient blocks/light storage; direct public native renderer calls on client owner, not chunk-worker publication. '
         'Query trace covers forwarding seam, not internal World reads. White base texture isolates native corner color and lightmap output.')
CHECKS = tuple('coverage_world_lighting_'+name for name in (
    'native_pipeline','real_world_ready',*(f'part_{part:02d}' for part in range(16)),
    'case_inventory','fresh_reload','owned_retirement','borrowed_atlas_alive'))


def cases(part):
    generation,site,regime=part//8,part%8//2,'lit' if part%2 else 'dark'
    return [dict(id=f'g{generation}_s{site}_{regime}_{mode}_e{int(emissive)}',
                 generation=generation,site=site,regime=regime,mode=mode,emissive=emissive)
            for mode in ('flat','smooth','auto') for emissive in (False,True)]


def metadata():
    images={f'screenshots/world_lighting-part_{part:02d}.png':[576,288] for part in range(16)}
    images['screenshots/main-menu.png']=[960,540]
    return dict(cases=[row['id'] for part in range(16) for row in cases(part)],
                screenshots=list(images),captureShapes=images,
                artifacts=[*(f'data/world_lighting-part_{part:02d}.json' for part in range(16)),
                           'data/world_lighting-summary.json'])


def _require(condition, label):
    if not condition:
        raise ValueError('World lighting evidence: ' + label)


def _same(actual, expected, label):
    _require(type(actual) is type(expected) and actual == expected, label + ' differs')
    if type(expected) is dict:
        for key,value in expected.items(): _same(actual[key],value,label+'.'+str(key))
    elif type(expected) in (list,tuple):
        for index,value in enumerate(expected): _same(actual[index],value,label+'['+str(index)+']')
    return actual


def _fields(value, keys, label):
    _require(type(value) is dict and set(value) == set(keys), label + ' field inventory differs')
    return value


def _array(value, size, label):
    _require(type(value) is list and len(value) == size, label + ' length differs')
    return value


def _integer(value, low, high, label):
    _require(type(value) is int and low <= value <= high, label + ' is not a bounded integer')
    return value


def _number(value, low, high, label):
    _require(type(value) in (int,float) and low <= value <= high and math.isfinite(value), label + ' is not finite/bounded')
    return float(value)


def _f32(value):
    return struct.unpack('<f',struct.pack('<f',value))[0]


def _round(value):
    """Java nearest-integer packing for the nonnegative light/color domain."""
    return math.floor(value+.5)


def _rgba(argb):
    return (argb>>16&255,argb>>8&255,argb&255,argb>>24&255)


def _point(position):
    # Native supplied UP normal; float local coordinates enter the lighter.
    return (_f32(position[0])-.5,_f32(position[1]),_f32(position[2])-.5)


def ambient(samples, position):
    """Trilinear AO of actual physical sample states, including inset height."""
    point=_point(position)
    origins=tuple(-1 if coordinate < 0 else 0 for coordinate in point)
    fractions=tuple(coordinate-origin for coordinate,origin in zip(point,origins))
    total=0.
    for bits in itertools.product((0,1),repeat=3):
        offset=tuple(origin+bit for origin,bit in zip(origins,bits))
        weight=math.prod(fraction if bit else 1-fraction for fraction,bit in zip(fractions,bits))
        total += samples[offset]['ao']*weight
    return max(0.,min(1.,total))


def _combined_level(levels, transparent):
    """Opaque zero-light repair followed by the four-sample mean."""
    c,a,b,d=levels
    if c == 0 and not transparent[0]: c=max(0,max(a,b)-1)
    if a == 0 and not transparent[1]: a=max(0,c-1)
    if b == 0 and not transparent[2]: b=max(0,c-1)
    if d == 0 and not transparent[3]: d=max(0,max(a,b)-1)
    return (c+a+b+d)/4


def light_stencil(samples, side_blocks):
    """24 face-oriented corner means, in light levels rather than packed UV."""
    levels={offset:list(sample['levels']) for offset,sample in samples.items()}
    for offset,blocks in zip(FACES,side_blocks,strict=True):
        if not blocks:
            levels[offset]=[max(levels[(0,0,0)][channel]-1,levels[offset][channel]) for channel in (0,1)]
    result={}
    for bits in itertools.product((0,1),repeat=3):
        diagonal=tuple(2*bit-1 for bit in bits)
        for axis in range(3):
            remaining=[index for index in range(3) if index != axis]
            base=tuple(diagonal[index] if index == axis else 0 for index in range(3))
            edges=[tuple(diagonal[index] if index in (axis,other) else 0 for index in range(3)) for other in remaining]
            use_diagonal=any(samples[offset]['translucent'] for offset in edges)
            offsets=(base,*edges,diagonal if use_diagonal else base)
            transparent=[samples[offset]['translucent'] for offset in offsets]
            result[(axis,*bits)]=tuple(_combined_level([levels[offset][channel] for offset in offsets],transparent) for channel in (0,1))
    return result


def _smooth_weights(position):
    # Regularize the native rational interpolation at cube corners/face axes.
    p=[2*coordinate for coordinate in _point(position)]
    radius=sum(coordinate*coordinate for coordinate in p)
    if radius > 5.98:
        scale=math.sqrt(5.98/radius); p=[coordinate*scale for coordinate in p]
    for axis in range(3):
        if abs(p[axis]) > 1.9999 and all(abs(p[other]) <= 1.0001 for other in range(3) if other != axis):
            p[axis]=math.copysign(1.9999,p[axis]); break
    for axis in range(3):
        other=[index for index in range(3) if index != axis]
        span=sum(abs(p[index]) for index in other)
        if abs(p[axis]) <= 1.0001 and span > 2.9999:
            for index in other: p[index]*=2.9999/span
            break
    else:
        span=sum(abs(coordinate) for coordinate in p)
        if span > 3.9999: p=[coordinate*3.9999/span for coordinate in p]
    result={}
    for bits in itertools.product((0,1),repeat=3):
        v=[coordinate*(1-2*bit) for coordinate,bit in zip(p,bits)]
        for axis in range(3):
            others=[index for index in range(3) if index != axis]
            denominator=(sum(v)+4)*(v[axis]+2)
            for other in others: denominator*=v[axis]+v[other]+3
            result[(axis,*bits)]=(sum(v)+v[axis]+6)/denominator
    total=sum(result.values())
    return {key:weight/total for key,weight in result.items()}


def smooth_light(samples, side_blocks, position):
    stencil=light_stencil(samples,side_blocks)
    weights=_smooth_weights(position)
    # Native normalized SHORT packing: level*32/65535, then multiply32767.
    return tuple(_round(max(0.,min(15.,sum(weight*stencil[key][channel] for key,weight in weights.items())))*32*32767/65535)
                 for channel in (0,1))


def expected_corner(samples, side_blocks, position, argb, floors, smooth, flat_up):
    rgb=_rgba(argb)
    ao=ambient(samples,position) if smooth else 1.
    color=tuple(_round(channel*ao) for channel in rgb[:3])+(rgb[3],)
    light=smooth_light(samples,side_blocks,position) if smooth else tuple(16*level for level in flat_up)
    return color,tuple(max(value,floor) for value,floor in zip(light,floors,strict=True))


def _interpolate(corners, x, z, diagonal):
    """Fixed UP order q0=00,q1=01,q2=11,q3=10; one coherent quad split."""
    if diagonal == 0:
        weights=(1-z,z-x,x,0) if z>=x else (1-x,0,z,x-z)
    else:
        weights=(1-x-z,z,0,x) if x+z<=1 else (0,1-x,x+z-1,1-z)
    return tuple(sum(weight*corner[channel] for weight,corner in zip(weights,corners)) for channel in range(len(corners[0])))


def lightmap_sample(texels, block, sky):
    """Native texture matrix (UV1+8)/256 gives texel position UV1/16."""
    x,z=max(0.,min(15.,block/16)),max(0.,min(15.,sky/16))
    x0,z0=math.floor(x),math.floor(z)
    x1,z1=min(15,x0+1),min(15,z0+1)
    fx,fz=x-x0,z-z0
    return tuple(sum(texels[iz*16+ix][channel]*wx*wz for ix,wx in ((x0,1-fx),(x1,fx)) for iz,wz in ((z0,1-fz),(z1,fz))) for channel in range(4))


def expected_pixel(colors, lights, texels, x, z, diagonal):
    color=_interpolate(colors,x,z,diagonal)
    light=_interpolate(lights,x,z,diagonal)
    illumination=lightmap_sample(texels,*light)
    return tuple(_round(value*factor/255) for value,factor in zip(color,illumination,strict=True))


def _physical(site,offset):
    x,y,z=offset
    if offset==(0,0,0): return 'glowstone' if site>=2 else 'stone'
    obstacle=max(abs(x),abs(y),abs(z))<=1 and y>=0 and (x==1 and z>=0 or x==0 and z==1)
    return ('stone' if site%2==0 else 'glass') if obstacle else 'air'


def _seed(offset,regime):
    x,y,z=offset
    return (0,0) if regime=='dark' else ((3+5*(x+1)+2*(y+1)+3*(z+1))%16,(11+2*(x+1)+3*(y+1)+5*(z+1))%16)


def _native_word(value,label):
    return _integer(value,-2**31,2**31-1,label)


def _float_word(value,label):
    result=struct.unpack('<f',struct.pack('<i',_native_word(value,label)))[0]
    _require(math.isfinite(result),label+' is a nonfinite packed float')
    return result


def _signed(value):
    return value-2**32 if value>=2**31 else value


def _world(rows,case):
    """Derive light from actual native caches, including glass neighbor reads."""
    samples={}
    fields=('offset','state','block','sky','blockLight','kernel','combined0','ao','opacity','lightValue','fullCube','opaque','neighborBrightness','blocksFaces')
    for row,offset in zip(_array(rows,125,'world input cube'),WORLD_OFFSETS,strict=True):
        _fields(row,fields,'world sample')
        _same(row['offset'],list(offset),'world sample coordinate')
        _same(row['kernel'],offset in OFFSETS,'renderer kernel membership')
        block=_physical(case['site'],offset)
        opaque=block in ('stone','glowstone')
        for key,wanted in (('block','minecraft:'+block),('state','minecraft:stone[variant=stone]' if block=='stone' else 'minecraft:'+block),
                           ('opacity',255 if opaque else 0),('lightValue',15 if block=='glowstone' else 0),
                           ('fullCube',opaque),('opaque',opaque),('neighborBrightness',block=='glass'),('blocksFaces',[opaque]*6)):
            _same(row[key],wanted,'world '+key)
        expected_ao=_f32(.2) if opaque else 1.
        _require(abs(_number(row['ao'],.19,1.,'ambient input')-expected_ao)<=1e-8,'actual state AO differs')
        levels=_seed(offset,case['regime'])
        _same(row['blockLight'],levels[0],'seeded actual BLOCK cache')
        _same(row['sky'],levels[1],'seeded actual SKY cache')
        samples[offset]=dict(levels=levels,ao=expected_ao,translucent=not opaque,minimum=15 if block=='glowstone' else 0,
                             state=row['state'],neighbor=block=='glass',blocks=row['blocksFaces'],combined0=row['combined0'])
    for offset,sample in samples.items():
        if offset not in OFFSETS:
            _same(sample['combined0'],None,'outer shell combined-light omission')
            continue
        levels=_world_levels(samples,offset,0)
        _same(sample['combined0'],levels[0]*16+(levels[1]*16<<16),'actual world combined light')
    # Smooth lighting uses each physical state's packed minimum; raw caches are
    # still independently retained above, rather than overwritten by this view.
    kernel={offset:{**samples[offset],'levels':_world_levels(samples,offset,samples[offset]['minimum'])} for offset in OFFSETS}
    return samples,kernel


def _world_levels(samples,offset,minimum):
    sample=samples[offset]
    if sample['neighbor']:
        # Native World uses UP/EAST/WEST/SOUTH/NORTH; DOWN is deliberately absent.
        candidates=[tuple(a+b for a,b in zip(offset,direction)) for direction in FACES[1:]]
        levels=tuple(max(samples[position]['levels'][channel] for position in candidates) for channel in (0,1))
    else: levels=sample['levels']
    return max(minimum,levels[0]),levels[1]


def _queries(rows,samples,smooth,owner):
    expected=[]
    if smooth:
        for offset in OFFSETS:
            expected.append(dict(method='state',offset=list(offset),thread=owner,state=samples[offset]['state']))
            minimum=samples[offset]['minimum']; light=_world_levels(samples,offset,minimum)
            expected.append(dict(method='light',offset=list(offset),thread=owner,minimum=minimum,value=light[0]*16+(light[1]*16<<16)))
    else:
        for offset in ((0,0,0),*FACES):
            minimum=samples[(0,0,0)]['minimum']; light=_world_levels(samples,offset,minimum)
            expected.append(dict(method='light',offset=list(offset),thread=owner,minimum=minimum,value=light[0]*16+(light[1]*16<<16)))
    _same(rows,expected,'native forwarding query order/values/thread')


def _sprite(bounds):
    values=[_number(value,0,1,'atlas endpoint') for value in _array(bounds,4,'atlas rectangle')]
    _require(values[0]<values[1] and values[2]<values[3],'atlas rectangle degenerates')
    return values


def _source(words,role,bounds,projected=True):
    stride=8 if role=='facade' else 7
    _array(words,stride*4,role+' source words')
    positions=(FACADE if projected else BODY) if role=='facade' else BODY if role=='body' else OVERLAY
    uv=((.125,.25),(.125,.875),(.75,.875),(.75,.25)) if role=='facade' else tuple((point[0],point[2]) for point in positions)
    colors=FACADE_COLORS if role=='facade' else (0xff90a0b0 if role=='body' else 0xffcc8040,)*4
    for index,position in enumerate(positions):
        vertex=words[index*stride:(index+1)*stride]
        for value in vertex: _native_word(value,role+' source word')
        _same([_float_word(value,'source position') for value in vertex[:3]],[_f32(value) for value in position],role+' source position')
        _same(vertex[3]&0xffffffff,sum(value<<(8*channel) for channel,value in enumerate(_rgba(colors[index]))),role+' source RGBA')
        for channel in range(2):
            low,high=bounds[channel*2:channel*2+2]
            expected=low+(high-low)*uv[index][channel]
            _require(abs(_float_word(vertex[4+channel],'source UV')-expected)<=1.2e-7,role+' source UV differs')
        if role=='facade':
            _same(vertex[6],FACADE_LIGHT[index][0]+(FACADE_LIGHT[index][1]<<16),'facade raw light floor')
            _same(vertex[7],0x5a007f00,'facade arbitrary native normal/padding preservation')
        else: _same(vertex[6],0x7f00,role+' native UP normal')
    return words


def _generation(value,index):
    _fields(value,('generation','sprite','spriteIdentity','atlasIdentity','spriteBounds','atlasTexture','freshReference','facadeSource','facadeProjected'),'atlas generation')
    for key,wanted in (('generation',index),('sprite','minecraft:blocks/stone'),('freshReference',True)):
        _same(value[key],wanted,'generation '+key)
    for key in ('spriteIdentity','atlasIdentity'): _integer(value[key],1,2**31-1,'generation '+key)
    _integer(value['atlasTexture'],1,2**31-1,'borrowed atlas texture')
    bounds=_sprite(value['spriteBounds'])
    before=_source(value['facadeSource'],'facade',bounds,False)
    projected=_source(value['facadeProjected'],'facade',bounds)
    _same([word for i,word in enumerate(before) if i%8!=1],[word for i,word in enumerate(projected) if i%8!=1],'facade projection nonposition attributes')
    return bounds


def _output(row,case,role,index,generation,samples,kernel,owner):
    _fields(row,('itemWordsBefore','itemWordsAfter','sourceStride','sourceFace','sourceTint','sourceDiffuse','spriteIdentity',
                 'blockWords','vertices','rendered','flatCalls','smoothCalls','queries','ownerThread','resetVertices','sourceUnchanged','role','tile'),'native draw')
    smooth=case['mode']=='smooth' or case['mode']=='auto' and case['site']<2
    for key,wanted in (('role',role),('tile',index),('sourceStride',8 if role=='facade' else 7),('sourceFace','UP'),('sourceTint',-1),
                       ('sourceDiffuse',False),('spriteIdentity',generation['spriteIdentity']),('vertices',4),('rendered',True),
                       ('flatCalls',0 if smooth else 1),('smoothCalls',1 if smooth else 0),('ownerThread',owner),('resetVertices',0),('sourceUnchanged',True)):
        _same(row[key],wanted,'native draw '+key)
    source=_source(_array(row['itemWordsBefore'],1,'native source quads')[0],role,_sprite(generation['spriteBounds']))
    _same(row['itemWordsAfter'],row['itemWordsBefore'],'borrowed source unchanged')
    if role=='facade': _same(source,generation['facadeProjected'],'facade generation source binding')
    _queries(row['queries'],samples,smooth,owner)
    words=_array(row['blockWords'],28,'native BLOCK words')
    positions=BODY if role=='body' else OVERLAY if role=='overlay' else FACADE
    colors=FACADE_COLORS if role=='facade' else (0xff90a0b0 if role=='body' else 0xffcc8040,)*4
    flat_up=_world_levels(samples,(0,1,0),samples[(0,0,0)]['minimum'])
    rgba=[]; lights=[]
    for vertex,position in enumerate(positions):
        packed=words[vertex*7:(vertex+1)*7]
        for word in packed: _native_word(word,'BLOCK word')
        stride=row['sourceStride']
        _same(packed[:3],source[vertex*stride:vertex*stride+3],'native local position')
        _same(packed[4:6],source[vertex*stride+4:vertex*stride+6],'native retained atlas UV')
        floors=FACADE_LIGHT[vertex] if role=='facade' else (240,240) if role=='overlay' and case['emissive'] else (0,0)
        wanted_color,wanted_light=expected_corner(kernel,kernel[(0,0,0)]['blocks'],position,colors[vertex],floors,smooth,flat_up)
        color=tuple(packed[3]>>(channel*8)&255 for channel in range(4))
        light=(packed[6]&65535,packed[6]>>16&65535)
        _same(color[3],wanted_color[3],'native alpha')
        _require(all(abs(a-b)<=(CORNER_RGB_ERROR if smooth else 0) for a,b in zip(color[:3],wanted_color[:3])),'native per-corner RGB differs')
        _require(all(floor<=a<=240 and abs(a-b)<=(CORNER_LIGHT_ERROR if smooth else 0) for a,b,floor in zip(light,wanted_light,floors)),
                 'native per-corner block/sky light differs')
        rgba.append(color); lights.append(light)
    return rgba,lights


IDENTITY = [float(index%5==0) for index in range(16)]
LIGHTMAP_MATRIX = [1/256.,0.,0.,0.,0.,1/256.,0.,0.,0.,0.,1/256.,0.,8/256.,8/256.,8/256.,1.]
PIXEL_KEYS = (3333,3317,3330,3331,3332,3314,3315,3316,32876,32875,32878,32877,3328,3329,3312,3313)


def _extra_state(value):
    _require(type(value) is dict,'extra host state missing')
    units=_integer(value.get('fixedTextureUnits'),2,64,'native fixed texture units')
    scalar=('arrayBuffer','elementBuffer','vertexArray','packBuffer','unpackBuffer','frontFace','clientActiveTexture','attributeDepth','clientAttributeDepth','fixedTextureUnits')
    keys=(*scalar,'dither',*(f'textureDepth:{unit}' for unit in (33984,33985)),
          *(f'textureMatrix:{unit}' for unit in (33984,33985)),*(f'textureEnvironment:{unit}' for unit in (33984,33985)),
          *(f'textureEnables:{33984+unit}' for unit in range(units)),*(f'pixel:{key}' for key in PIXEL_KEYS))
    _fields(value,keys,'extra host state')
    for key in scalar: _integer(value[key],0,2**31-1,'extra '+key)
    _require(type(value['dither']) is bool,'dither state is not boolean')
    for unit in (33984,33985):
        _integer(value[f'textureDepth:{unit}'],1,1024,'texture stack depth')
        _integer(value[f'textureEnvironment:{unit}'],0,2**31-1,'texture environment')
        for component in _array(value[f'textureMatrix:{unit}'],16,'host texture matrix'): _number(component,-1e20,1e20,'host matrix component')
    for unit in range(units):
        for flag in _array(value[f'textureEnables:{33984+unit}'],8,'host texture enable vector'):
            _require(type(flag) is bool,'texture enable state is not boolean')
    for key in PIXEL_KEYS: _integer(value[f'pixel:{key}'],0,2**31-1,'pixel store')
    return value


def _basic_state(value):
    # Reuse the already reviewed exact CoverageState schema, not its acceptance
    # decisions. All new shader/texture/client-array scope is validated above.
    global _geometry_module
    if '_geometry_module' not in globals():
        spec=importlib.util.spec_from_file_location('world_lighting_geometry_schema',Path(__file__).with_name('geometry.py'))
        _geometry_module=importlib.util.module_from_spec(spec); spec.loader.exec_module(_geometry_module)
    return _geometry_module._pixels_state_snapshot(value,'world lighting host state')


def _pixel_inputs(data,outputs):
    _fields(data,('schema','scope','tileSize','backgroundArgb','primitive','sourcePrimitive','indices','projection','modelView',
                 'unitEdgePixels','pixelCenterToLocal','shadeModel','textureEnvironmentMode','baseTexture','lightmap','gammaSetting',
                 'anaglyphEnabled','disabledCapabilities','admittedRectangles','closed','draws','stateRecords','operations','borrowedUnchanged',
                 'allStateRestored','ownedResources','borrowedTextureStillLive'),'native pixel input')
    constants=dict(schema='orthlib.coverage.world-lighting-pixels.v1',
                   scope='Native final BLOCK attributes with borrowed native lightmap and owned constant-white base texture; atlas artwork is intentionally excluded',
                   tileSize=96,backgroundArgb=0,primitive='TRIANGLES',sourcePrimitive='native BLOCK quad',indices=[0,1,2,0,2,3],
                   projection=[-.1,1.1,-1.1,.1,-4.,4.],modelView='positive 90 degree X rotation; PNG horizontal=x and downward=z',
                   unitEdgePixels=[8,88],pixelCenterToLocal='x=(pixelX+0.5)/80-0.1; z=(pixelY+0.5)/80-0.1',
                   shadeModel=7425,textureEnvironmentMode=8448,anaglyphEnabled=False,
                   disabledCapabilities=['fog','lighting','blend','alphaTest','cull','depth','framebufferSrgb','dither'],
                   closed=True,borrowedUnchanged=True,allStateRestored=True,borrowedTextureStillLive=True)
    for key,wanted in constants.items(): _same(data[key],wanted,'pixel '+key)
    _require(_number(data['gammaSetting'],0,1,'gamma setting')==0,'registered neutral gamma differs')
    rectangles=_array(data['admittedRectangles'],3,'admitted capture rectangles')
    for row,role,low,high,height in zip(rectangles,('body','overlay','facade'),(0.,.25,0.),(1.,.75,1.),(1.,_f32(1.001),FACADE_Y),strict=True):
        _fields(row,('id','xz','y'),'capture rectangle')
        _same(row['id'],role,'rectangle role'); _same(row['xz'],[low,high],'rectangle extent')
        _require(abs(_number(row['y'],.8,1.01,'rectangle height')-height)<1e-7,'rectangle height differs')
    _same(data['baseTexture'],dict(size=[1,1],rgba=[255]*4,minFilter=9728,magFilter=9728,wrapS=33071,wrapT=33071,textureMatrix=IDENTITY),'constant white base input')
    lightmap=_fields(data['lightmap'],('borrowedTexture','width','height','minFilter','magFilter','wrapS','wrapT','rgba','sha256','texelOrder','textureMatrix'),'borrowed native lightmap')
    texture=_integer(lightmap['borrowedTexture'],1,2**31-1,'borrowed native lightmap identity')
    for key,wanted in (('width',16),('height',16),('minFilter',9729),('magFilter',9729),('wrapS',10496),('wrapT',10496),
                       ('texelOrder','row-major low-T row first; R,G,B,A unsigned bytes'),('textureMatrix',LIGHTMAP_MATRIX)):
        _same(lightmap[key],wanted,'native lightmap '+key)
    raw=bytes(_integer(value,0,255,'lightmap byte') for value in _array(lightmap['rgba'],1024,'lightmap bytes'))
    _same(lightmap['sha256'],hashlib.sha256(raw).hexdigest(),'borrowed lightmap hash')
    texels=[tuple(raw[index:index+4]) for index in range(0,1024,4)]
    _require(all(texel[3]==255 for texel in texels),'native lightmap alpha differs')
    _require(sum(texels[-1][:3])-sum(texels[0][:3])>=48,'native lightmap lacks registered dark/full-light contrast')
    records=data['stateRecords']; _require(type(records) is list and 1<=len(records)<=20,'host state record inventory')
    for row in records:
        _fields(row,('before','after','extraBefore','extraAfter','restored'),'host restoration record')
        _same(_basic_state(row['before']),_basic_state(row['after']),'basic host restoration')
        _same(_extra_state(row['extraBefore']),_extra_state(row['extraAfter']),'extended host restoration')
        _same(row['restored'],True,'computed host restoration result')
    referenced=set()
    operations=_array(data['operations'],20,'pixel operations')
    for row,operation in zip(operations,('open',*(f'draw_{index}' for index in range(18)),'close'),strict=True):
        _fields(row,('operation','stateRecord'),'pixel operation'); _same(row['operation'],operation,'pixel operation order')
        referenced.add(_integer(row['stateRecord'],0,len(records)-1,'state record index'))
    _same(referenced,set(range(len(records))),'unreferenced state records')
    for index,row in enumerate(_array(data['draws'],18,'pixel draw inventory')):
        _fields(row,('index','blockWords','borrowedTexture','borrowedUnchanged','lightmapSha256','configuredTexture0Matrix','configuredTexture1Matrix','stateRecord'),'pixel draw')
        for key,wanted in (('index',index),('blockWords',outputs[index]['blockWords']),('borrowedTexture',texture),('borrowedUnchanged',True),
                           ('lightmapSha256',lightmap['sha256']),('configuredTexture0Matrix',IDENTITY),('configuredTexture1Matrix',LIGHTMAP_MATRIX),
                           ('stateRecord',operations[index+1]['stateRecord'])):
            _same(row[key],wanted,'pixel draw '+key)
    owned=_fields(data['ownedResources'],('whiteTexture','framebuffer','colorTexture','depthBuffer','liveWhiteTexture','liveFramebuffer','liveColorTexture','liveDepthBuffer'),'owned pixel resources')
    for key in ('whiteTexture','framebuffer','colorTexture','depthBuffer'): _integer(owned[key],1,2**31-1,'owned '+key)
    _require(len({texture,owned['whiteTexture'],owned['colorTexture']})==3,'owned and borrowed texture identities alias')
    for key in ('liveWhiteTexture','liveFramebuffer','liveColorTexture','liveDepthBuffer'): _same(owned[key],False,'owned retirement '+key)
    return texels


def _pixel_tile(image,tile,role,colors,lights,texels):
    low,high=(.25,.75) if role=='overlay' else (0.,1.)
    count=maximum=0
    for py in range(96):
        z=(py+.5)/80-.1
        for px in range(96):
            x=(px+.5)/80-.1
            wanted=expected_pixel(colors,lights,texels,(x-low)/(high-low),(z-low)/(high-low),0) if low<x<high and low<z<high else (0,0,0,0)
            offset=((tile//6*96+py)*image.width+tile%6*96+px)*4
            found=image.rgba[offset:offset+4]
            _require(found[3]==wanted[3],'native final lighting pixel alpha differs')
            error=max(abs(a-b) for a,b in zip(found,wanted,strict=True))
            _require(error<=(PIXEL_ERROR if wanted[3] else 0),'native final lighting pixel differs at '+str((tile,px,py,tuple(found),wanted)))
            count+=1; maximum=max(maximum,error)
    return count,maximum


def _contrast(image,first,second):
    totals=[]
    for tile in (first,second):
        total=0
        for y in range(32,64):
            for x in range(32,64):
                offset=((tile//6*96+y)*image.width+tile%6*96+x)*4
                total+=sum(image.rgba[offset:offset+3])
        totals.append(total/1024)
    _require(totals[1]-totals[0]>=8,'ordinary/emissive native interior contrast missing')
    return totals[1]-totals[0]


def validate(profile,scenario,artifacts,images):
    meta=metadata()
    for key,value in meta.items(): _same(profile.get(key),value,'world lighting profile '+key)
    _fields(artifacts,meta['artifacts'],'data inventory'); _fields(images,meta['screenshots'],'capture inventory')
    for path,shape in meta['captureShapes'].items(): _same([images[path].width,images[path].height],shape,'capture dimensions')
    summary=_fields(artifacts['data/world_lighting-summary.json'],('schema','cases','draws','parts','generations','retirements','plansCreated','plansRetired',
                    'livePlans','resourceReloads','borrowedAtlasTexture','borrowedAtlasAlive','serverThread','clientThread','settingsBefore','settingsAfter'),'lighting summary')
    for key,wanted in (('schema',1),('cases',96),('draws',288),('parts',16),('plansCreated',4),('plansRetired',4),('livePlans',0),('resourceReloads',1),('borrowedAtlasAlive',True)):
        _same(summary[key],wanted,'summary '+key)
    owner=_integer(summary['clientThread'],1,2**63-1,'client owner'); server=_integer(summary['serverThread'],1,2**63-1,'server owner')
    _require(owner!=server,'actual server/client ownership aliases')
    for key in ('settingsBefore','settingsAfter'):
        settings=_fields(summary[key],('ao','gamma','anaglyph','rendererAnaglyph'),'native settings')
        _integer(settings['ao'],0,2,'native AO option'); _number(settings['gamma'],0,16,'native gamma option')
        for flag in ('anaglyph','rendererAnaglyph'): _require(type(settings[flag]) is bool,'native anaglyph option must be boolean')
    _same(summary['settingsAfter'],summary['settingsBefore'],'native settings restoration')
    generations=_array(summary['generations'],2,'atlas generations')
    for index,generation in enumerate(generations): _generation(generation,index)
    for key in ('spriteIdentity','atlasIdentity'): _require(generations[0][key]!=generations[1][key],'fresh reload '+key+' reused')
    _same(summary['borrowedAtlasTexture'],generations[1]['atlasTexture'],'live native atlas binding')
    for index,row in enumerate(_array(summary['retirements'],2,'generation retirements')):
        _fields(row,('generation','bodyUsable','overlayUsable','retiredBucketCounts','facadeSourceAfter','facadeSourceUnchanged','ownerThread'),'generation retirement')
        for key,wanted in (('generation',index),('bodyUsable',False),('overlayUsable',False),('retiredBucketCounts',[0]*14),
                           ('facadeSourceAfter',generations[index]['facadeSource']),('facadeSourceUnchanged',True),('ownerThread',owner)):
            _same(row[key],wanted,'retirement '+key)
    ids=[]; world=None; checked=maximum=0; contrasts=[]
    for part in range(16):
        expected=cases(part)
        data=_fields(artifacts[f'data/world_lighting-part_{part:02d}.json'],('schema','part','generation','site','regime','center','generationInput','cases','pixels','clientThread','serverThread','scope'),'world part')
        for key,wanted in (('schema',1),('part',part),('generation',part//8),('site',part%8//2),('regime',expected[0]['regime']),
                           ('center',list(CENTERS[part%8//2])),('generationInput',generations[part//8]),('clientThread',owner),('serverThread',server),('scope',SCOPE)):
            _same(data[key],wanted,'world part '+key)
        native=[]; attributes=[]
        for ordinal,(row,case) in enumerate(zip(_array(data['cases'],6,'part cases'),expected,strict=True)):
            _fields(row,('id','mode','emissive','worldIdentity','worldBefore','outputs','worldAfter'),'world case')
            for key in ('id','mode','emissive'): _same(row[key],case[key],'native case '+key)
            identity=_integer(row['worldIdentity'],1,2**31-1,'actual WorldClient identity')
            if world is None: world=identity
            _same(identity,world,'actual WorldClient changed during cases/reload')
            samples,kernel=_world(row['worldBefore'],case)
            _same(row['worldAfter'],row['worldBefore'],'actual world inputs changed during draw')
            for draw,(output,role) in enumerate(zip(_array(row['outputs'],3,'native outputs'),('body','overlay','facade'),strict=True)):
                attributes.append(_output(output,case,role,ordinal*3+draw,generations[part//8],samples,kernel,owner))
                native.append(output)
            ids.append(row['id'])
        texels=_pixel_inputs(data['pixels'],native)
        image=images[f'screenshots/world_lighting-part_{part:02d}.png']
        for tile,(colors,lights) in enumerate(attributes):
            count,error=_pixel_tile(image,tile,native[tile]['role'],colors,lights,texels)
            checked+=count; maximum=max(maximum,error)
        if expected[0]['regime']=='dark' and expected[0]['site']<2:
            contrasts.extend(_contrast(image,mode*6+1,mode*6+4) for mode in range(3))
    for key,value in (('worldLightingCases',96),('worldLightingDraws',288),('worldLightingParts',16)):
        _same(scenario.get(key),value,'scenario '+key)
    _same(ids,meta['cases'],'derived complete native case inventory')
    return dict(cases=ids,clientThreadId=owner,serverThreadId=server,worldIdentity=world,
                nativeDraws=288,nativeVertices=1152,worldInputCellsPerCase=125,rendererKernelCells=27,
                checkedPixels=checked,maximumPixelChannelError=maximum,minimumDarkEmissiveContrast=min(contrasts),
                cornerRgbTolerance=CORNER_RGB_ERROR,cornerLightTolerance=CORNER_LIGHT_ERROR,flatCornerTolerance=0,
                resourceReloads=1,inheritedNativeLightingQualified=True,facadeFinalLightingQualified=True,
                scope=SCOPE,textureArtworkParityQualified=False,naturalLightPropagationQualified=False,
                chunkWorkerPublicationQualified=False,donorSpecialLighterParityQualified=False,
                anaglyphParityQualified=False,shaderModParityQualified=False,completeR3MatrixQualified=False)
