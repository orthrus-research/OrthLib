# R3 C07 native tile callback failures

This profile is registered before native execution. Four cases inject after
ordinary body staging, ordinary cover staging, FastTESR body staging and FastTESR
cover staging immediately before borrowed-buffer append. Failure calls use the
public native tile dispatcher after world rendering. The actual dispatcher wraps
the injected exception; the fixture catches and identifies that wrapper. These
are explicit dispatcher calls, with separately witnessed automatic recovery.

A registered prefix tile seeds the native batch with 24 vertices. The collector
checks its complete packed words before and after each failure and verifies that
the native batch consumes them. The failing renderer discards its own staging;
no partial body or cover reaches the borrowed batch. Ordinary and FastTESR
routes retain separate identities, native caller stacks, positions, light reads,
generation inputs and owned-buffer contents. Raw GL, client-array and native
batch-lighting snapshots bind restoration of the state touched by this fixture.
This does not create a transactional native-renderer API.

After one successful automatic warmup frame, each injected failure must be
followed by the exact next automatic RenderGlobal frame containing both
ordinary and FastTESR callbacks. Later frames cannot replace a failed recovery.
The collector independently reconstructs geometry, native transforms, append
positions and batch consumption, with geometry/UV tolerance 2e-6. Four projected 5 by 5 pixel patches per frame
check the actual body and cover output from each renderer. At least 21 pixels
per patch must match its independently declared material color under the
preregistered native-light scale .3 to 1.1, RGB residual at most 16, alpha at
least 250. Patch coordinates and reported pixels must agree with the PNG; patch
regions may not overlap. Lighting arithmetic is qualified separately by C04/C11.

The registered inventory is 53 checks, four cases, four world recovery captures
plus the main menu, and one data artifact. Close disables recording and callback
emission; CPU plans remain alive until native world readers stop. All plans then
retire and the borrowed atlas remains alive. Acceptance requires the exact
aggregate build and independently collected installed run. Owner registration,
cover policy and migration remain outside this consumer fixture.
