## Why

The approved package/module/dependency foundation remains the architecture baseline, but the unpublished v2 SDK still exposes Host execution machinery and retains superseded Consumer, public Service/Repository, aggregate exact-content identity, cleanup-fact and carrier-recovery concepts. The current user-approved contraction keeps the real A/B/C plugin journeys while reducing the author-facing contract to ordinary extension points, one `@Contribution` form, typed Operations, Providers and contract-owned resources.

## What Changes

- Keep trusted Plugin installation, fixed PluginSet, Content Modules, ordinary typed extension points, generated Operation proxies, Providers, ResourceLibrary/ArtifactStore, KSP, plugin-owned native execution and Host-owned physical storage. Do not restore public Service, Repository/Source or role-enum abstractions.
- Replace the unpublished `Consumer` business role with an ordinary `AttackDefinition` contribution that associates typed parameters/UI with one ordinary root Operation. Host owns the shared task shell, source selection, Run button, AttackRun, outer retry, Session and product terminal.
- Make one typed `Q` the complete and only business input: plugin parameters, Configuration/Artifact refs, Payload and Finish are assembled once and processed by one generated binding. No Host envelope or second ref authority exists.
- Split the SDK into Public Core, Public Advanced, Generated SPI and Host Internal. Operation value/wire, dispatcher, binder, Registry, frozen resources, facts, storage transaction and transport details are not ordinary author APIs.
- Remove aggregate `semanticContentRoot` and every propagation of aggregate exact-content identity. Per-file `files[].sha256` remains an installation/workspace integrity check and is not an identity.
- Remove `RunCleanupFact`, per-owner cleanup RPC/assertion/verdict and cleanup-based rewriting of a returned Operation outcome. Plugin domain cleanup remains inside the Operation; Host runtime cleanup is best-effort/logged internal work.
- Keep `org.apache.logging.log4j.Logger` as the SDK logger. Stop and progress use narrow high-level entries; plugin-owned Continue/Stop UI remains local business logic; RPC/AIDL/kotlinx-rpc remain Host internal.
- Host loss target behavior is worker-local detection, plugin safe stop/domain cleanup and worker exit. Host recovery, reconnect, force-kill orchestration, external death-owner protocols and restart slot fences are not part of this target. Desktop remains a later TODO and does not block Android.
- Keep the real bundled Diagnose product as the first runnable SDK/Host vertical and an ongoing regression consumer. It may progressively consume new capabilities, but its call sites no longer authorize or bound the Host architecture: `complete-plugin-host-non-ui` owns completion of the full Android Host non-UI foundation before Host UI resumes.
- Preserve the product-neutral Host seams already proved by that vertical: a generated bundled archive index, generic bootstrap/runtime, exact per-domain activation and exact-ref Attack opening. The independently installed Diagnose Provider remains cross-plugin/version-binding evidence, not a requirement that every later Host capability first appear in Diagnose.
- Make the exact Attack/domain/binding record the sole product run authority. The old business catalog/run selector and RunViewModel fallback, plus the retired diagnostic-v1 loader/API/assets/gates and tests serving those paths, have been removed. Keep generic RunHost/IRunHost physical carrier, Binder/PFD/workspace, RPC and logging infrastructure only where the current Container path uses it.

## Impact

The `f953ab22` and 2026-12-15 vertical results are historical implementation evidence only. Current execution status and remaining Host non-UI work are owned by `complete-plugin-host-non-ui` and its `gl-c84` Beads graph; they must not be inferred from whether Diagnose already consumes a surface. Desktop and real backend success retain their separate evidence gates.
