"""Regression checks for source attribution boundaries in the R0 inventory."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'verification'))
from platform_target import load_target, verify_jdk


class SourceBoundaryTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temporary = tempfile.TemporaryDirectory(prefix='orthlib-r0-inventory-')
        cls.root = Path(cls.temporary.name)
        source = cls.root / 'src/main/java/example/Fixture.java'
        source.parent.mkdir(parents=True)
        source.write_text('''package example;
import codechicken.lib.render.CCRenderState;
import codechicken.lib.render.shader.ShaderObject;
import codechicken.lib.vec.*;
import static codechicken.lib.render.shader.ShaderHelper.readShader;
import java.util.List;
public class Fixture {
    private List<ShaderObject> shaders;
    public Matrix4 transform(Matrix4 value) { return value.copy(); }
    public void render(CCRenderState state) {
        shaders.clear();
        state.reset();
        readShader(null);
        String reflected = "codechicken.lib.FutureType";
    }
}
''', encoding='utf-8')
        target = load_target(ROOT)
        jdk = verify_jdk(Path(target['java']['defaultHome']), target)
        handoff = json.loads((ROOT / '.local/handoffs/ccl-replacement-20261106/inventory.json').read_text())
        output = cls.root / 'result.json'
        subprocess.run([str(Path(jdk['home']) / 'bin/java.exe'), '--source', '26',
                        str(Path(__file__).with_name('ReferenceScanner.java')), str(cls.root),
                        handoff['ccl_artifact']['path'], handoff['candidate']['path'], str(output)],
                       check=True, capture_output=True, text=True, timeout=60)
        cls.result = json.loads(output.read_text())
        cls.rows = cls.result['source'][0]['references']

    @classmethod
    def tearDownClass(cls):
        cls.temporary.cleanup()

    def test_container_calls_are_not_attributed_to_type_arguments(self):
        self.assertFalse(any(row['kind'] == 'invocation' and row['referencedMember'] == 'clear' for row in self.rows))
        self.assertTrue(any(row['kind'] == 'typed-declaration' and row['referencedMember'] == 'shaders'
                            and 'codechicken.lib.render.shader.ShaderObject' in row['targets'] for row in self.rows))

    def test_direct_receiver_and_static_import_keep_exact_member_context(self):
        reset = next(row for row in self.rows if row['kind'] == 'invocation' and row['referencedMember'] == 'reset')
        self.assertEqual(['codechicken.lib.render.CCRenderState'], reset['targets'])
        self.assertEqual('render(CCRenderState)', reset['enclosingMember'])
        static = next(row for row in self.rows if row['kind'] == 'static-invocation')
        self.assertEqual('readShader', static['referencedMember'])
        self.assertEqual(['codechicken.lib.render.shader.ShaderHelper'], static['targets'])

    def test_wildcard_exported_signature_and_reflection_remain_distinct(self):
        signature = next(row for row in self.rows if row['kind'] == 'exported-signature' and row['referencedMember'] == 'transform')
        self.assertEqual(['codechicken.lib.vec.Matrix4'], signature['targets'])
        literal = next(row for row in self.rows if row['kind'] == 'textual-reference')
        self.assertEqual(['codechicken.lib.FutureType'], literal['targets'])
        self.assertEqual('string-not-executable-reachability', literal['binding'])

    def test_binary_members_are_detached_instruction_and_descriptor_evidence(self):
        rows = self.result['binary']['references']
        self.assertTrue(any(row['kind'] == 'invoke-instruction' and row['enclosingMember'] != '<constant-pool>' for row in rows))
        self.assertTrue(any(row['kind'] == 'exported-descriptor' for row in rows))
        self.assertTrue(any(row['kind'] == 'constant-pool-type-or-text' for row in rows))


if __name__ == '__main__':
    unittest.main()
