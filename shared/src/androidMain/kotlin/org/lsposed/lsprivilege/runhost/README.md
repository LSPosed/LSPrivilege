# RunHost

The current RunHost boundary is the one-shot Android execution and logging carrier used by the Android launcher. The
`IRunHost` Binder contract retains transaction 6 `requestClose`, transaction 7 `openKrpcEndpoint`, transaction 8
`prepareExecution`, and the fixed `destroy` transaction. The former callback, request, start, snapshot, cancel, and
their parcel codecs have been removed.

`AppUidRunHostService` remains the non-exported `:flowhost` entry. It delegates physical execution preparation to
`RunHostSession`, owns service/process exit, and closes decoded inputs on rejected calls. The Android launcher supplies
one composite KRPC owner for logging and execution; cancellation travels as a cooperative KRPC command.
Its Shizuku binding uses the standard UserService API and the same preparation/session implementation, with a
shell-owned materialization root and an explicit UID/domain check. The real Diagnose frozen-payload gate passed on Mondrian at shell UID 2000, including returned snapshots read after worker exit. Captured Settings/Storage retain their original paths and open/check filesystem services on actual use, so merely restoring a logger does not open those directories; capturing an App-private
path does not grant shell access. Android now places Settings/Storage under its app-specific external `plugin-state` directory and keeps MultiProcessDataStore; Resource and code material roots stay private. Each captured graph carries the exact state root and a shared temporary parent owned by its original Host material retention. Workers borrow this parent for new Contexts and never delete the Host-owned parent at run end.
If binding throws synchronously, the launcher attempts the public non-removing unbind API and retains cleanup failures
as suppressed exceptions. Shizuku API 13.1.5 may itself fail before clearing its private connection cache after binder
death; this branch does not claim guaranteed cache cleanup in that condition.

`RunHostBinderEndpoint` checks the actual Parcel size, requires read-only regular-file descriptors, duplicates each
descriptor before borrowing it, and closes both received and owned descriptors at their respective call boundaries.
The session verifies the physical descriptor, copies inputs into an owned workspace, and binds execution to the same
KRPC logging session. `requestClose` closes the execution workspace and logging transport, including when logging was
opened but physical preparation failed; framework destroy is authorized only after all preparation borrows, workspace
owners, and logging close work are quiescent.

`RunHostCode` and `RunHostIdentity` are the small shared wire primitives. Lifecycle reports, callback snapshots, the
former general-purpose controller, legacy request freezer, and v1 plugin loader are retired. Root-script plan preview
continues through `ProductRootScriptPlanMapper` and product-specific plan inputs.

Physical worker caller materials are created inside the existing run workspace and removed with it. After confirmed worker death, the original run handle removes the exact workspace if close completion was not confirmed. App UID uses the same local materializer; Shizuku briefly binds the same UserService and calls the existing idempotent requestClose before destroy/unbind. Pending close acceptance is not treated as deletion confirmation. No staging scan, new RPC, or background cleanup owner is added.
Mondrian Diagnose also verified cancellation and launcher close while the log consumer stays paused, and client
process death after the actual terminal arrives but before log drain completes: the shell worker PID disappears
and the run leaves no new workspace/material directory. A separate real Diagnose shared-directory check passed on Mondrian: atomic cross-process settings updates, file locking, mmap/native writes/rename, cache/temporary access, domain isolation, and newly constructed worker Contexts. Its returned temporary path remains readable after worker exit. This does not grant access to arbitrary App-private storage or establish external storage permissions on every device.
