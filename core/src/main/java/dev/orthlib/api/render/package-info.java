/**
 * The render interface, version 1.2, without Minecraft, Forge, GL or loader types. A mod declares terrain layers with
 * a role and a fallback game layer, defines bloom kinds and contributes emissive geometry; one renderer implements
 * {@link dev.orthlib.api.render.RenderProvider} and draws them. The {@link dev.orthlib.api.render.RenderRegistry}
 * admits declarations on its owner's thread, answers a full limit with a typed outcome, publishes immutable,
 * generation-numbered snapshots read on any thread and returns identity-safe leases. A
 * {@link dev.orthlib.api.render.RuleRegistry} does the same for declared rules; it is OrthLib's own machinery, public
 * only because its packages need it, and not part of the interface mods build against. Consumers keep their effect
 * policy and the provider its passes, framebuffers and programs; this package holds neither. The client entry, with
 * the Minecraft types, the absence answers and the drawing of contributions where no provider draws them, is
 * {@code dev.orthlib.client.render.RenderInterface}.
 *
 * <p>Version 1.2 is not final until the first OrthLib release that names it. After that release, additions only.
 *
 * <p>Binary stability within major version 1: open-ended sets are final classes of constants
 * ({@link dev.orthlib.api.render.RenderCapability}), not enums; the version and limits are methods, not constants
 * copied into callers; records keep their components. An enum constant added in a minor version comes under a
 * capability, and no provider is handed a value whose capability it did not state.
 */
@org.jspecify.annotations.NullMarked
package dev.orthlib.api.render;
