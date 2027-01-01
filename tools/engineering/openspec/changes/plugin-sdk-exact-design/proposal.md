## Why

The unpublished v2 draft still exposes OperationClient/Executor, public Service and state components, ProviderSlot, a mandatory interaction lane and configuration-specific ownership machinery. Those concepts conflict with the user-approved model in which trusted plugins use generated typed proxies, ordinary extension interfaces, core-owned AttackSession, Host-bound Container and a generic Resource Library.

## What Changes

- Replace author-facing OperationClient/Executor/Catalog with generated typed proxies that preserve ordinary and suspend signatures.
- Make an annotated interface the Extension Point and use one @Contribution form for implementations and explicit factories.
- Define PluginContext around Operations, Extensions, ResourceLibrary, ArtifactStore, PluginStorage, PluginFiles, scoped DataStore and Log4j2; Container is intentionally absent.
- Define AttackDefinition/AttackSession and AttackUiProfile. Host owns the run button and binds App/Shizuku Container; the core plugin owns Q, attack orchestration and final R presentation.
- Replace ProviderSlot and configuration-specific sessions with ResourceProvider<T> plus ResourceSelector<T>; Provider only publishes T and Selector persists it before updating preparation.
- Use HOCON plugin.conf per independently installable plugin inside a .glplugin.zip group. files[] is the per-plugin payload authority with open usage, optional target conditions and optional SHA-256.
- Remove public Service, PluginStateComponent/PersistentStateStore, RunCleanupFact, aggregate semanticContentRoot and the SDK-wide interaction lane from the target.
- Keep trusted-plugin freedom for JNA/JNI/native, standard Compose Multiplatform UI, recommended-but-optional Fluent, and Log4j2 with worker RPC/native bridges.
- Use the real product-shipped bundled Diagnose as the first vertical consumer and continuing regression tester. Its runnable Attack/session, typed Document/Library commit, Provider, App UID Container bootstrap, worker-local root/provider Operation dispatch and final R prove one real loop, but do not gate SDK or Host capability availability. The full Android Host non-UI foundation is completed under `complete-plugin-host-non-ui` before Host UI resumes; Diagnose may adopt those capabilities incrementally and remains runnable without native or elevated privilege.

## Impact

The `f953ab22` and 2026-12-15 vertical results remain historical evidence. Current SDK/Host completion status is tracked by `complete-plugin-host-non-ui` and the `gl-c84` Beads graph; a Diagnose consumer result must not be used to declare an unconsumed SDK surface absent or deferred. Historic v1/v2 names in this change identify design lineage, not current API/package generations.
