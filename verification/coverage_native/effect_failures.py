"""Independent C14 failure-boundary, borrowed-state, pixel and retirement checks."""
from __future__ import annotations
import importlib.util
import json
from pathlib import Path


def _module(name):
    spec=importlib.util.spec_from_file_location('effect_failures_'+name,Path(__file__).with_name(name+'.py'))
    value=importlib.util.module_from_spec(spec); spec.loader.exec_module(value); return value


nested=_module('nested_items')
dispatch=_module('tile_dispatch')
_fields,_same,_array,_integer=nested._fields,nested._same,nested._array,nested._integer
CASES=('after_bind_failure','after_bind_recovery','after_stage_failure','after_stage_recovery')
DATA='data/effect_failures-effect_failure_cases.json'
SCOPE='Consumer-owned swizzle/invert graph exception cleanup and immediate recovery; no donor effect parity'
WIDTH,HEIGHT=24,16
TRANSFER=tuple(str(v) for v in (3330,3331,3332,3314,3315,3316))+('packBuffer','unpackBuffer')
CHECKS=tuple('coverage_effect_failures_effect_failure_'+name+'_'+check for name in CASES
    for check in (('path','state','borrowed','cleanup','pixels') if name.endswith('recovery') else ('path','state','borrowed','cleanup')))+tuple(
    'coverage_effect_failures_effect_failure_'+name for name in ('host_cleanup','state_restore','gl_error'))


def capture(case):
    return 'screenshots/effect_failures-effect_failure_'+case+'.png'


def metadata():
    shapes={capture(case):[WIDTH,HEIGHT] for case in CASES if case.endswith('recovery')}
    shapes['screenshots/main-menu.png']=[960,540]
    return dict(cases=list(CASES),screenshots=list(shapes),captureShapes=shapes,artifacts=[DATA])


def source_pixels():
    return [channel for y in range(HEIGHT) for x in range(WIDTH) for channel in (7*x+3*y,11*y+2*x,(13*x+17*y)%256,255)]


def sentinel_pixels():
    return [channel for y in range(24) for x in range(32) for channel in (3*x+5,5*y+17,2*(x+y)+29,255)]


def swizzle_pixels():
    source=source_pixels()
    return [source[base+channel] for base in range(0,len(source),4) for channel in (2,0,1,3)]


def invert_pixels():
    return [255-value if index%4!=3 else value for index,value in enumerate(swizzle_pixels())]


def _pixels(actual,expected,label,tolerance=0):
    maximum=0
    for found,wanted in zip(_array(actual,len(expected),label),expected,strict=True):
        error=abs(_integer(found,0,255,label+' channel')-wanted)
        if error>tolerance: raise ValueError(label+' pixel differs from its independent channel oracle')
        maximum=max(maximum,error)
    return maximum


def _java_hash(values):
    value=1
    for element in values: value=(31*value+element)&0xffffffff
    return value if value<2**31 else value-2**32


def _snapshot(value,programs,phase,bindings=0):
    retired=phase=='retired'
    closed=phase in ('queued','retired')
    expected=dict(closed=closed,contextLost=False,resources=0 if closed else programs,nativeObjects=0 if retired else programs,
        pendingRetirements=programs if phase=='queued' else 0,activeBindings=bindings,createdPrograms=programs,
        deletedPrograms=programs if retired else 0,createdShaders=programs*2,deletedShaders=programs*2,
        abandonedObjects=0,deletionAttempts=programs*(3 if retired else 2),deletionFailures=0,diagnostics=[])
    _fields(value,expected,'program snapshot')
    for key,wanted in expected.items(): _same(value[key],wanted,'program snapshot '+key)


def _retirement(row,count):
    for key,phase in (('programsBeforeClose','live'),('programsQueued','queued'),('programsRetired','retired')):
        _snapshot(row[key],count,phase)
    _fields(row['drain'],('attempted','deleted','pending'),'retirement drain')
    for key,wanted in (('attempted',count),('deleted',count),('pending',0)): _same(row['drain'][key],wanted,'retirement drain '+key)


def _transfer(value):
    _fields(value,TRANSFER,'pixel transfer state')
    for key,number in value.items(): _integer(number,0,2**31-1,'transfer '+key)
    return value


def _identity(value,width,height):
    _fields(value,('texture','framebuffer','width','height','textureAlive','framebufferAlive'),'native target identity')
    for key,wanted in (('width',width),('height',height),('textureAlive',True),('framebufferAlive',True)):
        _same(value[key],wanted,'target '+key)
    for key in ('texture','framebuffer'): _integer(value[key],1,2**31-1,'target '+key)


def _raw_state(value):
    dispatch._state(value,'effect failure host')
    return value


def _host_inputs(state,host):
    _raw_state(state)
    # Read and draw targets, viewport and two bound textures deliberately differ.
    for key,wanted in (('36006',host['sentinel']['framebuffer']),('36010',host['source']['framebuffer']),
                       ('35725',host['programId']),('34016',33985),('texture:33984',host['source']['texture']),
                       ('texture:33985',host['sentinel']['texture'])):
        _same(state[key],wanted,'bound effect caller '+key)
    _same(json.loads(state['viewport']),[2,3,13,9],'sentinel viewport')


def _case(row,name,host):
    fields=('id','failurePoint','stateBefore','transferBefore','hostBefore','ownedTargets','injection','programsBeforeClose',
            'programsQueued','drain','programsRetired','caughtInjected','completedStages','stages','stateAfter','transferAfter',
            'hostAfter','ownedTexturesAlive','ownedFramebuffersAlive','borrowedSourceAlive','borrowedSentinelAlive',
            'sourceAfterRgba','sentinelAfterRgba','sourceParameters','sentinelParameters','stateAfterObservation','transferAfterObservation','glError')
    _fields(row,fields,'effect graph case')
    failed=name.endswith('failure')
    point='AFTER_BIND' if name=='after_bind_failure' else 'AFTER_STAGE' if name=='after_stage_failure' else 'NONE'
    stages=0 if point=='AFTER_BIND' else 1 if point=='AFTER_STAGE' else 2
    for key,wanted in (('id',name),('failurePoint',point),('caughtInjected',failed),('completedStages',stages),('glError',0),
                       ('ownedTexturesAlive',[False,False]),('ownedFramebuffersAlive',[False,False]),('borrowedSourceAlive',True),('borrowedSentinelAlive',True)):
        _same(row[key],wanted,'effect case '+key)
    for key in ('ownedTexturesAlive','ownedFramebuffersAlive'):
        for alive in _array(row[key],2,'owned object lifetime'):
            _same(alive,False,'owned object deleted')
    _host_inputs(row['stateBefore'],host)
    for key in ('stateAfter','stateAfterObservation'):
        _raw_state(row[key]); _same(row[key],row['stateBefore'],'effect immediate state restoration')
    for key in ('transferBefore','transferAfter','transferAfterObservation'): _transfer(row[key])
    _same(row['transferAfter'],row['transferBefore'],'effect transfer restoration')
    _same(row['transferAfterObservation'],row['transferBefore'],'effect readback transfer restoration')
    for key in ('hostBefore','hostAfter'): _snapshot(row[key],1,'live',1)
    _retirement(row,2)
    targets=_array(row['ownedTargets'],2,'owned graph targets')
    for target in targets: _identity(target,WIDTH,HEIGHT)
    for key in ('texture','framebuffer'):
        ids=[host['source'][key],host['sentinel'][key],*(target[key] for target in targets)]
        if len(set(ids))!=4: raise ValueError('Graph target aliases a borrowed input or another output')
    if failed:
        injection=_fields(row['injection'],('completedStages','drawFramebuffer','readFramebuffer','program','activeTexture','texture','viewport','rgba'),'failure injection')
        for key,wanted in (('completedStages',stages),('drawFramebuffer',targets[0]['framebuffer']),('readFramebuffer',targets[0]['framebuffer']),
                           ('program',0),('activeTexture',33984),('texture',host['source']['texture']),('viewport',[0,0,WIDTH,HEIGHT])):
            _same(injection[key],wanted,'failure boundary '+key)
        _pixels(injection['rgba'],[19,37,83,255]*(WIDTH*HEIGHT) if point=='AFTER_BIND' else swizzle_pixels(),'failure target',0 if point=='AFTER_BIND' else 1)
    else: _same(row['injection'],None,'successful graph injection')
    maximum=0
    for index,stage in enumerate(_array(row['stages'],stages,'completed effect stages')):
        _fields(stage,('name','width','height','rgba','hash'),'native effect stage')
        for key,wanted in (('name',('swizzle','invert')[index]),('width',WIDTH),('height',HEIGHT)):
            _same(stage[key],wanted,'effect stage '+key)
        maximum=max(maximum,_pixels(stage['rgba'],swizzle_pixels() if index==0 else invert_pixels(),'effect stage',1))
        _same(stage['hash'],_java_hash(stage['rgba']),'native stage array hash')
    if point=='AFTER_STAGE':
        _same(row['injection']['rgba'],row['stages'][0]['rgba'],'unchanged first-stage target at failure')
    _pixels(row['sourceAfterRgba'],source_pixels(),'borrowed source')
    _pixels(row['sentinelAfterRgba'],sentinel_pixels(),'borrowed sentinel')
    for key in ('sourceParameters','sentinelParameters'):
        _fields(row[key],('10241','10240','10242','10243'),'borrowed texture parameters')
        for parameter,wanted in (('10241',9728),('10240',9728),('10242',33071),('10243',33071)):
            _same(row[key][parameter],wanted,'borrowed texture parameter')
    return maximum


def validate(profile,scenario,artifacts,images):
    meta=metadata()
    for key,value in meta.items(): _same(profile.get(key),value,'effect profile '+key)
    _same(profile['checks'][-len(CHECKS):],list(CHECKS),'effect check inventory')
    _fields(artifacts,(DATA,),'effect data inventory'); _fields(images,meta['screenshots'],'effect capture inventory')
    data=_fields(artifacts[DATA],('schema','width','height','channelTolerance','clientThreadId','worldIdentity','cases','host','scope'),'effect failure data')
    for key,value in (('schema',1),('width',WIDTH),('height',HEIGHT),('channelTolerance',1),('scope',SCOPE)):
        _same(data[key],value,'effect data '+key)
    owner=_integer(data['clientThreadId'],1,2**63-1,'effect client owner')
    world=data['worldIdentity']
    if type(world) is not str or not 1<=len(world)<=10 or not world.isascii() or not world.isdigit() or str(int(world))!=world or not 0<=int(world)<=2**32-1:
        raise ValueError('Invalid current world identity')
    host=_fields(data['host'],('source','sentinel','sourceBeforeRgba','sentinelBeforeRgba','programId','programsBeforeClose',
        'programsQueued','drain','programsRetired','sourceTextureAlive','sourceFramebufferAlive','sentinelTextureAlive','sentinelFramebufferAlive',
        'stateBefore','stateAfter','transferBefore','transferAfter','glError'),'effect fixture host')
    _identity(host['source'],WIDTH,HEIGHT); _identity(host['sentinel'],32,24)
    _integer(host['programId'],1,2**31-1,'bound caller program')
    _pixels(host['sourceBeforeRgba'],source_pixels(),'initial source'); _pixels(host['sentinelBeforeRgba'],sentinel_pixels(),'initial sentinel')
    _retirement(host,1)
    for key in ('sourceTextureAlive','sourceFramebufferAlive','sentinelTextureAlive','sentinelFramebufferAlive'): _same(host[key],False,'host object retirement')
    for key in ('stateBefore','stateAfter'): _raw_state(host[key])
    _same(host['stateBefore'],host['stateAfter'],'world state restoration')
    for key in ('transferBefore','transferAfter'): _transfer(host[key])
    _same(host['transferBefore'],host['transferAfter'],'world transfer restoration'); _same(host['glError'],0,'host final GL error')
    maximum=0
    for index,(row,name) in enumerate(zip(_array(data['cases'],4,'effect graph cases'),CASES,strict=True)):
        maximum=max(maximum,_case(row,name,host))
        _same(scenario.get('effectFailureCase'+str(index)),row,'bound case observation')
        if name.endswith('recovery'):
            image=images[capture(name)]; _same([image.width,image.height],[WIDTH,HEIGHT],'recovery image size')
            expected=invert_pixels()
            flipped=bytes(expected[(HEIGHT-1-y)*WIDTH*4+x] for y in range(HEIGHT) for x in range(WIDTH*4))
            if any(abs(a-b)>1 for a,b in zip(image.rgba,flipped,strict=True)): raise ValueError('Recovery screenshot differs from independent graph pixels')
            actual=row['stages'][-1]['rgba']
            _same(image.rgba,bytes(actual[(HEIGHT-1-y)*WIDTH*4+x] for y in range(HEIGHT) for x in range(WIDTH*4)),'recovery PNG/raw readback')
    _same(scenario.get('effectFailureHost'),host,'bound host observation')
    _same([images['screenshots/main-menu.png'].width,images['screenshots/main-menu.png'].height],[960,540],'main menu dimensions')
    return dict(cases=list(CASES),clientThreadId=owner,injectedFailures=2,immediateRecoveryGraphs=2,completedStages=5,
        createdAndDeletedPrograms=9,createdAndDeletedShaders=18,createdAndDeletedTargets=10,maximumChannelError=maximum,
        borrowedInputsPreserved=True,donorEffectParityQualified=False,completeR3MatrixQualified=False)
