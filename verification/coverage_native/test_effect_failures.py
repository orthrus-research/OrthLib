"""Adversarial checks for the independently declared native graph boundaries."""
from copy import deepcopy
import importlib.util
import json
from pathlib import Path
from types import SimpleNamespace
import unittest


def module(name):
    spec = importlib.util.spec_from_file_location('c14_test_' + name, Path(__file__).with_name(name + '.py'))
    value = importlib.util.module_from_spec(spec); spec.loader.exec_module(value); return value


c14 = module('effect_failures')
state_fixture = module('test_tile_dispatch').state_fixture


def program_snapshot(count, phase, bindings=0):
    return dict(closed=phase != 'live', contextLost=False, resources=count if phase == 'live' else 0,
        nativeObjects=0 if phase == 'retired' else count, pendingRetirements=count if phase == 'queued' else 0,
        activeBindings=bindings, createdPrograms=count, deletedPrograms=count if phase == 'retired' else 0,
        createdShaders=2*count, deletedShaders=2*count, abandonedObjects=0,
        deletionAttempts=(3 if phase == 'retired' else 2)*count, deletionFailures=0, diagnostics=[])


def retirement(count):
    return dict(programsBeforeClose=program_snapshot(count, 'live'), programsQueued=program_snapshot(count, 'queued'),
        programsRetired=program_snapshot(count, 'retired'), drain=dict(attempted=count, deleted=count, pending=0))


def target(texture, framebuffer, width=24, height=16):
    return dict(texture=texture, framebuffer=framebuffer, width=width, height=height, textureAlive=True, framebufferAlive=True)


def fixture():
    transfer = dict.fromkeys(c14.TRANSFER, 0)
    host = dict(source=target(1,2), sentinel=target(3,4,32,24), sourceBeforeRgba=c14.source_pixels(),
        sentinelBeforeRgba=c14.sentinel_pixels(), programId=5, **retirement(1), sourceTextureAlive=False,
        sourceFramebufferAlive=False, sentinelTextureAlive=False, sentinelFramebufferAlive=False,
        stateBefore=state_fixture(), stateAfter=state_fixture(), transferBefore=transfer.copy(), transferAfter=transfer.copy(), glError=0)
    state = state_fixture()
    state.update({'36006':4,'36010':2,'35725':5,'34016':33985,'texture:33984':1,'texture:33985':3,'viewport':'[2, 3, 13, 9]'})
    rows = []
    for name in c14.CASES:
        point = 'AFTER_BIND' if name == 'after_bind_failure' else 'AFTER_STAGE' if name == 'after_stage_failure' else 'NONE'
        count = 0 if point == 'AFTER_BIND' else 1 if point == 'AFTER_STAGE' else 2
        pixels = [c14.swizzle_pixels(), c14.invert_pixels()]
        stages = [dict(name=('swizzle','invert')[i], width=24, height=16, rgba=pixels[i], hash=c14._java_hash(pixels[i])) for i in range(count)]
        injection = None if point == 'NONE' else dict(completedStages=count, drawFramebuffer=7, readFramebuffer=7,
            program=0, activeTexture=33984, texture=1, viewport=[0,0,24,16],
            rgba=[19,37,83,255]*384 if point == 'AFTER_BIND' else c14.swizzle_pixels())
        parameters = {'10241':9728,'10240':9728,'10242':33071,'10243':33071}
        rows.append(dict(id=name, failurePoint=point, stateBefore=deepcopy(state), transferBefore=transfer.copy(),
            hostBefore=program_snapshot(1,'live',1), ownedTargets=[target(6,7),target(8,9)], injection=injection,
            **retirement(2), caughtInjected=point != 'NONE', completedStages=count, stages=stages,
            stateAfter=deepcopy(state), transferAfter=transfer.copy(), hostAfter=program_snapshot(1,'live',1),
            ownedTexturesAlive=[False,False], ownedFramebuffersAlive=[False,False], borrowedSourceAlive=True, borrowedSentinelAlive=True,
            sourceAfterRgba=c14.source_pixels(), sentinelAfterRgba=c14.sentinel_pixels(),
            sourceParameters=parameters.copy(), sentinelParameters=parameters.copy(),
            stateAfterObservation=deepcopy(state), transferAfterObservation=transfer.copy(), glError=0))
    data = dict(schema=1, width=24, height=16, channelTolerance=1, clientThreadId=40,
        worldIdentity='1234', cases=rows, host=host, scope=c14.SCOPE)
    scenario = {'effectFailureCase'+str(i):row for i,row in enumerate(rows)}
    scenario['effectFailureHost'] = host
    image_pixels = bytes(value for y in range(15,-1,-1) for value in c14.invert_pixels()[y*96:(y+1)*96])
    images = {c14.capture(name):SimpleNamespace(width=24,height=16,rgba=image_pixels) for name in c14.CASES if name.endswith('recovery')}
    images['screenshots/main-menu.png'] = SimpleNamespace(width=960,height=540,rgba=b'')
    profile = dict(c14.metadata(), checks=list(c14.CHECKS))
    return profile, scenario, {c14.DATA:data}, images


class EffectFailureOracleTest(unittest.TestCase):
    def setUp(self):
        self.args = fixture()
        self.data = self.args[2][c14.DATA]

    def validate(self): return c14.validate(*self.args)

    def test_declared_two_failures_and_two_recoveries_reconcile(self):
        result = self.validate()
        self.assertEqual((4,3,1,21), tuple(len(c14.metadata()[key]) for key in ('cases','screenshots','artifacts')) + (len(c14.CHECKS),))
        self.assertEqual((2,2,5,9,18,10,0), tuple(result[key] for key in ('injectedFailures','immediateRecoveryGraphs',
            'completedStages','createdAndDeletedPrograms','createdAndDeletedShaders','createdAndDeletedTargets','maximumChannelError')))
        self.assertFalse(result['donorEffectParityQualified'])

    def test_wrong_failure_point_bindings_pixels_and_stage_count_reject(self):
        for field, value in (('drawFramebuffer',9),('readFramebuffer',2),('program',5),('activeTexture',33985),
                             ('texture',3),('viewport',[2,3,13,9]),('completedStages',1),('rgba',c14.swizzle_pixels())):
            with self.subTest(field=field):
                self.setUp(); self.data['cases'][0]['injection'][field] = value
                with self.assertRaises(ValueError): self.validate()
        self.setUp(); self.data['cases'][2]['injection']['rgba'] = [19,37,83,255]*384
        with self.assertRaises(ValueError): self.validate()

    def test_wrong_immediate_state_and_borrowed_input_reject(self):
        for mutation in ('state','transfer','source','sentinel','parameters','alias','owner'):
            with self.subTest(mutation=mutation):
                self.setUp(); row=self.data['cases'][0]
                if mutation=='state': row['stateAfter']['35725']=0
                elif mutation=='transfer': row['transferAfter']['packBuffer']=8
                elif mutation=='source': row['sourceAfterRgba'][0]=5
                elif mutation=='sentinel': row['sentinelAfterRgba'][0]=0
                elif mutation=='parameters': row['sourceParameters']['10241']=9729
                elif mutation=='alias': row['ownedTargets'][0]['texture']=1
                else: row['hostAfter']['activeBindings']=0
                with self.assertRaises(ValueError): self.validate()

    def test_queued_without_drain_or_abandoned_resources_reject(self):
        for field,value in (('deletedPrograms',0),('pendingRetirements',2),('abandonedObjects',1),('contextLost',True),('deletionFailures',1)):
            with self.subTest(field=field):
                self.setUp(); self.data['cases'][0]['programsRetired'][field]=value
                with self.assertRaises(ValueError): self.validate()
        self.setUp(); self.data['cases'][0]['ownedTexturesAlive']=[0,0]
        with self.assertRaises(ValueError): self.validate()
        self.setUp(); self.data['cases'][2]['injection']['rgba'][0]+=1
        with self.assertRaises(ValueError): self.validate()

    def test_swizzle_hash_and_final_png_recomputed_independently(self):
        self.data['cases'][2]['stages'][0]['rgba'][0]=20
        self.data['cases'][2]['stages'][0]['hash']=c14._java_hash(self.data['cases'][2]['stages'][0]['rgba'])
        with self.assertRaises(ValueError): self.validate()
        self.setUp(); self.data['cases'][1]['stages'][0]['hash']=0
        with self.assertRaises(ValueError): self.validate()
        self.setUp(); image=self.args[3][c14.capture('after_bind_recovery')]
        image.rgba=bytes(c14.invert_pixels())  # Bottom-up raw bytes cannot stand in for the top-down PNG.
        with self.assertRaises(ValueError): self.validate()

    def test_case_order_observation_binding_and_world_identity_reject(self):
        self.data['cases'].reverse()
        with self.assertRaises(ValueError): self.validate()
        for world in ('01','-1','4294967296','1'*5000,1234):
            self.setUp(); self.data['worldIdentity']=world
            with self.subTest(world=str(world)[:20]), self.assertRaises(ValueError): self.validate()
        self.setUp(); self.args[1]['effectFailureCase0']=deepcopy(self.data['cases'][1])
        with self.assertRaises(ValueError): self.validate()


if __name__ == '__main__': unittest.main()
