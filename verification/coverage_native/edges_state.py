"""Independent finite depth, concrete cover-state and reload-lifetime oracles.

The fixture owns its scene and host admission protocol. Its observations do not
qualify a donor adapter, arbitrary inherited GL state, or an entire render matrix.
"""
from __future__ import annotations

import hashlib
import json
import math
import struct


def _require(condition, label):
    if not condition:
        raise ValueError("Render edges state: " + label)


def _fields(value, names, label):
    _require(type(value) is dict and set(value) == set(names), label + " field inventory differs")
    return value


def _rows(value, count, label):
    _require(type(value) is list and len(value) == count, label + " row count differs")
    return value


def _integer(value, label, low=0, high=2**63 - 1):
    _require(type(value) is int and low <= value <= high, label + " is not a bounded integer")
    return value


def _number(value, label, low=-4096, high=4096):
    _require(type(value) in (int, float) and low <= value <= high and math.isfinite(value),
             label + " is not a finite bounded number")
    return float(value)


def _json(value):
    try:
        return json.dumps(value, sort_keys=True, allow_nan=False, separators=(",", ":"))
    except (TypeError, ValueError, OverflowError, RecursionError) as failure:
        raise ValueError("Render edges state: invalid finite JSON observation") from failure


def _same(actual, expected, label):
    _require(_json(actual) == _json(expected), label + " differs")


def _word(value):
    return _integer(value, "native packed word", -(2**31), 2**31 - 1)


def _float(value):
    result = struct.unpack("<f", struct.pack("<i", _word(value)))[0]
    _require(math.isfinite(result), "nonfinite packed native float")
    return result


def _words(value, count, label):
    for word in _rows(value, count, label):
        _word(word)
    return value


def _words_hash(words):
    return hashlib.sha256(struct.pack("<" + "i" * len(words), *words)).hexdigest()


def _rgba(argb):
    return (argb >> 16 & 255, argb >> 8 & 255, argb & 255, argb >> 24 & 255)


def _color_word(argb):
    value = argb & 0xff00ff00 | (argb >> 16 & 255) | (argb & 255) << 16
    return value - 2**32 if value >= 2**31 else value


def _image(image, size, label):
    _require(image.width == image.height == size and type(image.rgba) is bytes
             and len(image.rgba) == size * size * 4, label + " image dimensions/storage differ")
    _require(all(alpha == 255 for alpha in image.rgba[3::4]), label + " image is not fully opaque")
    return hashlib.sha256(image.rgba).hexdigest()


def _region(image, rectangle, expected, label, tolerance=1):
    x, y, width, height = rectangle
    _require(0 <= x < x + width <= image.width and 0 <= y < y + height <= image.height,
             label + " pixel region is outside capture")
    for py in range(y, y + height):
        for px in range(x, x + width):
            offset = (py * image.width + px) * 4
            observed = image.rgba[offset:offset + 4]
            _require(all(abs(observed[channel] - expected[channel]) <= (0 if channel == 3 else tolerance)
                         for channel in range(4)), label + " independently expected pixel differs")
