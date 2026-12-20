## Why

Host integration drafts still assume ProviderSlot, mandatory interaction/terminal lanes, public Services/state components and diagnostic-v1 production. The approved SDK instead requires ordinary contributions, typed proxies, core-owned AttackSession, generic ResourceLibrary and a Host-bound Container over existing App/Shizuku RunHost carriers.

## What Changes

- Host lists AttackDefinition contributions, opens one core AttackSession and renders one selected AttackUiProfile while retaining the Host run button.
- Host binds the globally selected App UID or Shizuku Container only when a run starts; PluginContext and ordinary UI do not receive Container.
- ResourceSelector owns existing/import/provider presentation and persists Provider T through ResourceLibrary before updating core preparation.
- Host maintains per-caller/domain Operation and SINGLE Extension bindings across coexisting plugin versions.
- Host reuses install/classloader/RunHost/logging physical assets while removing old Consumer/ProviderSlot/Service/state/cleanup/semantic-root contracts.
- No mandatory interaction RPC is introduced; advanced KRPC and Desktop Container remain deferred.
- Empty builtin plugin state is valid. The removed diagnostic-v1 module and special production path are not compatibility requirements.
- The first non-empty product vertical is a real bundled Diagnose package delivered together with only the minimum Host foundations it consumes. The first loop uses unified install, a narrow final exact Attack/default-domain record, one managed Document/Provider route, standard Run/overlay UI and App UID final R; richer binding UI, resource routes, logs and Shizuku arrive as later Diagnose-driven increments. Fixture-only packages and v1 special paths cannot satisfy cutover.
- The implemented Host-generalization increment replaced the first loop's Diagnose-named asset/bootstrap/store/panel with a generated bundled archive index, generic runtime state, generic exact per-domain activation record and exact-ref Attack panel. It moves the real Provider into a second installed package and proves caller/domain version selection without adding management UI.
- Exact Attack/domain/bindings are the sole product run authority. The old business catalog/run selector and RunViewModel fallback have been removed; no legacy routing union remains.
- Preserve generic RunHost/IRunHost physical carrier, Binder/PFD/workspace, RPC and logging components used by the current AppUid Container path. The old diagnostic-v1 loader/API/assets/gates and tests serving only those paths have been removed from production.
- Before the new plugin-management UI is wired, complete a UI-independent Host business foundation: a persistent/rebuildable Registry cache, reconciliation facts across installed packages and persisted selections/activations, and a management snapshot that remains readable when runtime activation fails. UI navigation, Compose hosting, overlay presentation and OS shortcuts remain owned by the later UI stream.

## Impact

Implementation status at `f953ab22`: generic Host activation, exact Attack state, legacy business Host removal, independent Provider package and AppUid prepared execution through composite KRPC are implemented. Android Provider product execution, AVD/device, Shizuku, native and Desktop evidence remain `NOT_RUN` or deferred. See the implementation evidence in this change's design.

Current status (2026-12-15): the Diagnose core and independent Provider → committed `ResourceRef` → AppUid flowhost vertical passed 1/1 on the Android 15 AVD. Shizuku, Desktop, real backend execution, external plugin import and cold-restart selection of an existing resource remain `NOT_RUN`.

Business-first refinement baseline (`65d02934`, 2026-12-20): the installation scanner and selection/activation stores exist, but `AppContainer` currently derives its management list from an already-open `PluginHostRuntime`. Consequently an activation failure can hide an otherwise readable installed inventory. The Registry cache, cross-store reconciliation snapshot and runtime-independent management projection described by this change are not yet implemented; this refinement does not authorize production implementation until its review and approval gate closes.
