"""Adverse symbolic inspection fixtures; no Gradle or Minecraft is launched."""
from __future__ import annotations

import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest
import warnings
import zipfile

_EXE = '.exe' if os.name == 'nt' else ''  # the JDK's launchers carry .exe only on Windows

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "verification"))
from platform_target import load_target, resolve_jdk, verify_jdk


def constant_pool_end(data: bytes):
    offset, index = 10, 1
    names = {}
    count = int.from_bytes(data[8:10], "big")
    while index < count:
        tag = data[offset]
        offset += 1
        if tag == 1:
            length = int.from_bytes(data[offset:offset + 2], "big")
            names[index] = data[offset + 2:offset + 2 + length].decode("utf-8")
            offset += 2 + length
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            offset += 4
        elif tag in (5, 6):
            offset += 8
            index += 1
        elif tag in (7, 8, 16, 19, 20):
            offset += 2
        elif tag == 15:
            offset += 3
        else:
            raise AssertionError(f"Unexpected fixture CP tag {tag}")
        index += 1
    return offset, names


def class_attributes_and_code(data: bytes, capture_name=None):
    offset, names = constant_pool_end(data)
    offset += 6
    interfaces = int.from_bytes(data[offset:offset + 2], "big")
    offset += 2 + 2 * interfaces
    code = []
    for _ in range(2):  # fields, then methods
        count = int.from_bytes(data[offset:offset + 2], "big")
        offset += 2
        for _ in range(count):
            attributes = int.from_bytes(data[offset + 6:offset + 8], "big")
            offset += 8
            for _ in range(attributes):
                name_index, length = struct.unpack_from(">HI", data, offset)
                if capture_name is not None and names[name_index] == capture_name:
                    code.append(offset + 6)
                elif capture_name is None and names[name_index] == "Code":
                    code.append(offset + 14)  # header + max_stack + max_locals + code_length
                offset += 6 + length
    return offset, code


class ClassFileAuditTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        base = ROOT / "build/verification/classfiles"
        base.mkdir(parents=True, exist_ok=True)
        cls.temporary = tempfile.TemporaryDirectory(prefix="fixtures-", dir=base)
        cls.addClassCleanup(cls.temporary.cleanup)
        cls.work = Path(cls.temporary.name)
        target = load_target(ROOT)
        jdk = resolve_jdk(target)
        cls.java = Path(jdk["home"]) / f"bin/java{_EXE}"
        javac = Path(jdk["home"]) / f"bin/javac{_EXE}"
        cls.scanner = cls.work / "scanner"
        cls.classes = cls.work / "classes"
        cls.scanner.mkdir()
        cls.classes.mkdir()
        subprocess.run([str(javac), "--release", "26", "-Xlint:all", "-d", str(cls.scanner),
                        str(ROOT / "verification/classfiles/ClassFileAudit.java")], check=True, capture_output=True)
        sources = {
            "net/minecraft/Bad.java": "package net.minecraft; public class Bad { public Bad() {} }",
            "net/minecraft/Mark.java": "package net.minecraft; import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) @Target({ElementType.TYPE_USE,ElementType.RECORD_COMPONENT}) public @interface Mark {}",
            "net/minecraft/Param.java": "package net.minecraft; import java.lang.annotation.*; @Target(ElementType.PARAMETER) public @interface Param {}",
            "net/minecraft/Mode.java": "package net.minecraft; public enum Mode { ON }",
            "fixture/Value.java": "package fixture; import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) public @interface Value { Class<?> value(); }",
            "fixture/Text.java": "package fixture; import java.lang.annotation.*; @Retention(RetentionPolicy.CLASS) public @interface Text { String value(); }",
            "fixture/Nest.java": "package fixture; public @interface Nest { Value[] value(); net.minecraft.Mode mode(); }",
            "fixture/NestedAnnotation.java": "package fixture; @Nest(value={@Value(net.minecraft.Bad.class)},mode=net.minecraft.Mode.ON) public class NestedAnnotation {}",
            "fixture/Safe.java": 'package fixture; @Text("Lnet/minecraft/Bad;") public class Safe { public static final String NAME="net.minecraft.Bad"; static { if (Boolean.parseBoolean("true")) throw new AssertionError("SCANNED CLASS INITIALIZED"); } public int value() { return 4; } }',
            "fixture/FieldOnly.java": "package fixture; public class FieldOnly { net.minecraft.Bad[] field; }",
            "fixture/GenericOnly.java": "package fixture; public class GenericOnly { java.util.List<net.minecraft.Bad[]> field; }",
            "fixture/AnnotationOnly.java": "package fixture; @Value(net.minecraft.Bad.class) public class AnnotationOnly {}",
            "fixture/DefaultOnly.java": "package fixture; public @interface DefaultOnly { Class<?> value() default net.minecraft.Bad.class; }",
            "fixture/TypeUseOnly.java": "package fixture; public class TypeUseOnly { java.util.List<@net.minecraft.Mark String> field; }",
            "fixture/ParameterOnly.java": "package fixture; public class ParameterOnly { void method(@net.minecraft.Param String value) {} }",
            "fixture/RecordOnly.java": "package fixture; public record RecordOnly(@net.minecraft.Mark String value) {}",
            "fixture/DebugOnly.java": "package fixture; public class DebugOnly { Object method() { java.util.List<net.minecraft.Bad> local=null; return local; } }",
            "fixture/Bootstrap.java": "package fixture; public class Bootstrap { java.util.function.Supplier<net.minecraft.Bad> method() { return net.minecraft.Bad::new; } }",
            "fixture/Nested.java": "package fixture; public class Nested { static class Outer<T> { class Inner<U> {} } Outer<net.minecraft.Bad>.Inner<net.minecraft.Bad[]> field; }",
            "fixture/Throws.java": "package fixture; public class Throws { void method() throws java.io.IOException {} }",
            "dev/orthlib/verification/Leaked.java": "package dev.orthlib.verification; public class Leaked {}",
        }
        paths = []
        for name, source in sources.items():
            path = cls.work / "src" / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(source, encoding="utf-8")
            paths.append(str(path))
        subprocess.run([str(javac), "--release", "26", "-g", "-d", str(cls.classes), *paths], check=True, capture_output=True)

    def scan(self, class_name="fixture/Safe", *, policy="core", data=None, duplicate=False, classlog=False, resources=0):
        with tempfile.NamedTemporaryFile(dir=self.work, suffix=".jar", delete=False) as temporary:
            archive = Path(temporary.name)
        content = data if data is not None else (self.classes / (class_name + ".class")).read_bytes()
        with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as stream:
            stream.writestr(class_name + ".class", content)
            for index in range(resources):
                stream.writestr(f"resource-{index}", b"")
            if duplicate:
                with warnings.catch_warnings():
                    warnings.simplefilter("ignore", UserWarning)
                    stream.writestr(class_name + ".class", content)
        argv = [str(self.java), "--illegal-final-field-mutation=deny"]
        if classlog:
            argv.append("-Xlog:class+load=info:file=class-load.log")
        argv += ["-cp", str(self.scanner), "ClassFileAudit", "70", "0", policy, str(archive)]
        result = subprocess.run(argv, cwd=self.work, capture_output=True, text=True, timeout=30)
        self.assertIn(result.returncode, (0, 1), result.stderr)
        report = json.loads(result.stdout)
        self.assertEqual(report["passed"], result.returncode == 0)
        return report["artifacts"][0]

    def test_strings_are_separate_and_scanned_classes_are_not_loaded(self):
        result = self.scan(classlog=True)
        self.assertTrue(result["passed"])
        row = result["classes"][0]
        self.assertIn("net.minecraft.Bad", row["reflectionStringCandidates"])
        self.assertFalse(any("net/minecraft/Bad" in values for values in row["references"].values()))
        log = (self.work / "class-load.log").read_text()
        self.assertNotIn("fixture.Safe source:", log)
        self.assertNotIn("net.minecraft.Bad source:", log)

    def test_field_descriptor_is_a_linkage_reference(self):
        row = self.scan("fixture/FieldOnly")["classes"][0]
        self.assertIn("net/minecraft/Bad", row["references"]["linkage"])
        self.assertTrue(row["violations"])

    def test_generic_only_type_is_not_missed(self):
        row = self.scan("fixture/GenericOnly")["classes"][0]
        self.assertIn("net/minecraft/Bad", row["references"]["signatures"])
        self.assertNotIn("net/minecraft/Bad", row["references"]["linkage"])
        self.assertTrue(row["violations"])

    def test_annotation_class_literals_defaults_typeuses_parameters_and_records(self):
        for name, target in (("AnnotationOnly", "Bad"), ("DefaultOnly", "Bad"), ("TypeUseOnly", "Mark"),
                             ("ParameterOnly", "Param"), ("RecordOnly", "Mark")):
            with self.subTest(name=name):
                row = self.scan("fixture/" + name)["classes"][0]
                self.assertIn("net/minecraft/" + target, row["references"]["annotations"])
                self.assertTrue(row["violations"])

    def test_debug_generic_type_has_its_own_category(self):
        row = self.scan("fixture/DebugOnly")["classes"][0]
        self.assertIn("net/minecraft/Bad", row["references"]["debugMetadata"])
        self.assertNotIn("net/minecraft/Bad", row["references"]["linkage"])

    def test_recursive_annotation_arrays_and_enums_are_traversed(self):
        row = self.scan("fixture/NestedAnnotation")["classes"][0]
        self.assertIn("net/minecraft/Bad", row["references"]["annotations"])
        self.assertIn("net/minecraft/Mode", row["references"]["annotations"])

    def test_bootstrap_and_nested_generic_types_are_traversed(self):
        for name, category in (("Bootstrap", "linkage"), ("Nested", "signatures")):
            with self.subTest(name=name):
                row = self.scan("fixture/" + name)["classes"][0]
                self.assertIn("net/minecraft/Bad", row["references"][category])

    def test_production_rejects_packaged_fixture(self):
        self.assertFalse(self.scan("dev/orthlib/verification/Leaked", policy="root")["passed"])

    def test_wrong_major_and_preview_minor_are_rejected(self):
        for offset, value in ((6, 69), (4, 65535)):
            code = bytearray((self.classes / "fixture/Safe.class").read_bytes())
            code[offset:offset + 2] = value.to_bytes(2, "big")
            self.assertFalse(self.scan(data=bytes(code))["passed"])

    def test_truncated_file_and_late_malformed_code_are_rejected(self):
        code = (self.classes / "fixture/Safe.class").read_bytes()
        self.assertFalse(self.scan(data=code[:12])["passed"])
        self.assertFalse(self.scan(data=code[:-1])["passed"])
        bad = bytearray(code)
        _, offsets = class_attributes_and_code(code)
        bad[offsets[0]] = 255
        result = self.scan(data=bytes(bad))
        self.assertFalse(result["passed"])
        self.assertFalse(result["classes"][0]["parsePassed"])

    def test_late_malformed_generic_signature_is_rejected(self):
        code = bytearray((self.classes / "fixture/GenericOnly.class").read_bytes())
        at = code.index(b"Ljava/util/List<")
        code[at] = ord("X")
        result = self.scan("fixture/GenericOnly", data=bytes(code))
        self.assertFalse(result["passed"])
        self.assertFalse(result["classes"][0]["parsePassed"])

    def test_duplicate_archive_entry_is_rejected(self):
        self.assertFalse(self.scan(duplicate=True)["passed"])

    def test_resource_entry_budget_is_checked_without_materializing_all_entries(self):
        result = self.scan(resources=40_000)
        self.assertFalse(result["passed"])
        self.assertIn("entry budget", " ".join(result["errors"]))

    def test_lazy_exceptions_attribute_payload_is_decoded(self):
        code = bytearray((self.classes / "fixture/Throws.class").read_bytes())
        _, offsets = class_attributes_and_code(code, "Exceptions")
        code[offsets[0]:offsets[0] + 2] = b"\xff\xff"
        result = self.scan("fixture/Throws", data=bytes(code))
        self.assertFalse(result["passed"])
        self.assertFalse(result["classes"][0]["parsePassed"])

    def test_oversized_class_is_rejected_before_parse(self):
        self.assertFalse(self.scan(data=b"x" * (8 * 1024 * 1024 + 1))["passed"])

    def test_unknown_attribute_is_recorded_without_interpreting_payload(self):
        code = (self.classes / "fixture/Safe.class").read_bytes()
        end, _ = constant_pool_end(code)
        count = int.from_bytes(code[8:10], "big")
        name = b"OpaqueHint"
        extra = b"\x01" + len(name).to_bytes(2, "big") + name
        expanded = code[:8] + (count + 1).to_bytes(2, "big") + code[10:end] + extra + code[end:]
        attributes, _ = class_attributes_and_code(expanded)
        old_count = int.from_bytes(expanded[attributes:attributes + 2], "big")
        expanded = expanded[:attributes] + (old_count + 1).to_bytes(2, "big") + expanded[attributes + 2:]
        expanded += struct.pack(">HI", count, 4) + b"hint"
        result = self.scan(data=expanded)
        self.assertTrue(result["passed"])
        self.assertEqual(["OpaqueHint"], result["classes"][0]["uninterpretedAttributes"])


if __name__ == "__main__":
    unittest.main()
