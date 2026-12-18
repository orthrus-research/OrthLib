# R3 supplied geometry composition

This profile registers C01/C02/C03/C05/C06 before its first native launch. It
uses the pinned Java 26/Cleanroom target, immutable OrthLib definitions and
inherited native ITEM baking and BLOCK lighting/append APIs. Consumer policy
is supplied as explicit fixture inputs; owner state production is separate.

The inventory is 304 cases: 36 side/front aligned overlays, 48 front/up/extended
multiblock compositions, six miner lengths/origins, twelve unit/nonunit six-face
checker inputs, twelve replacement/multiplication controls, and 190 scaled
turbine, tank-fluid, shell and admission inputs. Each pass retains its source
definition, native ITEM words, ordered BLOCK output, buffer offsets and arrays
before/after draw and retirement. All appends use a finite dark native view with
diffuse lighting disabled. Explicit full-light passes must retain packed light
0x00f000f0; ordinary passes must retain zero. This does not close C04 real-world
lighting or C11 facade lighting.

Aligned overlays use independently derived axis rotations for six sides by six
fronts. Extended multiblocks retain base-first order and rotate later overlays
about the front axis, including the DOWN/Z-up half turn. Miners draw a DOWN
inlet followed by lengths 0, 1 or 3 of .25–.75 lateral segments, translating Y
down by one cumulatively, at zero and nonzero origins. Source transforms,
vertices, normals, attached UVs and emitted order must all agree.

Turbines exercise six directions, threefold tangent scaling, normal offset,
base/rotor enable choices, white full-light background and explicit rotor
material selection. The selected historical multiplier-slot behavior is an
input choice; it is not modeled as blind paint×rotor multiplication. Separate
nonwhite color controls distinguish replacement and floor-div255 multiplication
at zero, fractional and full alpha. Every color operation is followed by an
unrelated white pass and independent output checks.

Tank cases cover six fronts, gas/liquid, empty/half/full/overfill, missing/config
guards, shell/glass/rim geometry and layer/side-mask admission. Requested faces
and counts remain distinct from admitted passes. Unbound, matching and
mismatched layer inputs are explicit, including inset-face admission. Actual
fluid providers, owner state changes and invalidation policy remain owner work.

Four native BLOCK contact sheets contain 120 tiles at 128×128: aligned 6×6,
multiblock 8×6, unit/nonunit checker 6×2, and color controls 2×12. Aligned and
multiblock sheets show the selected overlay pass. The checker is 16×16 with
four asymmetric colors and a white one-texel border. The independent collector
checks projected geometry, UV orientation (including mirrored nonunit DOWN V),
checker quadrants, edge markers and unassociated color/alpha bytes. It excludes
only fixed .01-world-unit geometric-edge neighborhoods and .03-texel sampling
boundaries. Maximum RGBA error is 1; each tile requires at least 10,000 checked
pixels, and complete unit faces require over 100 checked white edge pixels.
Color capture uses disabled alpha test/blending and copies bytes without image
compositing, so zero-alpha RGB remains observable.

Native host state and client/attribute stacks must restore. Private framebuffers,
depth buffers and textures retire. Each native append plan closes while its
borrowed quad words remain unchanged; the native atlas remains live. The profile
contains 27 checks, 304 cases, five captures and ten bounded JSON artifacts.
Collection must pass independently of producer flags and build status. Artwork
parity, real-world lighting, consumer migration and full R3 closure are excluded.
