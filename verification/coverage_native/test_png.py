"""Independent encoded-image and malformed-input oracles; no JVM or native work."""
import importlib.util
from pathlib import Path
import struct
import sys
import tempfile
import unittest
from unittest.mock import patch
import zlib

SPEC = importlib.util.spec_from_file_location("orthlib_coverage_png_test", Path(__file__).with_name("png.py"))
png = importlib.util.module_from_spec(SPEC)
sys.modules[SPEC.name] = png
SPEC.loader.exec_module(png)

SIGNATURE = b"\x89PNG\r\n\x1a\n"


def chunk(kind, payload=b""):
    return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", zlib.crc32(kind + payload) & 0xffffffff)


def header(width=1, height=1, depth=8, colour=6, compression=0, filtering=0, interlace=0):
    return chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, depth, colour, compression, filtering, interlace))


def raw_image(raw=b"\x00\x10\x20\x30\x40", **settings):
    return SIGNATURE + header(**settings) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND")


def encoded_rows(rows, channels, filters):
    """Test encoder uses whole original rows and an independent Paeth tie oracle."""
    encoded = bytearray()
    previous = bytes(len(rows[0]))
    for row, filtering in zip(rows, filters, strict=True):
        encoded.append(filtering)
        for index, value in enumerate(row):
            left = row[index - channels] if index >= channels else 0
            above = previous[index]
            corner = previous[index - channels] if index >= channels else 0
            if filtering == 4:
                estimate = left + above - corner
                predictor = min((left, above, corner), key=lambda sample: abs(estimate - sample))
            else:
                predictor = (0, left, above, (left + above) // 2)[filtering]
            encoded.append((value - predictor) % 256)
        previous = row
    return bytes(encoded)


class PngTest(unittest.TestCase):
    def test_every_filter_rgb_and_rgba_with_wrap_and_previous_rows(self):
        for channels, colour in ((3, 2), (4, 6)):
            rows = [bytes((index * 53 + row * 97) % 256 for index in range(channels * 3)) for row in range(3)]
            expected = b"".join(row if channels == 4 else b"".join(row[i:i + 3] + b"\xff"
                                for i in range(0, len(row), 3)) for row in rows)
            for filtering in range(5):
                with self.subTest(channels=channels, filtering=filtering):
                    image = png.decode_png(raw_image(encoded_rows(rows, channels, [filtering] * 3),
                                                     width=3, height=3, colour=colour))
                    self.assertEqual((image.width, image.height, image.rgba), (3, 3, expected))

    def test_filters_can_change_between_rows_and_preserve_straight_alpha(self):
        rows = [bytes((255, 128, 0, alpha, 7, 8, 9, 200)) for alpha in (0, 1, 127, 128, 255)]
        result = png.decode_png(raw_image(encoded_rows(rows, 4, range(5)), width=2, height=5))
        self.assertEqual(result.rgba, b"".join(rows))
        self.assertEqual(result.pixel(0, 0), (255, 128, 0, 0))
        self.assertEqual(result.pixel(0, 4), (255, 128, 0, 255))

    def test_hand_calculated_average_and_paeth_vectors(self):
        # Previous RGB pixels: (10,20,30), (40,50,60). Average on next row:
        # (5,10,15)+(1,2,3)=(6,12,18), then (23,31,39)+(4,5,6).
        raw = bytes((0, 10, 20, 30, 40, 50, 60, 3, 1, 2, 3, 4, 5, 6))
        self.assertEqual(png.decode_png(raw_image(raw, width=2, height=2, colour=2)).rgba,
                         bytes((10, 20, 30, 255, 40, 50, 60, 255, 6, 12, 18, 255, 27, 36, 45, 255)))
        # Paeth: second-row first pixel predicts above; next predicts above here.
        raw = bytes((0, 10, 20, 30, 40, 50, 60, 4, 1, 2, 3, 4, 5, 6))
        self.assertEqual(png.decode_png(raw_image(raw, width=2, height=2, colour=2)).rgba,
                         bytes((10, 20, 30, 255, 40, 50, 60, 255, 11, 22, 33, 255, 44, 55, 66, 255)))

    def test_arbitrarily_split_consecutive_and_empty_idat_chunks(self):
        compressed = zlib.compress(b"\x00\x01\x02\x03\x04")
        middle = b"".join(chunk(b"IDAT", bytes((value,))) + chunk(b"IDAT") for value in compressed)
        image = png.decode_png(SIGNATURE + header() + chunk(b"IDAT") + middle + chunk(b"IEND"))
        self.assertEqual(image.pixel(0, 0), (1, 2, 3, 4))

    def test_paeth_nontrivial_ties_prefer_left_then_above(self):
        # Second-row second pixel R has (left,above,corner)=(0,3,2),
        # G has (3,0,2). Both predictors must be zero, not corner=2.
        raw = bytes((0, 2, 2, 0, 3, 0, 0, 4, 254, 1, 0, 17, 19, 0))
        image = png.decode_png(raw_image(raw, width=2, height=2, colour=2))
        self.assertEqual(image.pixel(0, 1), (0, 3, 0, 255))
        self.assertEqual(image.pixel(1, 1), (17, 19, 0, 255))

    def test_read_file_and_exact_rectangle_statistics(self):
        raw = bytes((0, 1, 2, 3, 4, 9, 8, 7, 6, 0, 5, 4, 3, 2, 6, 7, 8, 9))
        with tempfile.TemporaryDirectory() as directory:
            file = Path(directory) / "samples.png"
            file.write_bytes(raw_image(raw, width=2, height=2))
            image = png.read_png(file)
        self.assertEqual(image.pixel(1, 1), (6, 7, 8, 9))
        self.assertEqual(image.rectangle_stats(1, 0, 1, 2),
                         {"count": 2, "channelMin": [6, 7, 7, 6], "channelMax": [9, 8, 8, 9],
                          "channelSum": [15, 15, 15, 15]})
        self.assertEqual(image.rectangle_stats(0, 0, 2, 2)["channelSum"], [21, 21, 21, 21])

    def test_public_argument_and_immutable_image_contract(self):
        image = png.decode_png(raw_image())
        for args in ((-1, 0), (1, 0), (0, 1), (0, -1)):
            with self.assertRaises(IndexError): image.pixel(*args)
        for args in ((0, 0, 0, 1), (0, 0, 1, -1), (-1, 0, 1, 1), (0, 0, 2, 1)):
            with self.assertRaises(IndexError): image.rectangle_stats(*args)
        with self.assertRaises(TypeError): image.pixel(True, 0)
        with self.assertRaises(TypeError): image.rectangle_stats(0, 0, 1.0, 1)
        with self.assertRaises(TypeError): png.decode_png(bytearray(raw_image()))
        with self.assertRaises(TypeError): png.PngImage(1, 1, bytearray(4))
        with self.assertRaises(png.PngError): png.PngImage(1, 1, b"")
        with self.assertRaises(AttributeError): image.width = 2
        with self.assertRaises(OSError): png.read_png(Path("does-not-exist-orthlib-png-test.png"))

    def test_every_truncated_prefix_and_trailing_bytes_reject(self):
        good = raw_image()
        for length in range(len(good)):
            with self.subTest(length=length), self.assertRaises(png.PngError): png.decode_png(good[:length])
        for tail in (b"\x00", chunk(b"IEND"), raw_image()):
            with self.assertRaises(png.PngError): png.decode_png(good + tail)

    def test_crc_mismatch_on_each_chunk_rejects(self):
        pieces = [header(), chunk(b"IDAT", zlib.compress(bytes(5))), chunk(b"IEND")]
        for index in range(3):
            bad = pieces.copy()
            bad[index] = bad[index][:-1] + bytes((bad[index][-1] ^ 1,))
            with self.assertRaisesRegex(png.PngError, "CRC"): png.decode_png(SIGNATURE + b"".join(bad))

    def test_chunk_order_duplicates_missing_and_unsupported_metadata(self):
        ihdr, idat, iend = header(), chunk(b"IDAT", zlib.compress(bytes(5))), chunk(b"IEND")
        cases = (idat + ihdr + iend, iend, ihdr + ihdr + idat + iend, ihdr + iend,
                 ihdr + idat, ihdr + idat + chunk(b"IEND", b"x"),
                 ihdr + idat + chunk(b"tEXt", b"key\0value") + idat + iend)
        for content in cases:
            with self.assertRaises(png.PngError): png.decode_png(SIGNATURE + content)
        for kind in (b"PLTE", b"tRNS", b"acTL", b"gAMA", b"tEXt", b"pHYs", b"ABCD"):
            with self.subTest(kind=kind), self.assertRaises(png.PngError):
                png.decode_png(SIGNATURE + ihdr + chunk(kind) + idat + iend)

    def test_invalid_chunk_types_lengths_and_header_lengths(self):
        for kind in (b"I1DR", b"IHdR", b"\xffHDR"):
            with self.assertRaises(png.PngError): png.decode_png(SIGNATURE + chunk(kind, bytes(13)))
        for length in (0, 12, 14):
            with self.assertRaises(png.PngError): png.decode_png(SIGNATURE + chunk(b"IHDR", bytes(length)))
        for length in (13, 0x80000000, 0xffffffff):
            bad = SIGNATURE + struct.pack(">I", length) + b"IHDR" + bytes(4)
            with self.assertRaises(png.PngError): png.decode_png(bad)

    def test_unsupported_formats_and_dimensions(self):
        for settings in ({"depth": 16}, {"depth": 1}, {"colour": 0}, {"colour": 3}, {"colour": 4},
                         {"colour": 7}, {"compression": 1}, {"filtering": 1}, {"interlace": 1},
                         {"width": 0}, {"height": 0}, {"width": 4097}, {"height": 4097}, {"width": 0xffffffff}):
            with self.subTest(settings=settings), self.assertRaises(png.PngError): png.decode_png(raw_image(**settings))
        with patch.object(png, "MAX_PIXELS", 3), self.assertRaises(png.PngError):
            png.decode_png(raw_image(width=2, height=2))
        # Admit each maximum axis without allocating a maximum-area test image.
        for width, height in ((4096, 1), (1, 4096)):
            self.assertEqual(png.decode_png(raw_image(bytes(height * (1 + width * 4)), width=width,
                                                       height=height)).width, width)

    def test_invalid_filter_decompressed_size_and_zlib_streams(self):
        for raw in (bytes(4), bytes(6), b"\x05" + bytes(4), b"\xff" + bytes(4)):
            with self.assertRaises(png.PngError): png.decode_png(raw_image(raw))
        compressed = zlib.compress(bytes(5))
        for stream in (b"", b"not zlib", compressed[:-1], compressed + b"x", compressed + compressed,
                       compressed[:-1] + bytes((compressed[-1] ^ 1,))):
            with self.subTest(stream=stream), self.assertRaises(png.PngError):
                png.decode_png(SIGNATURE + header() + chunk(b"IDAT", stream) + chunk(b"IEND"))

    def test_inflate_bomb_and_cross_chunk_extra_data_reject(self):
        with self.assertRaisesRegex(png.PngError, "exceeds"):
            png.decode_png(raw_image(bytes(1024 * 1024)))
        image = SIGNATURE + header() + chunk(b"IDAT", zlib.compress(bytes(5)))
        with self.assertRaisesRegex(png.PngError, "Trailing"):
            png.decode_png(image + chunk(b"IDAT", b"x") + chunk(b"IEND"))

    def test_encoded_file_and_chunk_count_budgets(self):
        good = raw_image()
        with patch.object(png, "MAX_FILE_BYTES", len(good) - 1):
            with self.assertRaises(png.PngError): png.decode_png(good)
            with tempfile.TemporaryDirectory() as directory:
                file = Path(directory) / "oversize.png"
                file.write_bytes(good + b"x" * 100)
                with self.assertRaises(png.PngError): png.read_png(file)
        with patch.object(png, "MAX_CHUNKS", 2), self.assertRaisesRegex(png.PngError, "chunk count"):
            png.decode_png(good)


if __name__ == "__main__":
    unittest.main()
