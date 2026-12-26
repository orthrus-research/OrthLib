"""Synthetic native evidence and independent arithmetic/pixel rejection oracles."""
from copy import deepcopy
import hashlib
import importlib.util
from pathlib import Path
import struct
from types import SimpleNamespace
import unittest

SPEC = importlib.util.spec_from_file_location("coverage_coverextra_test", Path(__file__).with_name("coverextra.py"))
extra = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(extra)


def signed(value):
    return value if value < 2**31 else value - 2**32


def word(value):
    return struct.unpack(">i", struct.pack(">f", value))[0]


def f32(value):
    return struct.unpack(">f", struct.pack(">f", value))[0]


def geometry(side, face):
    bounds = [0., 0., 0., 1., 1., 1.]
    axis = {"DOWN": 1, "UP": 1, "NORTH": 2, "SOUTH": 2, "WEST": 0, "EAST": 0}[side]
    upper = side in ("UP", "SOUTH", "EAST")
    bounds[axis if upper else axis + 3] = .875 if upper else .125
    x, y, z, X, Y, Z = bounds
    points = {"DOWN": [(x,y,z),(X,y,z),(X,y,Z),(x,y,Z)],
              "UP": [(x,Y,z),(x,Y,Z),(X,Y,Z),(X,Y,z)],
              "NORTH": [(x,y,z),(x,Y,z),(X,Y,z),(X,y,z)],
              "SOUTH": [(x,y,Z),(X,y,Z),(X,Y,Z),(x,Y,Z)],
              "WEST": [(x,y,z),(x,y,Z),(x,Y,Z),(x,Y,z)],
              "EAST": [(X,y,z),(X,Y,z),(X,Y,Z),(X,y,Z)]}[face]
    uv = [(a if face not in ("WEST", "EAST") else c,
           z + Z - c if face == "DOWN" else c if face == "UP" else 1-b) for a,b,c in points]
    if face in ("NORTH", "EAST"):
        uv = [(1 - u, v) for u, v in uv]
    return points, uv


def rotate(side, spin, point, offset):
    x, y, z = point
    if side in ("DOWN", "UP"):
        x, z = {"NORTH": (x,z), "WEST": (z,1-x), "EAST": (1-z,x), "SOUTH": (1-x,1-z)}[spin]
    if side == "DOWN": y -= offset
    elif side == "UP": y += offset
    elif side == "NORTH": z -= offset
    elif side == "SOUTH": z += offset
    elif side == "WEST": x -= offset
    else: x += offset
    return [x,y,z]


def transform(side, spin, offset):
    origin = rotate(side, spin, (0,0,0), offset)
    basis = [rotate(side, spin, point, offset) for point in ((1,0,0),(0,1,0),(0,0,1))]
    return [value for axis in range(3) for value in
            [*(round(point[axis]-origin[axis]) for point in basis), origin[axis]]]


def quad(side, face, spin, offset, material, sprite, argb):
    points, uv = geometry(side, face)
    points = [rotate(side, spin, point, offset) for point in points]
    # Native sample atlas has exact dyadic bounds [.25,.5] x [.125,.375].
    packed_color = signed((argb & 0xff00ff00) | ((argb >> 16) & 255) | ((argb & 255) << 16))
    normal = {"DOWN": 129 << 8, "UP": 127 << 8, "NORTH": 129 << 16,
              "SOUTH": 127 << 16, "WEST": 129, "EAST": 127}[face]
    words = []
    for point, (u,v) in zip(points, uv):
        words.extend([*(word(value) for value in point), packed_color,
                      word(f32(.25 + f32(.25 * f32(u)))), word(f32(.125 + f32(.25 * f32(v)))), normal])
    return {"face": face, "words": words, "source_xyz": points, "source_uv": [list(value) for value in uv],
            "argb": signed(argb), "sprite": sprite, "material": material, "tint": -1, "diffuse": True}


def fixture():
    prefixes = {name: "orthlib:verification/composition-"+name for name in ("plate", "digital", "glass")}
    colors = dict(zip(extra.MODES, (0xff9a7ac4,0xff3e8bc0,0xff86aa65,0xffe7bc4b,0xff64bc9b,0xff8c7b70)))
    data = {"schema": 1, "tile_size": 64, "columns": 8, "fluid_base_columns": 4,
            "background_argb": signed(0xff1f2b3b), "digital_operation_policy": extra.POLICY,
            "ccl_reference": dict(extra.CCL_REFERENCE), "behavior_references": dict(extra.REFERENCES),
            "limits": list(extra.LIMITS), "sprites": {}, "adjacency_rows": [], "digital_rows": []}
    for kind, name in (("plate","iron_block"),("digital","stone"),("glass","glass")):
        data["sprites"][prefixes[kind]] = {"name":"minecraft:blocks/"+name,
            "min_u":.25,"max_u":.5,"min_v":.125,"max_v":.375}
    buffers = {name: bytearray(width*height*4) for name,(width,height) in extra.CAPTURES.items()}
    def pixels(sheet, index, color, glass=False):
        path = "screenshots/surfaces-"+sheet+".png"
        width, height = extra.CAPTURES[path]
        columns = width//64
        raw = bytearray(bytes((31,43,59,255))*4096)
        for y in range(12,52):
            for x in range(12,52):
                value = (170,221,238,255) if glass and x<16 else (color>>16&255,color>>8&255,color&255,255)
                raw[(y*64+x)*4:(y*64+x+1)*4] = bytes(value)
        for y in range(64):
            start = ((index//columns*64+y)*width+index%columns*64)*4
            buffers[path][start:start+256] = raw[y*256:(y+1)*256]
        return hashlib.sha256(raw).hexdigest(), 1600
    def row(side, quads, tile, sheet, color, glass=False):
        emission=[]
        for item in quads:
            for index in range(4):
                emission.extend([*item["words"][index*7:index*7+6], 0x00f00000])
        digest, foreground = pixels(sheet,tile,color,glass)
        return {"attachment":side,"native_quads":quads,"native_emitted_words":emission,
                "vertices":len(quads)*4,"foreground":foreground,"pixel_sha256":digest,"tile":tile,
                "view":side,"packing_matches_definition":True,"restored":True,"expected_quads":len(quads),
                "sheet":sheet,"requested_layer":"CUTOUT_MIPPED"}
    axes = {"DOWN":1,"UP":1,"NORTH":2,"SOUTH":2,"WEST":0,"EAST":0}
    for side in extra.FACES:
        for mask in range(64):
            faces=[face for index,face in enumerate(extra.FACES) if axes[side]==axes[face] or not(mask>>index&1)]
            quads=[quad(side,face,"NORTH",0,0,prefixes["plate"],0xff7ca9d3) for face in faces]
            record=row(side,quads,mask,"cover_composition_adjacency_"+side.lower(),0xff7ca9d3)
            record.update(adjacent_cover_mask=mask,thickness=.125,source_faces=faces,argb=signed(0xff7ca9d3))
            data["adjacency_rows"].append(record)
    for side in extra.FACES:
        for spin_index,spin in enumerate(extra.SPINS):
            for mode_index,mode in enumerate(extra.MODES):
                fluid=mode=="FLUID"
                quads=[quad(side,side,spin,.001,0,prefixes["digital"],colors[mode])]
                if fluid: quads.append(quad(side,side,spin,.0025,1,prefixes["glass"],0xffaaddee))
                record=row(side,quads,spin_index*6+mode_index,"cover_composition_digital_"+side.lower(),colors[mode],fluid)
                record.update(spin=spin,mode=mode,base_transform=transform(side,spin,.001),
                    glass_transform=transform(side,spin,.0025) if fluid else None,
                    incoming_front_offset=.001,glass_additional_local_offset=.0015 if fluid else 0,
                    rotation_appended_to_source_ops=mode!="PROXY",source_rotation_applied_to_translation=side in ("DOWN","UP"),
                    base_argb=signed(colors[mode]),glass_argb=signed(0xffaaddee) if fluid else None)
                if fluid:
                    direction={"DOWN":(0,-1,0),"UP":(0,1,0),"NORTH":(0,0,-1),"SOUTH":(0,0,1),"WEST":(-1,0,0),"EAST":(1,0,0)}[side]
                    control="cover_composition_fluid_base_"+side.lower()
                    digest,fg=pixels(control,spin_index,colors[mode])
                    record.update(actual_glass_displacement=[v*.0015 for v in direction],base_only_sheet=control,
                        base_only_tile=spin_index,base_only_pixel_sha256=digest,base_only_foreground=fg,
                        base_only_vertices=4,base_only_restored=True)
                data["digital_rows"].append(record)
    images={name:SimpleNamespace(width=extra.CAPTURES[name][0],height=extra.CAPTURES[name][1],rgba=bytes(value))
            for name,value in buffers.items()}
    return data,images


class CoverExtraTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data,cls.images=fixture()

    def test_complete_native_case_inventory_and_derived_totals(self):
        result=extra.validate(self.data,self.images)
        self.assertEqual(result["cases"],list(extra.CASE_IDS))
        self.assertEqual((result["nativeQuads"],result["nativeVertices"],result["capturedTiles"]),(1704,6816,552))
        self.assertEqual((result["controlNativeQuads"],result["controlNativeVertices"]),(24,96))
        self.assertEqual(result["fluidCompositions"],24)
        self.assertGreater(result["glassChangedPixels"],0)
        self.assertGreater(result["basePixelsPreserved"],0)
        self.assertFalse(result["completeR3MatrixQualified"])

    def reject(self,change):
        data=deepcopy(self.data)
        change(data)
        with self.assertRaises(ValueError): extra.validate(data,self.images)

    def test_independent_rotation_and_mask_arithmetic(self):
        self.assertEqual(extra._apply(extra._transform("UP","WEST",.001),[.25,1,.75]),[.75,1.001,.75])
        self.assertEqual(extra._apply(extra._transform("DOWN","EAST",.001),[.25,0,.75]),[.25,-.001,.25])
        self.assertEqual(extra._apply(extra._transform("NORTH","SOUTH",.001),[.25,.5,0]),[.25,.5,-.001])
        self.assertEqual(extra._uv([.25,0,.75],"DOWN",[0,0,0,1,.125,1]),[.25,.25])
        self.assertEqual(len(self.data["adjacency_rows"][63]["native_quads"]),2)
        self.assertEqual(self.data["adjacency_rows"][63]["source_faces"],["DOWN","UP"])

    def test_missing_duplicate_reordered_or_extra_cases_reject(self):
        self.reject(lambda data:data["adjacency_rows"].pop())
        self.reject(lambda data:data["adjacency_rows"][1].update(adjacent_cover_mask=0))
        self.reject(lambda data:data["digital_rows"].reverse())
        self.reject(lambda data:data["digital_rows"].append(deepcopy(data["digital_rows"][0])))

    def test_provenance_unresolved_policy_and_scope_reject(self):
        self.reject(lambda data:data.update(digital_operation_policy="PENDING_CCL_OPERATION_ID_REVIEW"))
        self.reject(lambda data:data["behavior_references"].update({"CoverBase.java:73-77":"0"*64}))
        self.reject(lambda data:data["limits"].clear())
        self.reject(lambda data:data.update(schema=True))
        self.reject(lambda data:data["sprites"][extra._DIGITAL].update(name="minecraft:blocks/dirt"))

    def test_source_bounds_winding_uv_and_native_packing_reject(self):
        self.reject(lambda data:data["adjacency_rows"][0]["native_quads"][0]["source_xyz"][0].__setitem__(0,.1))
        self.reject(lambda data:data["adjacency_rows"][0]["native_quads"][0]["source_xyz"].reverse())
        self.reject(lambda data:data["adjacency_rows"][0]["native_quads"][0]["source_uv"][0].__setitem__(1,0))
        for index in (0,3,4,6):
            with self.subTest(word=index):
                self.reject(lambda data,index=index:data["adjacency_rows"][0]["native_quads"][0]["words"].__setitem__(
                    index,data["adjacency_rows"][0]["native_quads"][0]["words"][index]^1))
        self.reject(lambda data:data["adjacency_rows"][0]["native_quads"][0].update(diffuse=False))

    def test_digitals_do_not_double_rotate_or_move_glass_inward(self):
        self.reject(lambda data:data["digital_rows"][6]["base_transform"].__setitem__(0,-1))
        self.reject(lambda data:data["digital_rows"][1].update(actual_glass_displacement=[0,.0015,0]))
        self.reject(lambda data:data["digital_rows"][1].update(glass_additional_local_offset=.003))
        self.reject(lambda data:data["digital_rows"][0].update(rotation_appended_to_source_ops=True))

    def test_native_emission_positions_uv_light_and_material_bound_reject(self):
        for index,value in ((0,word(2)),(3,-1),(4,word(.9)),(6,0x01000000)):
            with self.subTest(index=index):
                self.reject(lambda data,index=index,value=value:data["adjacency_rows"][0]["native_emitted_words"].__setitem__(index,value))
        self.reject(lambda data:data["adjacency_rows"][0].update(vertices=0))
        self.reject(lambda data:data["adjacency_rows"][0].update(restored=False))

    def test_native_tile_hash_counts_coordinates_and_fluid_control_reject(self):
        self.reject(lambda data:data["adjacency_rows"][0].update(pixel_sha256="0"*64))
        self.reject(lambda data:data["adjacency_rows"][0].update(foreground=1599))
        self.reject(lambda data:data["adjacency_rows"][0].update(tile=1))
        self.reject(lambda data:data["digital_rows"][1].update(base_only_restored=False))
        self.reject(lambda data:data["digital_rows"][1].update(base_only_tile=1))
        images=dict(self.images)
        images.pop(next(iter(extra.CAPTURES)))
        with self.assertRaises(ValueError): extra.validate(self.data,images)

    def test_numeric_booleans_nonfinite_and_extra_fields_reject(self):
        self.reject(lambda data:data["adjacency_rows"][0].update(adjacent_cover_mask=False))
        self.reject(lambda data:data["adjacency_rows"][0].update(thickness=float("nan")))
        self.reject(lambda data:data["adjacency_rows"][0].update(thickness=10**1000))
        self.reject(lambda data:data["digital_rows"][0].update(extra_pass=True))
        self.reject(lambda data:data["digital_rows"][0]["native_quads"][0].update(tint=True))

    def replace_tile(self, images, row, raw, prefix=""):
        path="screenshots/surfaces-"+row[prefix+"sheet"]+".png"
        source=images[path]
        tile=row[prefix+"tile"]
        columns=source.width//64
        rgba=bytearray(source.rgba)
        for line in range(64):
            start=((tile//columns*64+line)*source.width+tile%columns*64)*4
            rgba[start:start+256]=raw[line*256:(line+1)*256]
        images[path]=SimpleNamespace(width=source.width,height=source.height,rgba=bytes(rgba))
        row[prefix+"pixel_sha256"]=hashlib.sha256(raw).hexdigest()
        row[prefix+"foreground"]=sum(raw[index:index+4]!=bytes((31,43,59,255)) for index in range(0,len(raw),4))

    def raw_tile(self, images, row, prefix=""):
        image=images["screenshots/surfaces-"+row[prefix+"sheet"]+".png"]
        tile=row[prefix+"tile"]
        columns=image.width//64
        return bytearray(b"".join(image.rgba[((tile//columns*64+y)*image.width+tile%columns*64)*4:
                                            ((tile//columns*64+y)*image.width+tile%columns*64+64)*4]
                                 for y in range(64)))

    def test_rehashed_pixel_corruption_still_rejects(self):
        # Recompute valid native hashes: invariants must reject, independently of hashes.
        for case in ("axis_mask", "horizontal_spin", "alpha", "no_glass", "opaque_glass", "background_only"):
            with self.subTest(case=case):
                data,images=deepcopy(self.data),dict(self.images)
                if case=="axis_mask":
                    row=data["adjacency_rows"][1]
                    raw=self.raw_tile(images,row)
                    raw[(20*64+20)*4]^=1
                elif case=="horizontal_spin":
                    row=data["digital_rows"][54]
                    raw=self.raw_tile(images,row)
                    raw[(20*64+20)*4]^=1
                elif case=="alpha":
                    row=data["adjacency_rows"][0]
                    raw=self.raw_tile(images,row)
                    raw[(20*64+20)*4+3]=254
                else:
                    row=data["digital_rows"][1]
                    raw=self.raw_tile(images,row,"base_only_")
                    if case=="opaque_glass":
                        for y in range(12,52):
                            for x in range(12,52): raw[(y*64+x)*4:(y*64+x+1)*4]=bytes((170,221,238,255))
                    elif case=="background_only": raw[0:4]=bytes((1,2,3,255))
                self.replace_tile(images,row,raw)
                with self.assertRaises(ValueError): extra.validate(data,images)


if __name__=="__main__":
    unittest.main()
