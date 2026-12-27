# Absolute-time animation sampling

A guide mod needs camera and annotation-opacity samples that can be evaluated after
arbitrary seeks without advancing a global clock or replaying callbacks. MUI
already supplies easing curves and elapsed-time UI animators. Its GUI-driven
animator lifecycle does not supply this pure value-track contract.

`dev.orthlib.api.animation.SampledTrack<T>` retains ordered keys and a pure
interpolator. Times use consumer-defined units; values and returned samples must
be immutable. Key lists are detached. Equal-time keys are all kept
(`keys()` returns them in input order) and form a step: at and after a duplicated
time the value is the last duplicate's; just before it the track interpolates toward
the first duplicate's value using the first duplicate's curve (later duplicates'
curves are ignored). Keys (0,0),(10,100),(10,0),(20,0) sample to ~95 at 9.5, ~99.9 at
9.99 and 0 at 10. Behaviour change: earlier versions kept only the last duplicate.
Endpoint samples hold, and non-finite times or curve progress outside
`[0, 1]` fail. Curves belong to incoming segments, so the first key's curve is never evaluated.
`Key` equality is component-wise; curves compare by identity, so only keys using the
default linear curve (or sharing one curve instance) can be equal.
Curves are supplied by consumers;
OrthLib introduces no easing catalog, event manager or platform dependency.

The guide mod supplies camera types, its MUI curve binding, lesson clock,
annotation schema, cue policy and rendering. Core contains no Minecraft, MUI or
GL types. The sampler is independently authored; GuideNH remains reference material.
