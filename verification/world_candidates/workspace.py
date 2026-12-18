"""The world-compatibility audit's inputs: repository access (verification/repositories.py), the derived
Minecraft sources, regenerated into .local and never committed, and the member a cited line lies in."""
from __future__ import annotations

from pathlib import Path
import re
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from repositories import (PERMALINK, ROOT, cached, checkout, gradle_file, gradle_homes,  # noqa: E402,F401
                          permalink, sha256, show)

NATIVE_OUT = ROOT / ".local/world-candidates/native-out"


DECLARATION = re.compile(
    r"^(?P<indent>\s+)(?:@\w+(?:\([^)]*\))?\s+)*"
    r"(?:(?:public|protected|private|static|final|abstract|synchronized|native|default|strictfp)\s+)*"
    r"(?:<[^>]+>\s+)?(?:[\w.$<>\[\], ?]+\s+)?(?P<name>\w+)\s*\((?P<params>[^)]*)\)\s*(?:throws [\w.$, ]+)?\s*\{?\s*$")
FIELD = re.compile(r"^\s+(?:(?:public|protected|private|static|final|volatile|transient)\s+)+"
                   r"[\w.$<>\[\], ?]+\s+(?P<name>\w+)\s*(?:=.*)?;\s*$")
NOT_MEMBERS = {"if", "for", "while", "switch", "catch", "synchronized", "return", "new", "else", "try", "do"}


def _parameters(text: str) -> str:
    types = []
    for parameter in filter(None, (part.strip() for part in text.split(","))):
        parameter = re.sub(r"@\w+(?:\([^)]*\))?\s+", "", parameter)
        parameter = re.sub(r"^final\s+", "", parameter)
        types.append(re.sub(r"\s+\w+$", "", parameter).split(".")[-1])
    return ", ".join(types)


def enclosing_member(source: str, line: int, class_name: str) -> str:
    """The member a 1-based line belongs to in Vineflower output: `Class#method(Types)`, `Class#<init>(...)`,
    `Class#field`, or `Class` for a class-body line. A declaration may span lines."""
    lines = source.splitlines()
    if not 1 <= line <= len(lines):
        raise ValueError(f"line {line} outside 1..{len(lines)}")
    for index in range(line - 1, -1, -1):
        text = lines[index]
        if "(" in text and ")" not in text.split("(", 1)[1]:
            end = index
            while end + 1 < len(lines) and ")" not in lines[end]:
                end += 1
            text = " ".join([lines[index].rstrip()] + [part.strip() for part in lines[index + 1:end + 1]])
        match = DECLARATION.match(text)
        if match and match["name"] not in NOT_MEMBERS and len(match["indent"]) <= 8:
            name = "<init>" if match["name"] == class_name else match["name"]
            return f"{class_name}#{name}({_parameters(match['params'])})"
        if index == line - 1 and (field := FIELD.match(lines[index])):
            return f"{class_name}#{field['name']}"
    return class_name
