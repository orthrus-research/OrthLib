# Absolute-time animation sampling

GuideGTR needs camera and annotation-opacity samples that can be evaluated after
arbitrary seeks without advancing a global clock or replaying callbacks. MUI
already supplies easing curves and elapsed-time UI animators. Its GUI-driven
animator lifecycle does not supply this pure value-track contract.

`dev.orthlib.api.animation.SampledTrack<T>` retains ordered keys and a pure
interpolator. Times use consumer-defined units; values and returned samples must
be immutable. Key lists are detached. Equal-time keys resolve to the last input
value, endpoint samples hold, and non-finite times or curve progress outside
`[0, 1]` fail. Curves belong to incoming segments and are supplied by consumers;
OrthLib introduces no easing catalog, event manager or platform dependency.

GuideGTR supplies camera types, its MUI curve binding, lesson clock, annotation
schema, cue policy and rendering. Core contains no Minecraft, MUI or GL types.
The sampler is independently authored; GuideNH remains reference material.
