# R3 C04/C11 actual-world lighting

This profile is registered before native execution. Its 96 cases use actual
WorldClient blocks and light storage through the selected public native block
renderer. Four server-prepared sites combine stone/glowstone centers with
opaque/glass neighborhoods. Cases cover two fresh atlas generations, dark/lit
cache inputs, flat/smooth/automatic dispatch and emissive disabled/enabled,
with body, overlay and arbitrary-attribute facade outputs at each combination.

The fixture explicitly seeds all 125 SKY/BLOCK cache cells in each five-cubed
neighborhood using the public world API. It records these actual cells before
and after rendering. The renderer's 27-cell kernel and glass neighbor-brightness
reads use this recorded shell. The collector independently derives combined
samples, forwarding-seam query order, minimum-light arguments, owner thread,
native route and final per-corner RGB and sky/block coordinates. This qualifies
native behavior against controlled world caches; it does not test natural light
propagation or chunk-worker publication.

Flat RGB/light must match exactly. Smooth RGB/light may differ by one packed
unit: the independent arithmetic review bounds float32 error below .002 color
byte and .001 light coordinate for these fixed vertices. These tolerances are
chosen before observing native output. Each native BLOCK quad is submitted as
the registered two triangles to remove quad-diagonal ambiguity from the pixel
oracle. The collector checks 2,654,208 sheet pixels against declared geometry,
colors and the captured borrowed native 16 by 16 lightmap, with RGB tolerance two
and exact alpha/background. Dark ordinary and emissive outputs must differ as
declared. All pixel inputs are bound to independently checked corner output.

The facade retains its asymmetric source positions, colors, light coordinates,
normals and padding through the native attribute-preserving projection seam.
Inherited native lighting supplies its final output. This does not establish
donor special-lighter, anaglyph or shader-mod parity.

The inventory contains 36 checks, 96 cases, 288 draws and 1,152 vertices;
16 part JSON files and a summary; and 16 sheets at 576 by 288 plus the main menu.
Fresh sprite identity and atlas bounds must change generation after an actual
reload. Four owned plans retire, borrowed native resources remain alive, and
gamma/AO/anaglyph and touched native state are restored. White base textures
isolate lighting; atlas artwork parity remains outside this profile. Source
readiness or a successful build alone does not establish acceptance.
