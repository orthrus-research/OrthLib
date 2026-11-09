import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import catalogue  # noqa: E402
import workspace  # noqa: E402

SOURCE = """package net.minecraft.world;

public class World {
    private final int[] storage = new int[16];

    public World(int p_1_, @Nullable String p_2_) {
        this.storage[0] = p_1_;
    }

    public void transfer(
        int p_1_,
        @Nullable Object p_2_
    ) {
        if (p_1_ > 0) {
            this.storage[1] = p_1_;
        }
    }
}
"""


class EnclosingMemberTest(unittest.TestCase):
    def test_statement_resolves_to_its_method(self):
        self.assertEqual(workspace.enclosing_member(SOURCE, 15, "World"), "World#transfer(int, Object)")

    def test_multi_line_declaration_is_joined(self):
        self.assertEqual(workspace.enclosing_member(SOURCE, 10, "World"), "World#transfer(int, Object)")

    def test_constructor_and_annotations(self):
        self.assertEqual(workspace.enclosing_member(SOURCE, 7, "World"), "World#<init>(int, String)")

    def test_field_on_its_own_line(self):
        self.assertEqual(workspace.enclosing_member(SOURCE, 4, "World"), "World#storage")

    def test_class_body_line(self):
        self.assertEqual(workspace.enclosing_member(SOURCE, 3, "World"), "World")

    def test_line_out_of_range(self):
        with self.assertRaises(ValueError):
            workspace.enclosing_member(SOURCE, 99, "World")


class PermalinkTest(unittest.TestCase):
    def test_round_trip(self):
        url = workspace.permalink("orthrus-research/Cubature", "7c43f694f7e8bc374fb2d2975e1d08f96f6b8346", "src/A.java", 39)
        match = workspace.PERMALINK.fullmatch(url)
        self.assertEqual((match["repository"], match["path"], match["line"]), ("orthrus-research/Cubature", "src/A.java", "39"))

    def test_short_commit_is_not_a_permalink(self):
        self.assertIsNone(workspace.PERMALINK.fullmatch("https://github.com/orthrus-research/Riven/blob/b8ffcfd/docs/A.md#L1"))


class CheckoutTest(unittest.TestCase):
    def test_environment_names_the_checkout(self):
        with tempfile.TemporaryDirectory() as directory:
            (Path(directory) / ".git").mkdir()
            with mock.patch.dict(os.environ, {"RIVEN_HOME": directory}):
                self.assertEqual(workspace.checkout("orthrus-research/Riven"), Path(directory))

    def test_unknown_repository_is_refused(self):
        with self.assertRaises(ValueError):
            workspace.checkout("someone/else")


class CatalogueTest(unittest.TestCase):
    def test_a_link_into_a_working_tree_is_refused(self):
        with self.assertRaises(ValueError):
            catalogue.references("[C-X]: <riven>/dev/CubicChunks/src/A.java:3\n", {})

    def test_a_native_citation_needs_its_table_row(self):
        with self.assertRaises(ValueError):
            catalogue.references("[N-X]: #native-source-citations\n", {})

    def test_a_row_must_name_the_member_its_line_lies_in(self):
        with tempfile.TemporaryDirectory() as directory:
            source = Path(directory) / "net/minecraft/world/World.java"
            source.parent.mkdir(parents=True)
            source.write_text(SOURCE, encoding="utf-8")
            recorded = {"net/minecraft/world/World.java": workspace.sha256(source.read_bytes())}
            row = "| N-X | `net/minecraft/world/World.java` | 15 | `{}` |\n[N-X]: #native-source-citations\n"
            with mock.patch.object(catalogue, "NATIVE_OUT", Path(directory)):
                found = catalogue.references(row.format("World#transfer(int, Object)"), recorded)
                self.assertEqual(found["N-X"]["member"], "World#transfer(int, Object)")
                with self.assertRaises(ValueError):
                    catalogue.references(row.format("World#<init>(int, String)"), recorded)


@unittest.skipUnless(workspace.NATIVE_OUT.is_dir(), "run decompile.py to check the real catalogue")
class RealCatalogueTest(unittest.TestCase):
    def test_every_citation_in_the_document_checks(self):
        import json
        manifest = json.loads(catalogue.MANIFEST.read_text(encoding="utf-8"))
        text = (workspace.ROOT / catalogue.DOCUMENT).read_text(encoding="utf-8")
        found = catalogue.references(text, manifest["nativeDecompilation"]["sourceHashes"])
        self.assertEqual(found, manifest["references"])


if __name__ == "__main__":
    unittest.main()
