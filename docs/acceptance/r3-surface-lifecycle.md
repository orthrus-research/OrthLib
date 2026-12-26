# R3 C09/C10/C12 surface lifecycle

This profile is registered before native execution. It contains twelve cases,
29 checks, eight scene captures plus the main menu, and one bounded data artifact.
An actual server/client block at (24,12,0) supplies cover state. One real resource
reload separates the two sprite/model generations.

C09 submits seven opaque quads for a base, four frame rails, a border and a cap
with distinct colors and depths. Both near-first and far-first orders run before
and after reload. The independent collector reconstructs every one of the
65,536 RGBA pixels and 65,536 depth samples in the four 128 by 128 captures,
with RGB error at most one, exact alpha and depth error at most 2e-6.
The orthographic image spans -.1 to 1.1, and window depth is .5+Z/20. The
declared Z values are .6, .4, .2 and .05 respectively; the nearest applicable
part wins. Each image has 5,148 background, 3,254 base, 3,874 frame, 2,080 border
and 2,028 cap pixels. Twenty-eight independent 25-pixel patches also bind the
reported samples to the complete image/depth maps. A verified fresh white sprite
object makes generation replacement observable without changing the scene.

C10 captures actual present cover A, changes the world state to absence, then
to distinct immutable cover B. Reusing A's old capture must reject before writes
at both transitions. Newly admitted A/B emit their own exact positions and
attributes; absence deliberately omits the owner-selected cover. Every admission
starts with a nonempty four-vertex sentinel and checks its complete contents.
The pinned native `BufferBuilder.lightmap(32,48)` stores its second argument in
the low short and its first in the high short, giving the exact word 0x00200030.
The stale-atlas case similarly rejects before append after reload. Request and
atlas changes retain distinct typed rejection reasons.

C12 performs actual destroy-stage-six RenderGlobal-to-TESR callbacks before and
after the atlas refresh. Fresh selected collision models, source/destroy sprite
identities and six remapped native collision quads bind each draw.
The post-reload draw waits for an observed ordinary TESR callback from the new
generation before arming stage six, bounded to 1 through 1,200 frames after
reload. Actual callback and arming frames bind this wait in the reader log.
Separate world and diagnostic-composite captures preserve the two hosts' evidence.
Final arbitrary lighting color and donor-specific lighter parity are not claimed.

Private plans have only tracked client TESR and direct-capture readers and are
never published to a chunk model. Old CPU references may survive the generation
change, but stale input is not admitted. All seven plans per actual bake
generation retire only after readers stop and the world is absent. Borrowed
atlas ownership and touched native-state restoration are independently checked.
Build or source readiness alone does not establish native acceptance.
