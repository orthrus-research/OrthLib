"""Independent C07 boundary admission and adversarial native-observation tests."""
import importlib.util
from copy import deepcopy
import json
from pathlib import Path
import struct
from types import SimpleNamespace
import unittest


def module(name):
    spec = importlib.util.spec_from_file_location("tile_failures_test_" + name, Path(__file__).with_name(name + ".py"))
    value = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(value)
    return value


oracle = module("tile_failures")
helpers = module("test_tile_dispatch")
SPRITE = {"name": "orthlib_coverage_probe:blocks/surfaces_white", "minU": .25, "maxU": .5, "minV": .5, "maxV": .75}


def fword(value):
    return struct.unpack("<i", struct.pack("<f", value))[0]


def state(direct=False):
    value = helpers.state_fixture()
    value["2900"] = 7425
    value["2979"] = value["2980"] = 2 if direct else 1
    if direct:
        value["36006"] = value["36010"] = 71
        value["viewport"] = "[0, 0, 32, 32]"
        value["enabled:3042"] = True
        value["color"] = "[0.37, 0.59, 0.83, 0.91]"
    return value


def extra(direct=False):
    value = helpers.extra_fixture()
    value["integer:2993"] = 1 if direct else 0
    return value


def lighting(gl):
    value = {"lightingEnabled": gl["enabled:2896"], "light0Enabled": False, "light1Enabled": False, "colorMaterialEnabled": False,
             "colorMaterialFace": 1032, "colorMaterialParameter": 5634, "shadeModel": gl["2900"],
             "currentColor": json.loads(gl["color"]), "globalAmbient": [.2,.2,.2,1.]}
    for index in (0,1):
        for name in ("Position", "Diffuse", "Ambient", "Specular"):
            value["light" + str(index) + name] = [0.,0.,1.,0.] if name == "Position" else [0.,0.,0.,1.]
    for side in ("front", "back"):
        for name in ("Ambient", "Diffuse", "Specular", "Emission"):
            value[side + name] = [.2,.2,.2,1.] if name == "Ambient" else [.8,.8,.8,1.] if name == "Diffuse" else [0.,0.,0.,1.]
    return value


def base(route, frame, direct):
    position = list(oracle._POSITIONS[route])
    tile_name, renderer_name = {"normal": ("NormalTile", "NormalRenderer"), "fast": ("FastTile", "BatchRenderer"), "prefix": ("PrefixTile", "PrefixRenderer")}[route]
    stack = [{"class": oracle.SCENE, "method": "observe"},
             {"class": oracle.SCENE + "$" + renderer_name, "method": "func_192841_a" if route == "normal" else "renderTileEntityFast"},
             {"class": oracle.DISPATCHER, "method": "func_192854_a"}]
    stack += ([{"class": oracle.SCENE, "method": "runFailure"}] if direct else
              [{"class": "net.minecraft.client.renderer.RenderGlobal", "method": "func_180446_a"},
               {"class": "net.minecraft.client.renderer.EntityRenderer", "method": "func_175068_a"}])
    return {"frame": frame, "route": route, "thread": 40, "tileIdentity": {"normal":41,"fast":42,"prefix":48}[route],
            "tileClass": oracle.SCENE + "$" + tile_name, "rendererClass": oracle.SCENE + "$" + renderer_name,
            "hasFastRenderer": route != "normal", "registryMatches": True, "stack": stack, "stackClasses": [entry["class"] for entry in stack],
            "worldIdentity": 43, "worldMatches": True, "position": position, "bodyLightingPosition": list(position),
            "coverLightingPosition": [position[0],position[1],position[2]-1], "bodyCombinedLight": 0x00f000f0, "coverCombinedLight": 0x00f000e0,
            "destroyStage": -1, "renderPass": -1 if direct else 0, "partialTicks": 0. if direct else .25, "alpha": 1.,
            "callback": [0.,0.,0.] if direct else ([-2.,-.5,3.] if route == "normal" else [1.,-.5,3.]),
            "projection": list(helpers.PROJECTION), "modelView": list(helpers.IDENTITY), "viewport": [0,0,32,32] if direct else [0,0,960,540],
            "ownedStagingIdentity": {"normal":44,"fast":45,"prefix":49}[route]}


def plan(row):
    fast = row["route"] != "normal"
    row.update(bodyPlanIdentity=103 if fast else 101, coverPlanIdentity=104 if fast else 102, atlasGeneration=1)


def native_words(row, count):
    result = []
    route = "fast" if row["route"] == "prefix" else row["route"]
    for vertex in range(count):
        part = "body" if vertex < 24 else "cover"
        face, corner = (vertex % 24) // 4, vertex % 4
        x,y,z = oracle.dispatch._cuboid_vertices(part)[face][corner]
        source_z = z + (1 if part == "cover" else 0)
        u,v = (source_z,1-y) if face < 2 else (x,source_z) if face < 4 else (x,1-y)
        if face in (1,4): u = 1-u
        red,green,blue = oracle.dispatch._RGB[route,part]
        packed = 0xff000000 | blue << 16 | green << 8 | red
        result.extend([fword(local + offset) for local,offset in zip((x,y,z),row["callback"])]
                      + [packed-2**32, fword(.25+.25*u), fword(.5+.25*v), 0x00f000f0])
    return result


def buffer(words):
    return {"bufferIdentity": 46, "vertices": len(words)//7, "drawMode": 7, "blockFormat": True,
            "words": list(words), "privateNativeBatch": True}


def restored(row, direct):
    row.update(stateBefore=state(direct), stateAfter=state(direct), extraStateBefore=extra(direct),
               extraStateAfter=extra(direct), stateRestored=True, stagingVerticesAfterCleanup=0, stagingWordsAfterCleanup=[])


def borrowed(row, prefix, words, failed):
    row.update(borrowedIdentity=46, singletonIdentity=47, privateNativeBatch=True,
               borrowedBefore=len(prefix)//7, borrowedAfter=(len(prefix)+len(words))//7,
               prefixBefore=list(prefix), prefixAfter=list(prefix), appendedWords=list(words),
               prefixPreserved=True, suffixExact=not failed, borrowedFormatPreserved=True)


def recovery_callback(route, frame):
    row = base(route, frame, False)
    plan(row); restored(row, False)
    words = native_words(row,48)
    row.update(nativeWords=words, bodyVertices=24, coverVertices=24)
    if route == "fast": borrowed(row,[],words,False)
    else: row["ownedVerticesAfterUpload"] = 0
    return row


def pixels(case, normal, fast):
    image = SimpleNamespace(width=960,height=540,rgba=b"")
    rgba = bytearray(bytes((0,0,0,255)) * (960*540))
    samples = []
    for route,part in oracle.dispatch._RGB:
        row = normal if route == "normal" else fast
        point = oracle.dispatch._POINT[part]
        x,y = oracle.dispatch._screen(row,point,image)
        color = list(oracle.dispatch._RGB[route,part]) + [255]
        for dy in range(-2,3):
            for dx in range(-2,3):
                start = ((y+dy)*960+x+dx)*4
                rgba[start:start+4] = bytes(color)
        samples.append({"route":route,"part":part,"local":list(point),"screen":[x,y],
                        "expectedRgb":list(oracle.dispatch._RGB[route,part]),"rgba":[list(color) for _ in range(25)],
                        "matchingPixels":25,"passed":True})
    image.rgba = bytes(rgba)
    value = {"name":"recovery_"+case,"capture":oracle.capture(case),"width":960,"height":540,"samples":samples,"passed":True}
    return value,image


def recovery(case, frame, tick=None):
    normal,fast = recovery_callback("normal",frame),recovery_callback("fast",frame)
    value = {"frame":frame,"normal":normal,"fast":fast,"normalCallbacks":1,"fastCallbacks":1,
             "afterBatch":buffer([]) | {"thread":40,"partialTicks":.25}}
    if case is None: return value,None
    value["tick"] = tick
    value["pixels"],image = pixels(case,normal,fast)
    return value,image


def failure(case, frame, tick):
    route,part = case.split("_")
    seed,verify = base("prefix",frame,True),base("prefix",frame,True)
    plan(seed)
    prefix = native_words(seed,24)
    seed.update(mode="seed",before=buffer([]),after=buffer(prefix),stagingVerticesAfterCleanup=0,
                nativeWords=list(prefix),bodyVertices=24,coverVertices=0)
    verify.update(mode="verify",before=buffer(prefix),after=buffer(prefix),stagingVerticesAfterCleanup=0)
    failed = base(route,frame,True)
    plan(failed);restored(failed,True)
    count = 24 if part == "body" else 48
    failed.update(failurePoint="after_body_native_stage" if part=="body" else "after_cover_native_stage_before_commit",
                  stagingVerticesAtFailure=count,stagingWordsAtFailure=native_words(failed,count),
                  stagingBodyVerticesAtFailure=24,stagingCoverVerticesAtFailure=count-24,
                  stateAtFailure=state(True),extraStateAtFailure=extra(True))
    if route == "normal":
        failed["stateAtFailure"]["enabled:3042"] = False
        failed["stateAtFailure"]["color"] = "[1.0, 1.0, 1.0, 1.0]"
        failed["stateAtFailure"]["2979"] += 1; failed["stateAtFailure"]["2980"] += 1
        failed["extraStateAtFailure"]["integer:2993"] += 1
    else: borrowed(failed,prefix,[],True)
    row = {"id":case,"route":route,"part":part,"frame":frame,"tick":tick,"callbackOrder":["seed","failure","verify"],
           "stateBefore":state(),"stateAfter":state(),"extraStateBefore":extra(),"extraStateAfter":extra(),
           "lightingStateBefore":lighting(state()),"lightingStateAfter":lighting(state()),"stateRestored":True,
           "seed":seed,"verify":verify,"failure":failed,"prefixBeforeFailure":list(prefix),"prefixAfterFailure":list(prefix),
           "prefixAfterVerifier":list(prefix),"callerBeforeDispatch":state(True),"callerAfterDispatch":state(True),
           "batchBeforeDraw":buffer(prefix),"batchAfterDraw":buffer([]),"framebuffer":71,"texture":72,
           "framebufferAliveAfter":False,"textureAliveAfter":False,
           "exception":{"wrapper":"net.minecraft.util.ReportedException","exactCause":True,"causes":[
               {"class":"net.minecraft.util.ReportedException","message":"Rendering Block Entity","injectedIdentity":False},
               {"class":oracle.SCENE+"$InjectedFailure","message":"coverage-tile-failure:"+case,"injectedIdentity":True}]}}
    return row


def fixture():
    data = {"schema":"orthlib.coverage.tile-failures/1","ownerThread":40,"worldIdentity":43,
            "normalPosition":[8,9,-8],"fastPosition":[11,9,-8],"prefixPosition":[8,9,-12],"cases":[],"plans":[],
            "plansCreated":4,"plansClosed":4,"worldAbsentAtRetirement":True,"stagingVerticesAtClose":[0,0,0],
            "atlasTextureBeforeClose":8,"atlasTextureAfterClose":8,"atlasAlive":True,"sprite":dict(SPRITE),"scope":oracle.SCOPE}
    for index,kind in enumerate(oracle._KINDS):
        data["plans"].append({"generation":1,"kind":kind,"identity":101+index,"quadCount":6,"usableBeforeClose":True,"usableAfterClose":False})
    scenario = {"caseIds":list(oracle.CASES),"clientThreadId":40,"worldIdentity":43,"scope":oracle.OBSERVED_SCOPE,
                "warmup":recovery(None,20)[0]}
    images = {}
    for index,case in enumerate(oracle.CASES):
        row = failure(case,20+2*index,100+2*index)
        scenario["failure_"+case] = deepcopy(row)
        row["recovery"],image = recovery(case,row["frame"]+1,row["tick"]+1)
        scenario["recovery_"+case] = deepcopy(row["recovery"])
        images[oracle.capture(case)] = image
        data["cases"].append(row)
    return {"cases":list(oracle.CASES)},scenario,{oracle.DATA:data},images


class TileFailureTest(unittest.TestCase):
    def setUp(self):
        self.profile,self.scenario,self.artifacts,self.images = fixture()
        self.data = self.artifacts[oracle.DATA]

    def validate(self):
        return oracle.validate(self.profile,self.scenario,self.artifacts,self.images)

    def synchronize_observations(self):
        for row in self.data["cases"]:
            self.scenario["failure_"+row["id"]] = deepcopy({key:value for key,value in row.items() if key!="recovery"})
            self.scenario["recovery_"+row["id"]] = deepcopy(row["recovery"])

    def test_all_four_exceptions_preserve_real_prefix_and_next_frame_output(self):
        result = self.validate()
        self.assertEqual(list(oracle.CASES),result["cases"])
        self.assertEqual(96,result["protectedPrefixVertices"])
        self.assertEqual(144,result["failedStageVertices"])
        self.assertEqual(384,result["recoveryVertices"])
        self.assertEqual(400,result["recoveryPixelSamples"])
        self.assertFalse(result["automaticFailureTraversalQualified"])
        self.assertFalse(result["nativeRendererTransactionsQualified"])

    def test_registration_exact_inventory_and_projection_reference(self):
        self.assertEqual(39,len(oracle.CHECKS))
        self.assertEqual(4,len(set(oracle.CASES)))
        self.assertEqual([oracle.DATA],oracle.metadata()["artifacts"])
        self.assertEqual(5,len(oracle.metadata()["screenshots"]))
        row = self.data["cases"][0]["failure"]
        values = row["stagingWordsAtFailure"]
        self.assertAlmostEqual(.1,oracle.dispatch._float_word(values[0]),places=7)
        self.assertAlmostEqual(.275,oracle.dispatch._float_word(values[4]),places=7)
        self.assertAlmostEqual(.725,oracle.dispatch._float_word(values[5]),places=7)
        self.assertEqual([307,269],self.data["cases"][0]["recovery"]["pixels"]["samples"][0]["screen"])

    def test_missing_repeated_or_reordered_native_case_cannot_close_group(self):
        for mode in ("profile","data","duplicate","order","observation","warmup"):
            with self.subTest(mode=mode):
                self.setUp()
                if mode=="profile": self.profile["cases"].pop()
                elif mode=="data": self.data["cases"].pop()
                elif mode=="duplicate": self.data["cases"][1]=deepcopy(self.data["cases"][0])
                elif mode=="order": self.data["cases"].reverse()
                elif mode=="observation": self.scenario.pop("failure_normal_body")
                else: self.scenario.pop("warmup")
                with self.assertRaises(ValueError): self.validate()

    def test_native_srg_methods_and_explicit_automatic_routes_are_not_interchangeable(self):
        for mode in ("method","dispatcher","automatic_failure","manual_recovery","pass","registry"):
            with self.subTest(mode=mode):
                self.setUp(); row=self.data["cases"][0]
                callback=row["failure"]
                if mode=="method": callback["stack"][1]["method"]="render"
                elif mode=="dispatcher": callback["stack"][2]["class"]="fake.Dispatcher"
                elif mode=="automatic_failure": callback["stack"].append({"class":"net.minecraft.client.renderer.RenderGlobal","method":"renderEntities"})
                elif mode=="manual_recovery":
                    callback=row["recovery"]["normal"]
                    callback["stack"].append({"class":oracle.SCENE,"method":"runFailure"})
                elif mode=="pass": callback["renderPass"]=0
                else: callback["registryMatches"]=False
                callback["stackClasses"]=[entry["class"] for entry in callback["stack"]]
                self.synchronize_observations()
                with self.assertRaises(ValueError): self.validate()

    def test_stage_geometry_uv_material_light_and_cleanup_are_independently_recomputed(self):
        for mode in ("position","uv","color","face_color","light","nonfinite","count","cleanup","point"):
            with self.subTest(mode=mode):
                self.setUp(); failed=self.data["cases"][3]["failure"]
                words=failed["stagingWordsAtFailure"]
                if mode=="position": words[0]=fword(.5)
                elif mode=="uv": words[4]=fword(.9)
                elif mode=="color": words[3]=-1
                elif mode=="face_color": words[3]+=1
                elif mode=="light": words[6]=0
                elif mode=="nonfinite": words[0]=fword(float("nan"))
                elif mode=="count": failed["stagingCoverVerticesAtFailure"]=0
                elif mode=="cleanup": failed["stagingWordsAfterCleanup"]=[0]
                else: failed["failurePoint"]="after_commit"
                self.synchronize_observations()
                with self.assertRaises(ValueError): self.validate()

    def test_nonempty_prefix_and_verifier_words_must_survive_each_boundary(self):
        for field in ("prefixBeforeFailure","prefixAfterFailure","prefixAfterVerifier"):
            with self.subTest(field=field):
                self.setUp(); self.data["cases"][0][field][0]^=1;self.synchronize_observations()
                with self.assertRaises(ValueError): self.validate()
        self.setUp();self.data["cases"][0]["verify"]["after"]["words"][0]^=1;self.synchronize_observations()
        with self.assertRaises(ValueError): self.validate()
        self.setUp();self.data["cases"][0]["seed"]["nativeWords"]=[];self.synchronize_observations()
        with self.assertRaises(ValueError): self.validate()

    def test_fast_failure_before_commit_cannot_append_any_staged_vertex(self):
        for mode in ("suffix","count","alias","prefix","boolean"):
            with self.subTest(mode=mode):
                self.setUp(); row=self.data["cases"][3]["failure"]
                if mode=="suffix": row["appendedWords"]=row["stagingWordsAtFailure"][:7]
                elif mode=="count": row["borrowedAfter"]+=1
                elif mode=="alias": row["singletonIdentity"]=row["borrowedIdentity"]
                elif mode=="prefix": row["prefixAfter"][0]^=1
                else: row["suffixExact"]=True
                self.synchronize_observations()
                with self.assertRaises(ValueError): self.validate()

    def test_exact_wrapped_injected_cause_is_required(self):
        for mode in ("wrapper","extra","identity","message","case"):
            with self.subTest(mode=mode):
                self.setUp(); error=self.data["cases"][0]["exception"]
                if mode=="wrapper": error["wrapper"]="java.lang.RuntimeException"
                elif mode=="extra": error["causes"].append(deepcopy(error["causes"][-1]))
                elif mode=="identity": error["causes"][1]["injectedIdentity"]=False
                elif mode=="message": error["causes"][0]["message"]="other failure"
                else: error["causes"][1]["message"]="coverage-tile-failure:fast_cover"
                self.synchronize_observations()
                with self.assertRaises(ValueError): self.validate()

    def test_callback_outer_and_lighting_state_cannot_hide_behind_restored_flag(self):
        for mode in ("callback","caller","outer","lighting","empty","arrays","nonvacuous"):
            with self.subTest(mode=mode):
                self.setUp(); row=self.data["cases"][0]
                if mode=="callback": row["failure"]["stateAfter"]["35725"]=99
                elif mode=="caller": row["callerAfterDispatch"]["36006"]+=1
                elif mode=="outer": row["stateAfter"]["36010"]+=1
                elif mode=="lighting": row["lightingStateAfter"]["frontDiffuse"][0]=.3
                elif mode=="empty": row["lightingStateBefore"]={}
                elif mode=="arrays": row["extraStateAfter"]["integer:34964"]=1
                else: row["failure"]["stateAtFailure"]["enabled:3042"]=True
                self.synchronize_observations()
                with self.assertRaises(ValueError): self.validate()

    def test_native_draw_consumes_same_prefix_and_private_target_retires(self):
        for mode in ("count","identity","words","framebuffer","texture"):
            with self.subTest(mode=mode):
                self.setUp(); row=self.data["cases"][1]
                if mode=="count": row["batchAfterDraw"]["vertices"]=24
                elif mode=="identity": row["batchAfterDraw"]["bufferIdentity"]=47
                elif mode=="words": row["batchAfterDraw"]["words"]=[0]
                elif mode=="framebuffer": row["framebufferAliveAfter"]=True
                else: row["textureAliveAfter"]=True
                self.synchronize_observations()
                with self.assertRaises(ValueError): self.validate()

    def test_recovery_must_be_immediate_and_automatically_draw_both_parts(self):
        for mode in ("delay","callback","geometry","batch","sequence"):
            with self.subTest(mode=mode):
                self.setUp(); row=self.data["cases"][0]
                if mode=="delay": row["recovery"]["frame"]+=1
                elif mode=="callback": row["recovery"]["normalCallbacks"]=0
                elif mode=="geometry": row["recovery"]["fast"]["nativeWords"][0]=fword(100)
                elif mode=="batch": row["recovery"]["afterBatch"]["vertices"]=48
                else: self.data["cases"][1]["frame"]+=1
                self.synchronize_observations()
                with self.assertRaises(ValueError): self.validate()

    def test_actual_recovery_capture_projection_and_rgba_must_reconcile(self):
        for mode in ("missing","projection","rgba","count","duplicate"):
            with self.subTest(mode=mode):
                self.setUp(); row=self.data["cases"][0]["recovery"]
                if mode=="missing": self.images.pop(oracle.capture("normal_body"))
                elif mode=="projection": row["pixels"]["samples"][0]["screen"][0]+=1
                elif mode=="rgba": row["pixels"]["samples"][0]["rgba"][0][0]^=1
                elif mode=="count": row["pixels"]["samples"][0]["matchingPixels"]=24
                else: row["pixels"]["samples"][1]=deepcopy(row["pixels"]["samples"][0])
                self.synchronize_observations()
                with self.assertRaises(ValueError): self.validate()

    def test_matching_png_and_samples_still_require_twenty_one_visible_pixels(self):
        for good_pixels in (21,20,0):
            with self.subTest(good_pixels=good_pixels):
                self.setUp()
                sample=self.data["cases"][0]["recovery"]["pixels"]["samples"][0]
                image=self.images[oracle.capture("normal_body")]
                rgba=bytearray(image.rgba)
                x,y=sample["screen"]
                for index in range(good_pixels,25):
                    dy,dx=divmod(index,5)
                    offset=((y+dy-2)*960+x+dx-2)*4
                    rgba[offset:offset+4]=bytes((0,0,0,255))
                    sample["rgba"][index]=[0,0,0,255]
                image.rgba=bytes(rgba)
                sample["matchingPixels"]=good_pixels
                self.synchronize_observations()
                if good_pixels==21:
                    self.assertEqual(4,self.validate()["automaticRecoveryFrames"])
                else:
                    with self.assertRaises(ValueError): self.validate()

    def test_cleanup_and_global_world_owner_are_bound(self):
        for field,value in (("ownerThread",41),("worldIdentity",44),("plansClosed",3),("worldAbsentAtRetirement",False),
                           ("stagingVerticesAtClose",[0,0,24]),("atlasAlive",False),("atlasTextureAfterClose",9)):
            with self.subTest(field=field):
                self.setUp();self.data[field]=value
                with self.assertRaises(ValueError): self.validate()

    def test_malformed_types_nonfinite_or_fabricated_observations_reject(self):
        for mode in ("root","bool","nonfinite","stale","extra"):
            with self.subTest(mode=mode):
                self.setUp()
                if mode=="root": self.artifacts[oracle.DATA]=[]
                elif mode=="bool": self.data["ownerThread"]=True
                elif mode=="nonfinite": self.data["sprite"]["minU"]=float("nan")
                elif mode=="stale": self.scenario["failure_fast_body"]["prefixAfterFailure"][0]^=1
                else: self.scenario["missing_recovery_fast_cover"]={}
                with self.assertRaises(ValueError): self.validate()


if __name__ == "__main__":
    unittest.main()
