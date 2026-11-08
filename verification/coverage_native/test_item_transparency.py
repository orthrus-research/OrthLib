from copy import deepcopy
import importlib.util
from pathlib import Path
from types import SimpleNamespace
import unittest

SPEC = importlib.util.spec_from_file_location('item_transparency_test', Path(__file__).with_name('item_transparency.py'))
c13 = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(c13)


def image(row):
    return SimpleNamespace(width=c13.SIZE, height=c13.SIZE,
        rgba=bytes(channel for y in range(c13.SIZE) for x in range(c13.SIZE) for channel in c13.expected_pixel(x, y, row)[0]))


def emissions(row):
    result = []
    for i in range(4):
        color = (1 if row['reverse'] else 0) if i < 2 else (0 if row['reverse'] else 1)
        diffuse = row['segmented'] and color == 1
        callers = [{'class': 'net.minecraftforge.client.model.pipeline.LightUtil', 'method': 'renderQuadColor'},
                   {'class': 'net.minecraft.client.renderer.RenderItem', 'method': 'renderQuads'}]
        if row['emissive']: callers.append({'class': 'net.minecraftforge.client.ForgeHooksClient', 'method': 'drawSegment'})
        result.append(dict(quad=i, callers=callers, vertexCountBefore=(i % 2)*4 if row['emissive'] and row['segmented'] else i*4,
            lighting=diffuse if row['emissive'] else True, diffuse=diffuse, blend=True, depth=True, depthWrite=row['depthWrite'],
            depthFunc=515, blendFactors=[770,771,1,0],
            modelView=[-1.,0.,0.,0.,0.,1.,0.,0.,0.,0.,-1.,0.,.5,-.5,.5,1.] if row['back'] else [1.,0.,0.,0.,0.,1.,0.,0.,0.,0.,1.,0.,-.5,-.5,-.5,1.],
            projection=[1/.6,0.,0.,0.,0.,1/.6,0.,0.,0.,0.,-.5,0.,0.,0.,0.,1.]))
    return result


class TransparencyOracleTest(unittest.TestCase):
    def test_inventory_is_exact_cartesian_product(self):
        meta = c13.metadata()
        self.assertEqual((32, 66, 1), (len(meta['cases']), len(meta['screenshots']), len(meta['artifacts'])))
        self.assertEqual(32, len(set(meta['cases'])))

    def test_separate_alpha_does_not_use_assumed_gui_alpha_factors(self):
        self.assertEqual((128,32,32,128), c13.blend((16,32,48,255),(240,32,16,128)))
        self.assertEqual(192, c13.blend((128,32,32,128), c13.COLORS[1])[3])

    def test_order_and_depth_write_change_center_color_independently(self):
        row = c13.cases()[0]
        front, depth = c13.expected_pixel(80,80,row)
        self.assertEqual(1., depth)
        row['back'] = True
        self.assertEqual(front, c13.expected_pixel(80,80,row)[0])
        row['depthWrite'] = True
        self.assertNotEqual(front, c13.expected_pixel(80,80,row)[0])
        self.assertEqual(.4375, c13.expected_pixel(80,80,row)[1])
        row['reverse'] = True
        self.assertNotEqual(front, c13.expected_pixel(80,80,row)[0])

    def test_all_native_append_protocol_combinations(self):
        for row in c13.cases():
            with self.subTest(case=row['id']): c13.emissions(emissions(row), row)

    def test_wrong_segment_order_alpha_factor_lighting_and_matrix_reject(self):
        row = c13.cases()[24]
        for change in ('buffer', 'alpha', 'order', 'caller', 'lighting', 'matrix', 'depth'):
            data = emissions(row)
            if change == 'buffer': data[2]['vertexCountBefore'] = 8
            elif change == 'alpha': data[0]['blendFactors'][2] = 770
            elif change == 'order': data[0]['quad'] = 1
            elif change == 'caller': data[0]['callers'].pop()
            elif change == 'lighting': data[0]['lighting'] = not data[0]['lighting']
            elif change == 'matrix': data[0]['modelView'][12] = 0
            else: data[0]['depthWrite'] = not row['depthWrite']
            with self.subTest(change=change), self.assertRaises(ValueError): c13.emissions(data,row)

    def test_pixels_are_recomputed_and_forged_center_rejects(self):
        row = c13.cases()[0]
        pixels = image(row)
        count, error = c13.pixel_oracle(pixels,row)
        self.assertGreater(count, 20000); self.assertEqual(0,error)
        raw = bytearray(pixels.rgba); raw[(80*160+80)*4] = 255
        pixels.rgba = bytes(raw)
        with self.assertRaises(ValueError): c13.pixel_oracle(pixels,row)

    def test_opposite_view_depth_pixels_cannot_be_substituted(self):
        row = c13.cases()[1]
        pixels = image(row)
        opposite = deepcopy(row); opposite['back'] = True
        with self.assertRaises(ValueError): c13.pixel_oracle(pixels,opposite)


if __name__ == '__main__': unittest.main()
