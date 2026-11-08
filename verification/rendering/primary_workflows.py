"""Annotate manually reviewed primary workflows against an exact fresh inventory.

This supplies a semantic starting map; it never promotes a parity gate to passed.
"""
import argparse
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PREFIX = 'src/main/java/gregtech/'
MTE = 'client/renderer/handler/MetaTileEntityRenderer.java'
PIPE = 'client/renderer/pipe/PipeRenderer.java'
GUI = 'api/gui/resources/ShaderTexture.java'
IMAGE = 'client/shader/Shaders.java'
COVER = 'api/cover/CoverRayTracer.java'
CLIENT = 'Client only; CPU emission uses caller-admitted world view and borrowed sink. GL draw requires current context thread.'

# Each entry is a behavior review, not adapted implementation code.
WORKFLOWS = [
    ('MTE-DISPATCH', MTE, 'preInit/onModelsBake', 'public static void preInit()',
     ['Native block render dispatch', 'Model bake registry'], ['Machine world renderer', 'Built-in item model route'],
     'Preserve custom machine dispatch and dynamic item-stack rendering without reproducing enum injection by default.',
     'unresolved', 'R0 native model/extended-state and TEISR seam assessment',
     'R0 dynamic block/item dispatch; R3 actual owner adapter', CLIENT, None),
    ('MTE-WORLD', MTE, 'renderBlock', 'public boolean renderBlock(',
     ['IBlockAccess', 'BlockPos', 'IBlockState', 'Borrowed BufferBuilder', 'Native render layer'], ['Emitted/admitted result', 'Machine and cover vertices'],
     'Reject absent/invalid machine; derive six side visibility flags; translate to block position; locate lighting; emit machine only in its permitted layer and then covers.',
     'OrthLib capability', 'R2 validated mesh executor; consumer retains machine/layer/side policy',
     'R0 borrowed buffer/lighting; R3 layer/coverage parity', CLIENT, None),
    ('MTE-ITEM', MTE, 'renderItem', 'public void renderItem(',
     ['Represented ItemStack', 'Native item transform', 'Optional fast renderer'], ['ITEM-format vertices and draw'],
     'Render the represented machine stack and optional fast geometry under its item context; caller owns start/draw and transient render context.',
     'OrthLib capability', 'R2 native item sink; consumer owns represented-stack dispatch',
     'R3 GUI/held/dropped transforms and exception cleanup', CLIENT,
     'Owner adapter must clear transient stack context on exceptions; the inspected caller clears only on its normal path.'),
    ('MTE-DAMAGE', MTE, 'handleRenderBlockDamage', 'public void handleRenderBlockDamage(',
     ['Machine and cover collision cuboids', 'Native destroy-stage sprite', 'Borrowed buffer'], ['Damage geometry'],
     'Map destroy-stage sprite onto all machine and cover collision cuboids translated to block position. Collision shape policy need not equal visual mesh shape.',
     'OrthLib capability', 'R2/R3 cuboid emission and native sprite projection',
     'R0 native damage model; R3 non-cubic and cover damage parity', CLIENT, None),
    ('PIPE-WORLD', PIPE, 'renderBlock', 'public boolean renderBlock(',
     ['Pipe tile/type/material', 'Paint color', 'Visual/blocked connections', 'Render layer', 'Borrowed buffer'], ['Pipe/frame/other-layer/cover vertices'],
     'Capture attributes, side masks and lighting. CUTOUT selects pipe/frame emission; other admitted layers select their overrides; covers retain separate layer policy.',
     'OrthLib capability', 'R2 mesh execution with consumer-defined pipe/material inputs',
     'R3 connection-mask, layer, tint, frame and cover matrix', CLIENT, None),
    ('PIPE-ITEM', PIPE, 'renderItem', 'public void renderItem(',
     ['Represented pipe stack', 'Pipe type/material', 'Native item context'], ['ITEM-format pipe draw'],
     'Item presentation uses fixed north/south connection mask 12, unblocked sides and type thickness. Material color packing remains consumer policy.',
     'consumer helper', 'Consumer geometry selection using R2 item emission',
     'R3 GUI/held/dropped pipe item outputs', CLIENT, None),
    ('PIPE-CONNECTIONS', PIPE, 'renderPipeBlock/renderPipeCube', 'public void renderPipeBlock(',
     ['Directional connection bits', 'Neighbor-size and cover bits', 'Thickness', 'Blocked connections'], ['Open/side faces', 'Connected cuboids', 'Overlays'],
     'Preserve no-connection shape, opposite-only opening, connected cuboids, smaller-neighbor caps and covered-end offset. The cover offset is 0.001.',
     'consumer helper', 'Consumer shape selection composed with R2 face emission',
     'R3 directional connection classes, covers and depth ordering', CLIENT, None),
    ('PIPE-FRAME', PIPE, 'renderFrame', 'private static void renderFrame(',
     ['Frame sprite/tint', 'Cover bits', 'Position', 'Light matrix'], ['Uncovered frame faces'],
     'Use frame bounds 0.001 to 0.999 with material sprite and opaque tint; omit covered faces according to connection bits.',
     'consumer helper', 'Consumer frame selection with R2 transform/UV/light/color inputs',
     'R3 per-face cover occlusion and atlas reload', CLIENT, None),
    ('PIPE-RESTRICTOR', PIPE, 'renderPipeSide', 'protected void renderPipeSide(',
     ['Face orientation', 'Connected/blocked directions', 'Border-map overlays'], ['Base side and oriented restriction overlays'],
     'Map blocked-and-connected directions into face-relative borders and compose the selected overlays after base side layers.',
     'consumer helper', 'Consumer border policy with R2 layered UV/color emission',
     'R3 face orientations and blocked-border combinations', CLIENT, None),
    ('GUI-PROGRAM', GUI, 'createShader/createRawShader/updateRawShader/dispose', 'public void updateRawShader(',
     ['Shader source/location', 'Replacement request', 'Cached GUI lifetime'], ['Usable program or unavailable state', 'Explicit retirement'],
     'Own complete program generations and compile/link intermediates. Failed replacement preserves current generation. Close retires owned handles after active pins drain.',
     'OrthLib capability', 'R1 program resources', 'R1 staging failure, stale borrower and deferred close',
     'Context-thread program operations; consumer owns sources and cache policy.',
     'The inspected caller deletes only its shader and disposes before replacement compile. R1 intentionally provides complete retirement and preserves the old usable generation after staging failure.'),
    ('GUI-UNIFORMS', GUI, 'draw', 'public void draw(double x, double y, int width, int height, Consumer',
     ['GUI rectangle', 'Resolution multiplier', 'Consumer uniform inputs'], ['Shader-backed GUI draw'],
     'Resolution uses scaled width/height. Initialize every active uniform on each use and restore prior program state after normal or exceptional draw.',
     'OrthLib capability', 'R1 complete draw inputs and pinned binding scope', 'R1 default/omitted uniform and nested/exceptional draw fixtures',
     'Context thread; GUI geometry and presentation values remain consumer-owned.',
     'Explicit state restoration replaces unbind-to-zero behavior; per-draw defaults prevent stale optional inputs.'),
    ('FULL-IMAGE', IMAGE, 'renderFullImageInFBO', 'public static Framebuffer renderFullImageInFBO(',
     ['Borrowed framebuffer', 'Shared immutable shader sources', 'Per-draw uniforms'], ['Full-target image draw', 'Same borrowed framebuffer'],
     'Preserve full-image output without owning/deleting the caller framebuffer. Resolution uses framebuffer dimensions and restoration of bindings/viewport is explicit and exception-safe.',
     'OrthLib capability', 'R1 source sharing/binding scope; consumer framebuffer composition', 'R1 two exported consumer workflows with FBO/state assertions',
     'Context thread; framebuffer and dimensions are consumer-owned.',
     'The inspected caller does not restore previous framebuffer/viewport. The replacement host contract makes restoration explicit.'),
    ('COVER-HIT-POLICY', COVER, 'rayTraceCoverableSide/traceCoverSide', 'public static @Nullable EnumFacing traceCoverSide(',
     ['Native/indexed local hit', 'Typed cover/pipe/primary payload', 'Grid placement policy'], ['Consumer-selected cover side or no hit'],
     'Pipe tracing and block retrace are distinct caller routes. Cover/pipe payloads select explicit sides; primary payload may use grid mapping; absent/unknown payload falls back to grid mapping.',
     'consumer helper', 'G1 typed local hits; consumer retains cover/grid priority meaning', 'G1 geometry oracle plus separate owner adapter parity',
     'Common caller; server/client geometry must agree. G1 does not grant a strict nonloading world-read guarantee.', None),
]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('inventory', type=Path)
    args = parser.parse_args()
    inventory = json.loads(args.inventory.read_text())
    consumer = Path(inventory['consumer']['root'])
    rows = []
    for identifier, file, member, anchor, inputs, outputs, behavior, disposition, target, fixture, owner, difference in WORKFLOWS:
        path = consumer / PREFIX / file
        content = path.read_bytes()
        digest = hashlib.sha256(content).hexdigest()
        if inventory['consumer']['allJavaSourceHashes'][PREFIX + file] != digest:
            raise ValueError('Primary workflow source changed: ' + file)
        source = content.decode('utf-8')
        line = source[:source.index(anchor)].count('\n') + 1
        rows.append({'id': identifier, 'consumerHead': inventory['consumer']['head'],
                     'source': {'file': PREFIX + file, 'sha256': digest, 'line': line, 'member': member},
                     'inputs': inputs, 'outputs': outputs, 'requiredBehavior': behavior,
                     'disposition': disposition, 'proposedTarget': target, 'acceptanceFixture': fixture,
                     'ownershipAndThread': owner, 'intentionalDifferences': difference,
                     'proofStatus': 'incomplete', 'semanticReview': 'Source behavior identified; target parity is unproved'})
    target = args.inventory.with_name('primary-workflows.json')
    with target.open('x', encoding='utf-8') as stream:
        stream.write(json.dumps({'schema': 1, 'consumerHead': inventory['consumer']['head'],
                                'scope': 'Manually reviewed primary semantics; no target parity or migration completion claim',
                                'rows': rows}, indent=2) + '\n')
    print(json.dumps({'output': str(target), 'semanticRows': len(rows)}))


if __name__ == '__main__':
    main()
