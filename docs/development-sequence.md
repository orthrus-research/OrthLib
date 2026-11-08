# Consumer infrastructure sequence

This completed sequence describes the 0.3.0-dev historical baseline. The
[master plan 2](master-plan-2.md) pins Java 26, latest CleanroomMC and supplied
LWJGL 3.x and defines the next milestones. Its P0 checkpoint refreshes
the platform before these earlier results can qualify new artifacts.

The authorized development order is presentation integration, resource/task
lifetimes, then bounded versioned data loading and migration. Diagnostics,
examples and focused verification accompany each stage.

All three stages are implemented in 0.3.0-dev. The
[validation report](consumer-infrastructure-validation.md) records the completed
build, standalone and isolated native checks with their artifact boundaries.

1. Deliver a separately packaged adapter for exact CleanroomMC MUI 3.1.6 and a
   Minecraft image-validation backend. Retained bindings must observe reloads,
   preserve native fallbacks and respect provider leases and client threads.
   Qualify open-panel reload, resize and repeated disposal in a fresh isolated
   Cleanroom client. Keep MUI external and absent from core/root artifacts.
2. Add explicit resource scopes and latest-request admission, reusing guarded
   ownership. Executors, worker results, cancellation cooperation and application
   mutation remain consumer-owned. No global scheduler or thread pool.
3. Add bounded raw loading, explicit version migration and file replacement with
   documented publication/failure semantics. Consumers own schemas, parsers,
   storage policy and application state; reading never silently rewrites files.

Signal rework, consumer migrations, publishing and full-pack qualification are
separate work. Riven/Cubature were candidate consumers with a different runtime
baseline, not qualified integrations. This completed sequence used Java 25 and
Cleanroom 0.7.12-alpha; build and JVM tests are distinct from native checks.
