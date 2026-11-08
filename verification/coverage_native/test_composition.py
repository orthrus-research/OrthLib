"""Independent arithmetic and adversarial synthetic composition evidence tests."""
from copy import deepcopy
import importlib.util
from pathlib import Path
import struct
from types import SimpleNamespace
import unittest

SPEC = importlib.util.spec_from_file_location("coverage_composition_test", Path(__file__).with_name("composition.py"))
composition = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(composition)

GSPEC = importlib.util.spec_from_file_location('composition_test_geometry', Path(__file__).with_name('test_geometry.py'))
geometry_test = importlib.util.module_from_spec(GSPEC)
GSPEC.loader.exec_module(geometry_test)


def pixel_fixture(case):
    material=case['passes'][0]['materials'][0]
    face,vertices,_=case['passes'][0]['quads'][0]
    quad=geometry_test.packed_quad(vertices,composition._normal(face),(0,1,0,1),composition._geometry()._color_word(material['argb']))
    quad.update(tint=-1,diffuse=False,sprite='orthlib_coverage_probe:composition_checker',spriteBounds=[0,1,0,1])
    raw=quad['words']
    cell=dict(itemQuads=[quad],blockWords=[0 if i%7==6 else v for i,v in enumerate(raw)],vertices=4,
        bufferVerticesAfterReset=0,id=case['id'],column=0,row=0,selectedPass=0,cameraFace=face)
    pixels=bytes(value for y in range(128) for x in range(128)
                 for value in (composition._pixel_color(case,0,x,y) or (0,0,0,255)))
    return cell,SimpleNamespace(width=128,height=128,rgba=pixels)


class CompositionArithmeticTest(unittest.TestCase):
    def test_exact_full_family_inventory_and_float_coefficients(self):
        groups=composition.families()
        self.assertEqual([36,48,6,12,12,48,48,48,46],[len(v) for v in groups.values()])
        ids=[r['id'] for rows in groups.values() for r in rows]
        self.assertEqual(304,len(set(ids)))
        self.assertEqual([1.,0.,0.,0.,0.,1.,0.,0.,0.,0.,1.,0.],composition._coefficients(list))
        self.assertTrue(all(type(v) is float for v in composition._coefficients(list)))

    def test_nonwhite_native_color_uses_packed_abgr(self):
        case=composition._basic_cases()['color_operations'][0]
        cell,image=pixel_fixture(case)
        count,error=composition._pixel_cell(cell,case,0,image,0,0)
        self.assertGreater(count,10000); self.assertEqual(0,error)
        cell['itemQuads'][0]['words'][3]=case['passes'][0]['materials'][0]['argb']
        with self.assertRaises(ValueError): composition._pixel_cell(cell,case,0,image,0,0)

    def test_asymmetric_uv_words_pixels_and_cleanup_reject_independently(self):
        case=composition._basic_cases()['aligned'][0]
        good,image=pixel_fixture(case)
        self.assertGreater(composition._pixel_cell(good,case,0,image,0,0)[0],10000)
        for change in ('uv','light','count','reset','pixel'):
            cell=deepcopy(good); observed=SimpleNamespace(**vars(image))
            if change=='uv': cell['itemQuads'][0]['words'][4]=struct.unpack('<i',struct.pack('<f',.4))[0]
            elif change=='light': cell['blockWords'][6]=0x00f000f0
            elif change=='count': cell['vertices']=8
            elif change=='reset': cell['bufferVerticesAfterReset']=4
            else:
                pixels=bytearray(image.rgba); pixels[(32*128+32)*4: (32*128+32)*4+4]=bytes((0,0,0,255)); observed.rgba=bytes(pixels)
            with self.subTest(change=change),self.assertRaises(ValueError): composition._pixel_cell(cell,case,0,observed,0,0)

    def test_nonunit_down_uv_mirrors_inside_box_extent(self):
        case=composition._basic_cases()['block_checker'][6]
        colors={composition._pixel_color(case,0,x,y) for x,y in ((32,32),(64,64),(96,96))}
        self.assertGreater(len(colors),1)
        cell,image=pixel_fixture(case)
        self.assertGreater(composition._pixel_cell(cell,case,0,image,0,0)[0],10000)

    def test_all_aligned_rotations_match_hand_reconciled_fixture(self):
        quarters = ((0,0,2,0,-1,1), (0,0,2,0,-1,1), (-1,1,0,0,2,0),
                    (1,-1,0,0,0,2), (-1,1,0,2,0,0), (1,-1,2,0,0,0))
        for side, row in zip(composition.FACES, quarters):
            for front, expected in zip(composition.FACES, row):
                with self.subTest(side=side, front=front):
                    self.assertEqual(composition._aligned_quarter(side,front), expected)

    def test_aligned_asymmetric_checker_permutations_include_camera_flips(self):
        expected = (("ABCD","ABCD","DCBA","ABCD","BDAC","CADB"),
                    ("ABCD","ABCD","DCBA","ABCD","CADB","BDAC"),
                    ("ACBD","DBCA","BADC","BADC","CDAB","BADC"),
                    ("BDAC","CADB","ABCD","ABCD","ABCD","DCBA"),
                    ("BDAC","CADB","ABCD","DCBA","ABCD","ABCD"),
                    ("ACBD","DBCA","CDAB","BADC","BADC","BADC"))
        for side, row in zip(composition.FACES,expected):
            for front, wanted in zip(composition.FACES,row):
                result=""
                for y in (.25,.75):
                    for x in (.25,.75):
                        u,v=composition._aligned_uv(side,front,x,y)
                        result += "ABCD"[int(u>.5)+2*int(v>.5)]
                with self.subTest(side=side,front=front): self.assertEqual(result,wanted)

    def test_scaled_turbine_keeps_normal_extent_and_scales_tangents(self):
        self.assertEqual(composition._turbine_point("WEST",(0,.25,.75)),[-.01,-.25,1.25])
        self.assertEqual(composition._turbine_point("UP",(.25,1,.75)),[-.25,1.01,1.25])
        self.assertEqual(composition._turbine_point("SOUTH",(.25,.75,1)),[-.25,1.25,1.01])

    def test_liquid_gas_full_and_clamped_overfill_are_distinct(self):
        self.assertEqual(composition._tank_bounds(False,.5),([17/256,33/256,17/256],[239/256,.5,239/256]))
        self.assertEqual(composition._tank_bounds(True,.5),([17/256,.5,17/256],[239/256,239/256,239/256]))
        self.assertEqual(composition._tank_bounds(False,1)[1][1],223/256)
        self.assertEqual(composition._tank_bounds(True,1)[0][1],33/256)
        self.assertEqual(composition._tank_bounds(False,2)[1][1],224/256)
        self.assertEqual(composition._tank_bounds(True,2)[0][1],32/256)

    def test_extended_down_z_adjustment_and_unchanged_base_contract(self):
        point=[.25,0,.75]
        self.assertEqual(composition._extended_point("DOWN","NORTH",False,point),point)
        self.assertEqual(composition._extended_point("DOWN","NORTH",True,point),[.75,0,.25])
        self.assertEqual(composition._extended_point("DOWN","SOUTH",True,point),point)
        self.assertEqual(composition._extended_point("UP","EAST",True,[.25,1,.75]),[.25,1,.25])

    def test_huge_integer_and_boolean_are_not_finite_coordinates(self):
        for value in (True,10**1000,float("nan"),float("inf")):
            with self.subTest(value=str(value)[:20]), self.assertRaises(ValueError): composition._number(value,"test")


if __name__ == "__main__":
    unittest.main()
