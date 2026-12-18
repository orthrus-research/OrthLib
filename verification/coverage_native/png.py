"""Strict, bounded decoding of the fixture's ImageIO RGB/RGBA8 screenshots.

This intentionally small PNG profile accepts IHDR, consecutive IDAT chunks and
IEND only. Palette, ancillary metadata, animation, interlacing and other sample
formats reject explicitly. Samples are returned unchanged (no colour management
or alpha premultiplication), in top-left row-major RGBA order. Format rules and
filters follow https://www.w3.org/TR/png-3/ .

Malformed, unsupported or over-budget data raises PngError. Filesystem errors
from read_png remain OSError. Programmer type errors remain TypeError.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import struct
import zlib

MAX_DIMENSION = 4096
MAX_PIXELS = 16 * 1024 * 1024
MAX_FILE_BYTES = 80 * 1024 * 1024
MAX_CHUNKS = 4096
_SIGNATURE = b"\x89PNG\r\n\x1a\n"


class PngError(ValueError):
    """The input is outside the admitted screenshot PNG profile."""


def _dimensions(width: int, height: int) -> None:
    if type(width) is not int or type(height) is not int:
        raise TypeError("Image dimensions must be integers")
    if not (1 <= width <= MAX_DIMENSION and 1 <= height <= MAX_DIMENSION
            and width * height <= MAX_PIXELS):
        raise PngError("PNG dimensions exceed the admitted bounds")


@dataclass(frozen=True, slots=True)
class PngImage:
    width: int
    height: int
    rgba: bytes

    def __post_init__(self) -> None:
        _dimensions(self.width, self.height)
        if type(self.rgba) is not bytes:
            raise TypeError("RGBA samples must be immutable bytes")
        if len(self.rgba) != self.width * self.height * 4:
            raise PngError("RGBA byte count does not match image dimensions")

    def pixel(self, x: int, y: int) -> tuple[int, int, int, int]:
        """Return straight RGBA8; invalid coordinates raise IndexError."""
        if type(x) is not int or type(y) is not int:
            raise TypeError("Pixel coordinates must be integers")
        if not (0 <= x < self.width and 0 <= y < self.height):
            raise IndexError("Pixel coordinates are outside the image")
        start = (y * self.width + x) * 4
        return tuple(self.rgba[start:start + 4])

    def rectangle_stats(self, x: int, y: int, width: int, height: int) -> dict:
        """Exact integer channel totals/extrema for a nonempty in-image rectangle.

        The rectangle is [x,x+width) by [y,y+height). Invalid bounds raise
        IndexError. Channel arrays always use RGBA order; no rounding occurs.
        """
        if any(type(value) is not int for value in (x, y, width, height)):
            raise TypeError("Rectangle coordinates and sizes must be integers")
        if not (width > 0 and height > 0 and x >= 0 and y >= 0
                and x + width <= self.width and y + height <= self.height):
            raise IndexError("Rectangle must be nonempty and inside the image")
        minimum, maximum, totals = [255] * 4, [0] * 4, [0] * 4
        for row in range(y, y + height):
            start = (row * self.width + x) * 4
            samples = self.rgba[start:start + width * 4]
            for channel in range(4):
                values = samples[channel::4]
                minimum[channel] = min(minimum[channel], min(values))
                maximum[channel] = max(maximum[channel], max(values))
                totals[channel] += sum(values)
        return {"count": width * height, "channelMin": minimum,
                "channelMax": maximum, "channelSum": totals}


def read_png(path: str | Path) -> PngImage:
    """Read at most MAX_FILE_BYTES + 1 bytes; reject an oversized file."""
    with Path(path).open("rb") as stream:
        data = stream.read(MAX_FILE_BYTES + 1)
    return decode_png(data)


def decode_png(data: bytes) -> PngImage:
    """Decode only the declared screenshot profile within fixed resource bounds."""
    if type(data) is not bytes:
        raise TypeError("PNG input must be immutable bytes")
    if len(data) > MAX_FILE_BYTES:
        raise PngError("PNG encoded size exceeds the admitted bound")
    if not data.startswith(_SIGNATURE):
        raise PngError("Invalid PNG signature")
    offset, chunks, width, height, channels, expected = 8, 0, 0, 0, 0, 0
    saw_data = False
    inflater = zlib.decompressobj()
    scanlines = bytearray()
    while offset < len(data):
        chunks += 1
        if chunks > MAX_CHUNKS:
            raise PngError("PNG chunk count exceeds the admitted bound")
        if len(data) - offset < 12:
            raise PngError("Truncated PNG chunk")
        length = struct.unpack_from(">I", data, offset)[0]
        kind = data[offset + 4:offset + 8]
        if (any(not (65 <= value <= 90 or 97 <= value <= 122) for value in kind)
                or not 65 <= kind[2] <= 90):
            raise PngError("Invalid PNG chunk type")
        if length > MAX_FILE_BYTES or length > len(data) - offset - 12:
            raise PngError("Invalid or truncated PNG chunk length")
        end = offset + 8 + length
        payload = memoryview(data)[offset + 8:end]
        checksum = struct.unpack_from(">I", data, end)[0]
        if zlib.crc32(payload, zlib.crc32(kind)) & 0xffffffff != checksum:
            raise PngError("PNG chunk CRC mismatch")
        offset = end + 4
        if chunks == 1:
            if kind != b"IHDR" or length != 13:
                raise PngError("PNG must begin with one 13-byte IHDR")
            width, height, depth, colour, compression, filtering, interlace = struct.unpack(">IIBBBBB", payload)
            _dimensions(width, height)
            if depth != 8 or colour not in (2, 6) or (compression, filtering, interlace) != (0, 0, 0):
                raise PngError("Only noninterlaced RGB/RGBA8 PNG screenshots are admitted")
            channels = 3 if colour == 2 else 4
            expected = height * (1 + width * channels)
        elif kind == b"IDAT":
            saw_data = True
            try:
                # Never call unbounded decompress or flush, even for a tiny IHDR.
                decoded = inflater.decompress(payload, expected + 1 - len(scanlines))
            except zlib.error as error:
                raise PngError("Invalid PNG zlib stream") from error
            scanlines.extend(decoded)
            if len(scanlines) > expected or inflater.unconsumed_tail:
                raise PngError("PNG inflated data exceeds its declared scanlines")
            if inflater.unused_data:
                raise PngError("Trailing data after the PNG zlib stream")
        elif kind == b"IEND":
            if length != 0 or not saw_data or offset != len(data):
                raise PngError("PNG requires an empty final IEND after IDAT")
            if not inflater.eof or len(scanlines) != expected:
                raise PngError("Incomplete PNG stream or wrong decompressed byte count")
            return PngImage(width, height, _reconstruct(scanlines, width, height, channels))
        else:
            raise PngError("Unsupported or out-of-order PNG chunk: " + kind.decode("ascii"))
    raise PngError("PNG is missing its final IEND")


def _reconstruct(scanlines: bytearray, width: int, height: int, channels: int) -> bytes:
    stride = width * channels
    previous = bytearray(stride)
    rgba = bytearray(width * height * 4)
    for y in range(height):
        start = y * (stride + 1)
        filtering = scanlines[start]
        if filtering > 4:
            raise PngError("Unknown PNG scanline filter")
        row = scanlines[start + 1:start + 1 + stride]
        if filtering:
            for index in range(stride):
                left = row[index - channels] if index >= channels else 0
                above = previous[index]
                upper_left = previous[index - channels] if index >= channels else 0
                if filtering == 1:
                    predictor = left
                elif filtering == 2:
                    predictor = above
                elif filtering == 3:
                    predictor = (left + above) // 2
                else:
                    base = left + above - upper_left
                    dl, da, du = abs(base - left), abs(base - above), abs(base - upper_left)
                    predictor = left if dl <= da and dl <= du else above if da <= du else upper_left
                row[index] = (row[index] + predictor) & 255
        destination = y * width * 4
        if channels == 4:
            rgba[destination:destination + width * 4] = row
        else:
            end = destination + width * 4
            rgba[destination:end:4] = row[0::3]
            rgba[destination + 1:end:4] = row[1::3]
            rgba[destination + 2:end:4] = row[2::3]
            rgba[destination + 3:end:4] = b"\xff" * width
        previous = row
    return bytes(rgba)
