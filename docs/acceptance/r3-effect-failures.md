# R3 C14 effect-stage exception cleanup

This independent profile is registered before its first native launch. It uses
the exact platform lock and installed SRG harness. The graph is consumer fixture
code using OrthLib program resources and public LWJGL calls; it adds no production
graph API and makes no donor-effect parity claim.

The four ordered cases inject an exception after binding an intermediate target,
run an immediate successful graph, inject after drawing its first stage, then run
another successful graph. Each graph owns two 24 by 16 texture/framebuffer pairs
and two programs. A borrowed source and a separate sentinel framebuffer remain
alive throughout all four cases. The caller deliberately binds different read
and draw targets, a nondefault viewport, a live program and distinct textures on
units zero and one.

The first shader swizzles source RGBA to BRGA. The second inverts RGB and preserves
alpha. The source has R=7x+3y, G=11y+2x, B=(13x+17y) modulo 256 and A=255, with
bottom-left row ordering. The independent collector computes every stage's
channels with a preregistered tolerance of one, checks native array hashes, and
checks both successful PNGs with the vertical row conversion. The first failure
must expose untouched target pixels (19,37,83,255); the second must expose the
completed swizzle. No tolerance is selected from observed output.

Each unwind immediately restores the recorded read/draw framebuffer, viewport,
program, texture bindings and touched raster/matrix/transfer state. Borrowed
source and sentinel pixels must be unchanged, with NEAREST filtering and
CLAMP_TO_EDGE wrapping preserved. Each graph's programs must pass from live to
queued to explicitly drained retirement, and both owned target pairs must be
deleted before the next graph. The caller subsequently retires its own program
and two targets and restores world state. The total is nine programs, eighteen
shaders and ten texture/framebuffer pairs, with no abandonment or deletion failure.

The registered inventory is 35 checks, four cases, three captures and one data
artifact. Acceptance requires fresh native execution and independent collection.
Shader compile/link failure and notified context loss remain the separate R1
proofs; these cases qualify exceptions in this declared two-stage graph.

The common installed fixture pauses native world updates during shutdown,
requests integrated-server stop on its owner, closes the local channel after
server stop, and posts a marker from that channel's event loop into the client
task queue. World release follows that marker. This keeps queued chunk callbacks
attached to their live world and avoids racing a stopped server's task queue.
The receipt records both owner threads and the distinct close/release frames;
unhandled runtime errors still reject qualification regardless of process exit.
