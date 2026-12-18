# R3 C13 native item transparency

This profile is registered before its first native launch. It uses the exact
platform lock and installed SRG qualification harness. It adds fixture code and
collector evidence; it does not change a production API.

Thirty-two direct native baked-item draws cover both values of the inherited
emissive-item switch, all-unlit and alternating diffuse lighting layouts, two
explicit consumer quad orders, opposite Y-axis views, and enabled/disabled depth
writes. The native `RenderItem.renderItem(stack, model)` call owns all emission.
The fixture records the seven model bucket queries and four actual quad appends
from `LightUtil.renderQuadColor`, including buffer positions and caller stacks.
The emissive branch must retain order while splitting alternating lighting into
two segments. The fallback branch appends the same model order into one buffer.
Neither branch promises camera sorting.

The red rectangle is X=.05–.7, Y=.2–.8, Z=.25 with RGBA (240,32,16,128).
The blue rectangle is X=.3–.95, Y=.2–.8, Z=.75 with RGBA (16,64,240,192).
Each has both windings; enabled back-face culling admits one face per view.
Native ITEM positions, colors, normals, bounded UVs and unchanged source words
are checked independently. View projection is orthographic ±.6 in X/Y and ±2
in Z at 160×160; the native item renderer applies its half-block translation.

Depth testing uses LEQUAL with clear depth 1. RGB blending uses SRC_ALPHA and
ONE_MINUS_SRC_ALPHA; separate alpha blending uses ONE and ZERO. All four factors
are explicitly initialized and observed at each append. The clear RGBA value is
(16,32,48,255). The collector calculates per-fragment depth admission and each
sequential blend independently. It checks every pixel except fixed .015-world-
unit neighborhoods around rectangle edges, with a maximum channel error of 2
for native fixed-point blending. It also checks the center depth readback within
1e-6. No tolerance is selected from run output.

Textures are disabled. When native diffuse segments enable fixed-function
lighting, white global ambient, disabled lights and vertex color material
preserve the declared colors. This isolates traversal/blend/depth; it does not
qualify texture parity or arbitrary lighting configurations.

Each draw restores touched host state, lighting, client arrays and the emissive
setting, deletes owned framebuffer/depth/texture objects, and retires its CPU
plan while keeping the borrowed atlas alive. Each is followed by an ordinary
stone item whose pixels must exactly match the pristine baseline. The registered
inventory contains 22 checks, 32 cases, 66 captures and one data artifact.
Independent collection, not a successful build or producer flag, establishes
acceptance. Actual GUI/held/dropped dispatch is covered separately by the initial
items profile and C08; these C13 draws use a controlled direct native FBO host.
