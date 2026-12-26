"""Independent reconciliation for the separately registered composition scene.

These bounded supplied-input cases do not qualify owner migration, donor artwork,
general operation arbitration, real-world lighting or the complete R3 matrix.
"""
from __future__ import annotations

import hashlib
import importlib.util
import itertools
import math
from pathlib import Path
import struct
import sys

FACES = ("DOWN", "UP", "NORTH", "SOUTH", "WEST", "EAST")
UP_VALUES = ("NORTH", "EAST", "SOUTH", "WEST")
_AXIS = (1, 1, 2, 2, 0, 0)
_BOX = dict(zip(FACES, ("MIN_Y", "MAX_Y", "MIN_Z", "MAX_Z", "MIN_X", "MAX_X")))
_CHECKER = (0xffe02b41, 0xff36c977, 0xff385fe1, 0xfff0c331)
_HELPER = None


def _geometry():
    # Reuse only the accepted generic ITEM quad decoder, canonical cuboid UVs,
    # and native host-state schema; no prior group's acceptance is inherited.
    global _HELPER
    if _HELPER is None:
        spec = importlib.util.spec_from_file_location("orthlib_composition_geometry", Path(__file__).with_name("geometry.py"))
        if spec is None or spec.loader is None:
            raise ValueError("Composition numeric helper is unavailable")
        module = importlib.util.module_from_spec(spec)
        sys.modules[spec.name] = module
        spec.loader.exec_module(module)
        _HELPER = module
    return _HELPER


def _require(condition, label):
    if not condition:
        raise ValueError("Composition evidence: " + label)


def _fields(value, fields, label):
    _require(type(value) is dict and set(value) == set(fields), label + " field inventory differs")
    return value


def _rows(value, count, label):
    _require(type(value) is list and len(value) == count, label + " length differs")
    return value


def _integer(value, label, low=-(2**31), high=2**31-1):
    _require(type(value) is int and low <= value <= high, label + " is not a bounded integer")
    return value


def _number(value, label, low=-4096, high=4096):
    _require(type(value) in (int, float) and low <= value <= high and math.isfinite(value), label + " is not finite/bounded")
    return float(value)


def _near(actual, expected, label, tolerance=1e-12):
    if type(expected) in (tuple, list):
        for observed, wanted in zip(_rows(actual, len(expected), label), expected):
            _near(observed, wanted, label, tolerance)
    else:
        _require(abs(_number(actual, label)-expected) <= tolerance, label + " differs from independent arithmetic")


def _signed(value):
    return value if value < 2**31 else value - 2**32


def _normal(face):
    index = FACES.index(face)
    result = [0, 0, 0]
    result[_AXIS[index]] = -1 if index % 2 == 0 else 1
    return result


def _cross(first, second):
    return [first[1]*second[2]-first[2]*second[1], first[2]*second[0]-first[0]*second[2],
            first[0]*second[1]-first[1]*second[0]]


def _rotate(point, axis, quarter):
    # Rodrigues at exact quarter-turns, independent of producer affine tables.
    cosine = (1, 0, -1, 0)[quarter % 4]
    sine = (0, 1, 0, -1)[quarter % 4]
    projection = sum(a*b for a, b in zip(point, axis))
    tangent = _cross(axis, point)
    return [cosine*value+sine*tangent[index]+(1-cosine)*axis[index]*projection for index, value in enumerate(point)]


def _aligned_quarter(side, front):
    axis = _AXIS[FACES.index(side)]
    if _AXIS[FACES.index(front)] == axis:
        return 0
    # The face's canonical tangent must point toward its declared front (or
    # opposite front for the two reversed tangent bases). This determines the
    # rotation without reproducing the source's side/front branch table.
    tangent = [1, 0, 0] if axis == 2 else [0, 0, 1]
    direction = -1 if side in ("SOUTH", "WEST") else 1
    target = [direction*value for value in _normal(front)]
    rotation_axis = [int(index == axis) for index in range(3)]
    return next(quarter for quarter in (0, 1, 2, -1) if _rotate(tangent, rotation_axis, quarter) == target)


def _aligned_point(side, front, point):
    axis = _AXIS[FACES.index(side)]
    rotated = _rotate([value-.5 for value in point], [int(index == axis) for index in range(3)], _aligned_quarter(side, front))
    return [value+.5+.0005*normal for value, normal in zip(rotated, _normal(side))]


def _extended_point(front, up, enabled, point):
    if not enabled:
        return list(point)
    quarter = {"NORTH": 0, "EAST": -1, "SOUTH": 2, "WEST": 1}[up]
    rotated = _rotate([value-.5 for value in point], _normal(front), quarter)
    if front == "DOWN" and up in ("NORTH", "SOUTH"):
        rotated = _rotate(rotated, (0, 1, 0), 2)
    return [value+.5 for value in rotated]


def _turbine_point(side, point):
    axis = _AXIS[FACES.index(side)]
    normal = _normal(side)
    return [value+.01*normal[index] if index == axis else 3*value-1 for index, value in enumerate(point)]


def _tank_bounds(gas, fraction):
    low, high = [17/256, 33/256, 17/256], [239/256]*3
    if gas:
        low[1] = max(223-190*fraction, 32)/256
    else:
        high[1] = min(190*fraction+33, 224)/256
    return low, high


def _shell_bounds(side):
    axis = _AXIS[FACES.index(side)]
    low, high = [0., 0., 0.], [1., 1., 1.]
    if FACES.index(side) % 2:
        low[axis] = .875
    else:
        high[axis] = .125
    return low, high


def _vertices(face, low=(0, 0, 0), high=(1, 1, 1), transform=None, mirror=True):
    result = _geometry()._rectangle(face, low, high, mirror_down=mirror)
    return [list((transform(vertex[:3]) if transform else vertex[:3]))+list(vertex[3:]) for vertex in result]


def _screen_point(side, horizontal, vertical):
    # Named camera inverse at the unit boundary; image coordinates are top-left.
    return {"DOWN": (horizontal, 0, 1-vertical), "UP": (horizontal, 1, vertical),
            "NORTH": (1-horizontal, 1-vertical, 0), "SOUTH": (horizontal, 1-vertical, 1),
            "WEST": (0, 1-vertical, horizontal), "EAST": (1, 1-vertical, 1-horizontal)}[side]


def _source_uv(face, point):
    x, y, z = point
    # U runs as the game's default face UVs do, left to right from outside: 1 - x on NORTH, 1 - z on EAST.
    return ((x, 1-z) if face == "DOWN" else (x, z) if face == "UP" else (z, 1-y) if face == "WEST"
            else (1-z, 1-y) if face == "EAST" else (1-x, 1-y) if face == "NORTH" else (x, 1-y))


def _aligned_uv(side, front, horizontal, vertical):
    point = _screen_point(side, horizontal, vertical)
    axis = _AXIS[FACES.index(side)]
    source = _rotate([value-.5 for value in point], [int(index == axis) for index in range(3)], -_aligned_quarter(side, front))
    return _source_uv(side, [value+.5 for value in source])


def _extended_uv(front, up, enabled, horizontal, vertical):
    point = [value-.5 for value in _screen_point(front, horizontal, vertical)]
    if enabled:
        if front == "DOWN" and up in ("NORTH", "SOUTH"):
            point = _rotate(point, (0, 1, 0), 2)
        point = _rotate(point, _normal(front), -{"NORTH": 0, "EAST": -1, "SOUTH": 2, "WEST": 1}[up])
    return _source_uv(front, [value+.5 for value in point])


def _quad_definition(row, expected, label):
    face, vertices, material = expected
    _fields(row, ("material", "lightFace", "vertices", "normal"), label)
    _require(_integer(row["material"], label+" material", 0) == material and row["lightFace"] == _BOX[face], label+" material/face differs")
    _near(row["normal"], _normal(face), label+" outward normal")
    observed = _rows(row["vertices"], 4, label+" vertices")
    available = list(vertices)
    for vertex in observed:
        _rows(vertex, 5, label+" vertex")
        coordinates = [_number(value, label+" source component") for value in vertex]
        matches = [index for index, wanted in enumerate(available) if all(abs(first-second) <= 1e-12 for first, second in zip(coordinates, wanted))]
        _require(len(matches) == 1, label+" source corner or attached UV differs")
        available.pop(matches[0])
    for index in range(4):
        a, b, c = (observed[(index+shift)%4][:3] for shift in range(3))
        crossed = _cross([y-x for x, y in zip(a, b)], [y-x for x, y in zip(b, c)])
        _require(sum(first*second for first, second in zip(crossed, _normal(face))) > 0, label+" source winding differs")


def _item_quad(row, expected, material, sprites, label):
    face, vertices, _ = expected
    _fields(row, ("face", "words", "tint", "diffuse", "sprite", "spriteBounds"), label)
    _require(row["face"] == face and row["sprite"] == material["sprite"] and row["diffuse"] is False
             and _integer(row["tint"], label+" tint", -1, -1) == -1, label+" native metadata differs")
    sprite = _geometry()._sprite(row["spriteBounds"])
    _require(row["sprite"] not in sprites or sprites[row["sprite"]] == sprite, label+" borrowed atlas identity changed")
    sprites[row["sprite"]] = sprite
    return _geometry()._packed_quad({"face": face, "words": row["words"]}, vertices, _normal(face), sprite, _geometry()._color_word(material["argb"]), label)


def _same(actual, expected, label):
    if type(expected) is dict:
        _fields(actual, expected, label)
        for key, value in expected.items():
            _same(actual[key], value, label+"."+key)
    elif type(expected) in (list, tuple):
        for found, wanted in zip(_rows(actual, len(expected), label), expected):
            _same(found, wanted, label)
    elif type(expected) is float:
        _near(actual, expected, label)
    else:
        _require(type(actual) is type(expected) and actual == expected, label+" differs")


def _material(sprite, argb):
    return {"sprite": sprite, "argb": _signed(argb), "tint": -1, "diffuse": False}


def _pass(name, sprite, argb, quads, fullbright=False):
    return {"name": name, "fullbright": fullbright, "materials": [_material(sprite, argb)],
            "quads": [(face, vertices, 0) for face, vertices in quads]}


def _coefficients(transform):
    origin = transform((0, 0, 0))
    basis = [transform([int(axis == index) for axis in range(3)]) for index in range(3)]
    return [float(value) for row in range(3) for value in [*(point[row]-origin[row] for point in basis), origin[row]]]


def _multiply(first, second):
    return sum(((first >> shift & 255)*(second >> shift & 255)//255) << shift for shift in (0, 8, 16, 24))


def _request(name, face, low, high, sprite, argb, operation, fullbright=False, transform=None):
    return {"name": name, "face": face, "low": low, "high": high, "sprite": "minecraft:blocks/"+sprite,
            "argb": argb, "operation": operation, "fullbright": fullbright, "transform": transform or list}


def _composed(identifier, family, inputs, requests, layer="CUTOUT_MIPPED", mask=63):
    observed, passes = [], []
    for request in requests:
        face = request["face"]
        index, axis = FACES.index(face), _AXIS[FACES.index(face)]
        inset = request["low"][axis] > 0 if index % 2 == 0 else request["high"][axis] < 1
        admitted = layer == "UNBOUND" or (layer == "CUTOUT_MIPPED" and (bool(mask & (1 << index)) or inset))
        observed.append({"name": request["name"], "face": face, "bounds": [float(v) for v in (*request["low"], *request["high"])],
                         "transform": _coefficients(request["transform"]), "sprite": request["sprite"], "argb": request["argb"],
                         "operation": request["operation"], "fullbright": request["fullbright"], "diffuse": False, "admitted": admitted})
        if admitted:
            vertices = _vertices(face, request["low"], request["high"], request["transform"])
            passes.append(_pass(request["name"], request["sprite"], request["argb"], [(face, vertices)], request["fullbright"]))
    inputs.update(requestedLayer="CUTOUT_MIPPED", currentLayer=layer, sideMask=mask, requestCount=len(requests),
                  admittedRequestCount=len(passes), requests=observed, admissionBounds="original_untransformed_request_bounds")
    return {"id": identifier, "family": family, "inputs": inputs, "passes": passes}


def _expected_turbine(identifier, side, base, rotor, active, color, source=0xffffffff, paint=0x803c7bc5,
                      control="matrix", next_case="", layer="CUTOUT_MIPPED", mask=63):
    rotor_rgb = (0xb257d9, 0xffffff)[color]
    selected = paint if rotor_rgb == 0xffffff else 0xff000000 | rotor_rgb
    operation = "source_times_opaque_rotor" if control == "color" else "selected_multiplier"
    transform = lambda point: _turbine_point(side, point)
    requests = []
    for name, enabled, sprite, argb, op, light in (
            ("ring", base, "iron_block", _multiply(source, paint), "inherit", True),
            ("background", base, "stone", 0xffffffff, "replace_white", True),
            ("rotor", rotor, "gold_block" if active else "diamond_block", _multiply(source, selected), operation, False)):
        if enabled:
            requests.append(_request(name, side, (0., 0., 0.), (1., 1., 1.), sprite, argb, op, light, transform))
    inputs = {"control": control, "side": side, "hasBase": base, "hasRotor": rotor, "active": active, "colorIndex": color,
              "rotorRgb": rotor_rgb, "sourceArgb": source, "incomingPaintArgb": paint, "selectedRotorMultiplierArgb": selected,
              "colorPolicy": "supplied_raw_vertex_color_product_floor_255" if control == "color" else "selected_colored_or_white_multiplier_slot",
              "nextDifferentCaseId": next_case, "transform": _coefficients(transform),
              "sourceAnchor": "LargeTurbineRenderer.renderSided:53-82; S01916-S01953"}
    return _composed(identifier, "turbine", inputs, requests, layer, mask)


def _expected_fluid(identifier, front, gas, fill, enabled=True, stack=True, fluid=True, layer="CUTOUT_MIPPED", mask=63, control="matrix"):
    argb = 0x884fd28a if gas else 0xcc247db3
    requests = []
    if enabled and stack and fluid and fill != 0:
        low, high = _tank_bounds(gas, fill)
        for name, face in (("fluid_front", front), ("fluid_surface", "DOWN" if gas else "UP")):
            requests.append(_request(name, face, low, high, "wool_colored_lime" if gas else "wool_colored_light_blue", argb, "fluid_argb"))
    inputs = {"control": control, "front": front, "gas": gas, "fill": float(fill), "enabled": enabled, "stackPresent": stack,
              "fluidPresent": fluid, "fluidArgb": argb, "brightnessPolicy": "supplied_dark_finite_view; no fluid or world provider lookup",
              "sourceAnchor": "QuantumStorageRenderer.renderTankFluid:145-186; S01969-S01999"}
    return _composed(identifier, "quantum_fluid", inputs, requests, layer, mask)


def _expected_shell(identifier, front, layer="CUTOUT_MIPPED", mask=63, control="matrix"):
    requests = [_request("glass", front, (1/16,)*3, (15/16,)*3, "glass", 0x803c7bc5, "inherit")]
    for side in FACES:
        if side == front:
            continue
        low, high = _shell_bounds(side)
        for name, face in (("outer", side), ("inner", FACES[FACES.index(side)^1])):
            requests.append(_request("shell_"+side.lower()+"_"+name, face, low, high, "quartz_block_side", 0x803c7bc5, "inherit"))
    if front not in ("DOWN", "UP"):
        # A counter-clockwise turn around +Y selects the left slab. Derive its
        # direction geometrically instead of repeating the producer's switch.
        left_normal = _rotate(_normal(front), (0, 1, 0), 1)
        left = next(face for face in FACES if _normal(face) == left_normal)
        for side in ("DOWN", "UP", left, FACES[FACES.index(left)^1]):
            low, high = _shell_bounds(side)
            requests.append(_request("rim_"+side.lower(), front, low, high, "quartz_block_side", 0x803c7bc5, "inherit"))
    inputs = {"control": control, "front": front, "incomingPaintArgb": 0x803c7bc5,
              "sourceAnchor": "QuantumStorageRenderer.renderMachine:73-114; supplied shell/glass catalog"}
    return _composed(identifier, "quantum_shell", inputs, requests, layer, mask)


def _scaled_cases():
    cases = []
    for side, base, rotor, active, color in itertools.product(FACES, range(2), range(2), range(2), range(2)):
        identifier = f"turbine_{side.lower()}_b{base}_r{rotor}_a{active}_c{color}"
        cases.append(_expected_turbine(identifier, side, bool(base), bool(rotor), bool(active), color))
    for alpha, color in itertools.product((0, 128, 255), range(2)):
        identifier = f"turbine_color_alpha{alpha}_c{color}"
        next_case = f"turbine_color_alpha{alpha}_c1" if color == 0 else ""
        cases.append(_expected_turbine(identifier, "NORTH", True, True, False, color, alpha << 24 | 0x3c7bc5,
                                       0xffffffff, "color", next_case))
    for front, gas, (name, fill) in itertools.product(FACES, (False, True), (("empty", 0.), ("half", .5), ("full", 1.), ("over", 2.))):
        cases.append(_expected_fluid(f"quantum_fluid_{front.lower()}_{'gas' if gas else 'liquid'}_{name}", front, gas, fill))
    for front in FACES:
        cases.append(_expected_shell("quantum_shell_"+front.lower(), front))
    for control, fill, enabled, stack, fluid in (("config_off", .5, False, True, True), ("stack_absent", .5, True, False, True),
                                                 ("amount_zero", 0., True, True, True), ("fluid_absent", .5, True, True, False)):
        cases.append(_expected_fluid("quantum_guard_"+control, "NORTH", False, fill, enabled, stack, fluid, control=control))
    for side in FACES:
        cases.append(_expected_turbine("turbine_admission_"+side.lower()+"_mask0", side, True, True, False, 0, mask=0, control="mask0"))
    for label, layer in (("mismatch", "SOLID"), ("unbound", "UNBOUND")):
        cases.append(_expected_turbine("turbine_admission_north_"+label, "NORTH", True, True, False, 0, mask=0, control=label, layer=layer))
    for gas, (label, layer) in itertools.product((False, True), (("mask0", "CUTOUT_MIPPED"), ("mismatch", "SOLID"), ("unbound", "UNBOUND"))):
        cases.append(_expected_fluid(f"quantum_fluid_admission_{'gas' if gas else 'liquid'}_{label}", "NORTH", gas, .5, mask=0, layer=layer, control=label))
    for front, control in itertools.product(FACES, ("mask0", "frontbit")):
        cases.append(_expected_shell("quantum_shell_admission_"+front.lower()+"_"+control, front,
                                     mask=0 if control == "mask0" else 1 << FACES.index(front), control=control))
    for front, (label, layer) in itertools.product(("NORTH", "UP"), (("mismatch", "SOLID"), ("unbound", "UNBOUND"))):
        cases.append(_expected_shell("quantum_shell_admission_"+front.lower()+"_"+label, front, layer, 0, label))
    _require(len(cases) == len({case["id"] for case in cases}) == 190, "internal scaled case inventory differs")
    return cases


def _validate_case(row, expected, sprites, identities):
    label = expected["id"]
    _fields(row, ("id", "family", "inputs", "passes", "vertices", "combinedWords", "bufferReset", "bufferVerticesAfterReset",
                   "scope", "ownerThreadId", "atlasIdentity", "plansCreated", "plansRetired", "borrowedAtlasTexture", "borrowedAtlasAlive"), label)
    for key in ("id", "family", "inputs"):
        _same(row[key], expected[key], label+" "+key)
    _require(row["scope"] == "finite-native-dark-view-ordered-appends" and row["bufferReset"] is True
             and _integer(row["bufferVerticesAfterReset"], label+" reset count", 0, 0) == 0,
             label+" native buffer scope or cleanup differs")
    owner = _integer(row["ownerThreadId"], label+" owner thread", 1, 2**63-1)
    atlas = _integer(row["atlasIdentity"], label+" atlas identity")
    texture = _integer(row["borrowedAtlasTexture"], label+" borrowed texture", 1)
    _require(atlas != 0 and row["borrowedAtlasAlive"] is True, label+" borrowed atlas was lost")
    identity = (owner, atlas, texture)
    _require(not identities or identity in identities, label+" owner or atlas changed within the finite phase")
    identities.add(identity)
    combined, vertices = [], 0
    for item, wanted in zip(_rows(row["passes"], len(expected["passes"]), label+" passes"), expected["passes"]):
        title = label+":"+wanted["name"]
        _fields(item, ("name", "fullbright", "itemWordsBefore", "startVertex", "endVertex", "itemQuads", "blockWords", "definition",
                       "borrowedUnchanged", "usableAfterClose", "generalAfterClose", "faceBucketsAfterClose", "itemWordsAfterRetire"), title)
        _require(item["name"] == wanted["name"] and item["fullbright"] is wanted["fullbright"], title+" draw order or light selection differs")
        definition = _fields(item["definition"], ("materials", "quads"), title+" definition")
        _same(definition["materials"], wanted["materials"], title+" material inventory")
        quads = wanted["quads"]
        source = _rows(definition["quads"], len(quads), title+" source quads")
        packed = _rows(item["itemQuads"], len(quads), title+" ITEM quads")
        before = _rows(item["itemWordsBefore"], len(quads), title+" before arrays")
        retired = _rows(item["itemWordsAfterRetire"], len(quads), title+" retired arrays")
        expected_block = []
        for index, quad in enumerate(quads):
            _quad_definition(source[index], quad, title+" source "+str(index))
            words = _item_quad(packed[index], quad, wanted["materials"][quad[2]], sprites, title+" ITEM "+str(index))
            for snapshot, moment in ((before[index], "before"), (retired[index], "after retirement")):
                for word in _rows(snapshot, 28, title+" "+moment):
                    _integer(word, title+" immutable word")
                _require(snapshot == words, title+" borrowed input changed "+moment)
            expected_block.extend((0x00f000f0 if wanted["fullbright"] else 0) if offset % 7 == 6 else word
                                  for offset, word in enumerate(words))
        _same(item["blockWords"], expected_block, title+" native ordered BLOCK output")
        _require(_integer(item["startVertex"], title+" start", 0) == vertices, title+" pass overwrote or skipped prior native vertices")
        vertices += 4*len(quads)
        _require(_integer(item["endVertex"], title+" end", 0) == vertices, title+" pass endpoint differs")
        _require(item["borrowedUnchanged"] is True and item["usableAfterClose"] is False
                 and _integer(item["generalAfterClose"], title+" retired general", 0, 0) == 0,
                 title+" native plan retirement failed")
        _same(item["faceBucketsAfterClose"], [0]*6, title+" retired face buckets")
        combined.extend(expected_block)
    _require(_integer(row["vertices"], label+" aggregate vertices", 0) == vertices, label+" combined native vertex count differs")
    _same(row["combinedWords"], combined, label+" combined native words")
    for key in ("plansCreated", "plansRetired"):
        _require(_integer(row[key], label+" "+key, 0) == len(expected["passes"]), label+" plan count differs")
    return {"vertices": vertices, "plans": len(expected["passes"])}


def _basic_cases():
    stone = 'minecraft:blocks/stone'
    result = {name: [] for name in ('aligned', 'multiblock', 'miner', 'block_checker', 'color_operations')}
    def add(group, identifier, family, inputs, passes):
        result[group].append(dict(id=identifier, family=family, inputs=inputs, passes=passes))
    for side, front in itertools.product(FACES, FACES):
        transform = lambda point: _aligned_point(side, front, point)
        add('aligned', f'aligned_s{FACES.index(side)}_f{FACES.index(front)}', 'aligned',
            dict(side=side, front=front, axis=_AXIS[FACES.index(side)], quarter=_aligned_quarter(side,front),
                 transform=_coefficients(transform), mirrorDownV=True),
            [_pass('aligned_overlay',stone,0xffffffff,[(side,_vertices(side,transform=transform))])])
    for front, up, enabled in itertools.product(FACES, UP_VALUES, (False,True)):
        transform = lambda point: _extended_point(front,up,enabled,point)
        shifted = lambda point: transform([v+.001*n for v,n in zip(point,_normal(front))])
        add('multiblock',f'multiblock_f{FACES.index(front)}_u{UP_VALUES.index(up)}_e{int(enabled)}','multiblock',
            dict(front=front,up=up,extended=enabled,downZHalfTurn=enabled and front=='DOWN' and up in ('NORTH','SOUTH'),
                 transform=_coefficients(transform),basePaintArgb=_signed(0xff719bcb),passOrder=['base','later_overlay']),
            [_pass('base',stone,0xff719bcb,[(face,_vertices(face)) for face in FACES]),
             _pass('later_overlay',stone,0xffffffff,[(front,_vertices(front,transform=shifted))])])
    for origin_index, origin in enumerate(((0.,0.,0.),(-2.25,3.5,1.75))):
        for length in (0,1,3):
            translate = lambda point: [v+o for v,o in zip(point,origin)]
            passes = [_pass('inlet',stone,0xffffffff,[('DOWN',_vertices('DOWN',transform=translate))])]
            for segment in range(1,length+1):
                shift = lambda point: [point[0]+origin[0],point[1]+origin[1]-segment,point[2]+origin[2]]
                passes.append(_pass('segment_'+str(segment),stone,0xff81b7d9,
                    [(face,_vertices(face,(.25,0,.25),(.75,1,.75),shift)) for face in FACES]))
            add('miner',f'miner_o{origin_index}_n{length}','miner',dict(length=length,origin=list(origin),
                terminalTranslation=[origin[0],origin[1]-length,origin[2]],segmentBounds=[.25,0,.25,.75,1,.75]),passes)
    for shape, (low,high) in enumerate((((0.,0.,0.),(1.,1.,1.)),((.125,.1875,.0625),(.875,.8125,.6875)))):
        for face in FACES:
            add('block_checker',f'block_checker_b{shape}_s{FACES.index(face)}','block_checker',
                dict(shape='unit' if shape==0 else 'nonunit',side=face,mirrorDownV=True,bounds=[*low,*high]),
                [_pass('checker',stone,0xffffffff,[(face,_vertices(face,low,high))])])
    for operation, alpha, rgb in itertools.product(('replace','multiply'),(0,128,255),(0xb36ad5,0x55d18b)):
        modifier = alpha << 24 | rgb
        color = modifier if operation=='replace' else _multiply(0x31c75b9d,modifier)
        add('color_operations','color_operation_'+str(len(result['color_operations'])),'color_operation',
            dict(operation=operation,sourceArgb=0x31c75b9d,modifierArgb=_signed(modifier),resultArgb=_signed(color),
                 rounding='unsigned-channel-product-floor-div255'),
            [_pass('operation',stone,color,[('SOUTH',_vertices('SOUTH'))]),
             _pass('unrelated_white',stone,0xffffffff,[('SOUTH',_vertices('SOUTH',transform=lambda p:[p[0]+2,p[1],p[2]]))])])
    return result


def families():
    result = _basic_cases()
    scaled = _scaled_cases()
    result.update({'scaled_'+str(part):scaled[part*48:(part+1)*48] for part in range(4)})
    return result


def metadata():
    captures = {'screenshots/composition-'+name+'.png':[columns*128,rows*128] for name,columns,rows in
                (('aligned',6,6),('multiblock',8,6),('block_checker',6,2),('color_operations',2,12))}
    captures['screenshots/main-menu.png']=[960,540]
    groups=families()
    return dict(cases=[case['id'] for rows in groups.values() for case in rows],screenshots=list(captures),
                captureShapes=captures,artifacts=['data/composition-'+name+'.json' for name in (*groups,'pixels')])


def _pixel_color(case, column, x, y):
    horizontal=(x+.5)/128*1.2-.1
    vertical=(y+.5)/128*1.2-.1
    color_case=case['family']=='color_operation'
    face=case['inputs'].get('side',case['inputs'].get('front','SOUTH'))
    low,high=(case['inputs']['bounds'][:3],case['inputs']['bounds'][3:]) if case['family']=='block_checker' else ((0.,)*3,(1.,)*3)
    point=_screen_point(face,horizontal,vertical)
    free=[axis for axis in range(3) if axis!=_AXIS[FACES.index(face)]]
    if any(min(abs(point[axis]-low[axis]),abs(point[axis]-high[axis]))<.01 for axis in free): return None
    if any(not low[axis]<point[axis]<high[axis] for axis in free): return (0,0,0,0 if color_case else 255)
    if color_case:
        argb=case['passes'][column]['materials'][0]['argb']
        return (argb>>16&255,argb>>8&255,argb&255,argb>>24&255)
    if case['family']=='aligned': uv=_aligned_uv(face,case['inputs']['front'],horizontal,vertical)
    elif case['family']=='multiblock': uv=_extended_uv(face,case['inputs']['up'],case['inputs']['extended'],horizontal,vertical)
    else:
        uv=_source_uv(face,point)
        if face=='DOWN': uv=(point[0],low[2]+high[2]-point[2])
    if any(abs(value*16-round(value*16))<.03 for value in uv): return None
    tx,ty=(max(0,min(15,math.floor(value*16))) for value in uv)
    argb=0xffffffff if tx in (0,15) or ty in (0,15) else _CHECKER[int(tx>=8)+2*int(ty>=8)]
    return (argb>>16&255,argb>>8&255,argb&255,255)


def _pixel_cell(cell, expected, pass_index, image, column, row, color_column=0):
    label=expected['id']+' pixel pass '+str(pass_index)
    _fields(cell,('itemQuads','blockWords','vertices','bufferVerticesAfterReset','id','column','row','selectedPass','cameraFace'),label)
    face=expected['inputs'].get('side',expected['inputs'].get('front','SOUTH'))
    for key,wanted in (('id',expected['id']),('column',column),('row',row),('selectedPass',pass_index),('cameraFace',face),('bufferVerticesAfterReset',0)):
        _same(cell[key],wanted,label+' '+key)
    source=expected['passes'][pass_index]
    quads=_rows(cell['itemQuads'],len(source['quads']),label+' native quads')
    combined=[]
    for quad,wanted in zip(quads,source['quads'],strict=True):
        material={**source['materials'][wanted[2]],'sprite':'orthlib_coverage_probe:composition_checker'}
        words=_item_quad(quad,wanted,material,{},label)
        _near(quad['spriteBounds'],[0,1,0,1],label+' checker sprite',0)
        combined.extend(0 if index%7==6 else value for index,value in enumerate(words))
    _same(cell['blockWords'],combined,label+' BLOCK emission')
    _same(cell['vertices'],len(quads)*4,label+' vertex count')
    count=edges=maximum=0
    for y in range(128):
        for x in range(128):
            wanted=_pixel_color(expected,color_column,x,y)
            if wanted is None: continue
            offset=((row*128+y)*image.width+column*128+x)*4
            found=image.rgba[offset:offset+4]
            error=max(abs(a-b) for a,b in zip(found,wanted,strict=True))
            _require(error<=1,label+' RGBA differs at '+str((x,y,tuple(found),wanted)))
            count+=1; maximum=max(maximum,error)
            if wanted==(255,255,255,255): edges+=1
    _require(count>=10000,label+' pixel coverage incomplete')
    if expected['family'] in ('aligned','multiblock') or (expected['family']=='block_checker' and expected['inputs']['shape']=='unit'):
        _require(edges>100,label+' edge-marker pixel coverage missing')
    return count,maximum


def _validate_pixels(data,images,groups):
    _fields(data,('schema','tileSize','checkerColors','grids','state','ownedResources','scope'),'composition pixels')
    for key,wanted in (('schema',1),('tileSize',128),('checkerColors',[_signed(color) for color in _CHECKER]),
                       ('scope','Finite native BLOCK output; aligned/multiblock sheets display the selected overlay pass only; color sheets retain unassociated RGBA')):
        _same(data[key],wanted,'composition pixels '+key)
    grids=_fields(data['grids'],('aligned','multiblock','block_checker','color_operations'),'pixel grids')
    cells=pixels=maximum=0
    for name,columns,rows,pass_index in (('aligned',6,6,0),('multiblock',8,6,1),('block_checker',6,2,0),('color_operations',2,12,0)):
        grid=_fields(grids[name],('columns','rows','cells','backgroundArgb','spriteBounds'),'composition grid')
        for key,wanted in (('columns',columns),('rows',rows),('backgroundArgb',0 if name=='color_operations' else _signed(0xff000000)),('spriteBounds',[0,1,0,1])):
            _same(grid[key],wanted,name+' '+key)
        image=images['screenshots/composition-'+name+'.png']
        for index,cell in enumerate(_rows(grid['cells'],columns*rows,name+' cells')):
            x,y=index%columns,index//columns
            case=groups[name][y if name=='color_operations' else index]
            count,error=_pixel_cell(cell,case,x if name=='color_operations' else pass_index,image,x,y,x)
            cells+=1; pixels+=count; maximum=max(maximum,error)
    state=_fields(data['state'],('before','after','arrayBefore','arrayAfter','frontBefore','frontAfter','attributesBefore','attributesAfter','clientsBefore','clientsAfter'),'composition pixel state')
    _same(_geometry()._pixels_state_snapshot(state['before'],'composition before'),_geometry()._pixels_state_snapshot(state['after'],'composition after'),'composition host restoration')
    for key in ('array','front','attributes','clients'):
        _integer(state[key+'Before'],key+' before',0); _integer(state[key+'After'],key+' after',0)
        _same(state[key+'Before'],state[key+'After'],key+' restoration')
    owned=_fields(data['ownedResources'],('textures','framebuffer','depth','liveTextures','liveFramebuffer','liveDepth'),'composition owned resources')
    for value in _rows(owned['textures'],3,'owned textures'): _integer(value,'texture id',1)
    _require(len(set(owned['textures']))==3,'owned texture identities alias')
    for key in ('framebuffer','depth'): _integer(owned[key],key+' id',1)
    for key,wanted in (('liveTextures',[False]*3),('liveFramebuffer',False),('liveDepth',False)): _same(owned[key],wanted,'composition cleanup '+key)
    return dict(cells=cells,checkedPixels=pixels,maximumChannelError=maximum,textureParityQualified=False)


def validate(profile, scenario, artifacts, images):
    meta=metadata()
    for key,value in meta.items(): _same(profile.get(key),value,'composition profile '+key)
    _fields(artifacts,meta['artifacts'],'composition data inventory')
    _fields(images,meta['screenshots'],'composition capture inventory')
    for path,shape in meta['captureShapes'].items(): _same([images[path].width,images[path].height],shape,'composition image shape')
    sprites,identities={},set()
    totals={'vertices':0,'plans':0}
    groups=families()
    for name,expected in groups.items():
        artifact=_fields(artifacts['data/composition-'+name+'.json'],('schema','cases'),'composition family')
        _same(artifact['schema'],1,'composition schema')
        for row,wanted in zip(_rows(artifact['cases'],len(expected),name),expected,strict=True):
            found=_validate_case(row,wanted,sprites,identities)
            for key in totals: totals[key]+=found[key]
    _require(len(identities)==1,'composition owner/atlas identity')
    owner=next(iter(identities))[0]
    pixels=_validate_pixels(artifacts['data/composition-pixels.json'],images,groups)
    for key,value in (('compositionCases',304),('compositionPasses',totals['plans']),('compositionVertices',totals['vertices']),('compositionOwner',owner)):
        _same(scenario.get(key),value,'composition observation '+key)
    return dict(cases=meta['cases'],clientThreadId=owner,nativeCompositionCases=304,nativePasses=totals['plans'],
                nativeVertices=totals['vertices'],pixelOracle=pixels,realWorldLightingQualified=False,
                ownerStatePolicyQualified=False,completeR3MatrixQualified=False)
