package org.lsposed.lsprivilege.data.plugin

import android.app.Service
import android.content.ContextWrapper
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*

/** A real secondary Android process, owned exclusively by the Diagnose recovery test. */
class DiagnoseMigrationProcessService : Service() {
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    private val endpoint = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != IBinder.FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
            requireNotNull(reply).writeInt(Process.myPid())
            reply.writeInt(Process.myUid())
            return true
        }
    }

    override fun onBind(intent: Intent): IBinder = endpoint

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!started) {
            started = true
            val root = File(requireNotNull(intent?.getStringExtra("root")))
            work.launch {
                try {
                    if (intent.getBooleanExtra("unpublishedStorage", false))
                        prepareStorage(root, true, intent.getBooleanExtra("preparedStorage", false),
                            intent.getBooleanExtra("beforeLedger", false))
                    else if (intent.getBooleanExtra("committedStorage", false)) prepareStorage(root, false)
                    else prepare(root)
                }
                catch (failure: Throwable) {
                    atomicWrite(root.toPath().resolve("process-error"), failure.stackTraceToString().encodeToByteArray())
                }
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun prepare(root: File) {
        val context = object : ContextWrapper(applicationContext) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store, androidPluginHostCompatibility())
        val distribution = manager.installDistribution(PathPluginArchiveSource(root.resolve("diagnose.zip").toPath(),
            PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
        val (bundle, declaration) = distribution.declarationCatalog.single().bundles.flatMap { bundle ->
            (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
        }.single { (_, declaration) -> declaration.kind == "operation" && declaration.id == "diagnose.run.v1" }
        val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
            declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
        manager.setFeatureGloballyEnabled(installation, true)
        manager.putStandardDomain(StandardDomainRecord("diagnose-process-recovery", ExecutionDomain.APP_UID,
            setOf(installation), caller), 0)
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Recovery test does not execute a Container") })
        val prepared = bootstrap.prepareCaller("diagnose-process-recovery")
        try {
            prepared.runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
            val type = prepared.plan.caller.metadata.serviceType
            val instance = prepared.create(type)
            @Suppress("UNCHECKED_CAST")
            val resourceType = type.getMethod("planResourceType").invoke(instance) as ResourceType<Any>
            val library = type.getMethod("resourceLibrary").invoke(instance) as ResourceLibrary
            val value = requireNotNull(resourceType.codec).decode(
                """{"schemaRevision":1,"displayName":"before process death","checkIds":["app-uid"],"notes":""}""".encodeToByteArray())
            val created = library.create(resourceType, ResourceCreateRequest(value)) as ResourceMutationResult.Committed<Any>
            check(bootstrap.migrateResources(installation, "diagnose.plan-to-legacy").status == PluginMigrationTerminalStatus.COMMITTED)
            val ready = JSONObject().put("id", created.record.ref.id)
                .put("revision", created.record.ref.revision + 1).put("type", created.record.ref.typeId)
                .put("contract", created.record.ref.typeId + ".legacy")
            atomicWrite(root.toPath().resolve("process-ready.json"), ready.toString().encodeToByteArray())
            bootstrap.migrateResources(installation, "diagnose.plan-stale")
            error("The waiting migration unexpectedly returned before process termination")
        } finally {
            prepared.runtime.close()
        }
    }

    private suspend fun prepareStorage(root: File, stopDuringOutput: Boolean, stopBeforeCommit: Boolean = false, beforeLedger: Boolean = false) {
        val context = object : ContextWrapper(applicationContext) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
        val distribution = manager.installDistribution(PathPluginArchiveSource(root.resolve("diagnose.zip").toPath(),
            PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
        val bundle = distribution.declarationCatalog.single().bundles.single()
        val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single {
            it.kind == "operation" && it.id == "diagnose.run.v1"
        }
        val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
            declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
        manager.setFeatureGloballyEnabled(installation, true)
        manager.putStandardDomain(StandardDomainRecord("diagnose-process-recovery", ExecutionDomain.APP_UID,
            setOf(installation), caller), 0)
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No Container expected") })
        val captured = bootstrap.prepareCaller("diagnose-process-recovery")
        val route = captured.plan.providers.single { it.publication.declarationId == "diagnose.version" }
        val operation = captured.runtime.create(route.publication, route.metadata.serviceType)
        check(kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
            operation.javaClass.getMethod("setDomainMarker", String::class.java, kotlin.coroutines.Continuation::class.java)
                .invoke(operation, "before process death", continuation)
        } == Unit)
        val release = operation.javaClass.getMethod("storagePath", String::class.java)
            .invoke(operation, "storage-migration-release") as String
        if (!beforeLedger) java.nio.file.Files.write(java.nio.file.Paths.get(release), byteArrayOf(1))
        if (beforeLedger) {
            val input = operation.javaClass.getMethod("storagePath", String::class.java)
                .invoke(operation, "z-freeze-window.bin") as String
            File(input).outputStream().use { output ->
                val chunk = ByteArray(1024 * 1024)
                repeat(32) { output.write(chunk) }
            }
        }
        if (stopDuringOutput) {
            val environment = PluginRuntimeEnvironment(kotlinx.coroutines.flow.MutableStateFlow("en"),
                { name -> org.apache.logging.log4j.LogManager.getLogger(name) },
                contextRoot = context.noBackupFilesDir.toPath().resolve("plugin-runtime/plugin-context"),
                preferencesStoreFactory = ::androidPluginPreferencesStore)
            val prepare = bootstrap.javaClass.getDeclaredMethod("prepareCaptured",
                PluginManager::class.java, StandardPreparationInput::class.java, PluginRuntimeEnvironment::class.java)
                .apply { isAccessible = true }
            var data: PluginDataRuntime? = null
            val authority = root.walkTopDown().single { it.isFile && it.name == "storage-authority.json" }
            val authorityBefore = authority.readText()
            var permissions: Set<java.nio.file.attribute.PosixFilePermission>? = null
            try {
                val result = manager.migrateStorage(installation, "diagnose-process-recovery", "diagnose.storage-v0-v1",
                    ::androidPluginPreferencesStore, environment.settingsMigrationTimeoutMillis,
                    { input ->
                        val prepared = prepare.invoke(bootstrap, manager, input, environment) as PluginRuntimeSet.Companion.PreparedCaller
                        prepared.runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver)).also { data = it }
                        if (beforeLedger) {
                            atomicWrite(root.toPath().resolve("process-ready.json"), JSONObject()
                                .put("authority", authority.absolutePath).put("authorityBytes", authorityBefore)
                                .put("archive", installation.archiveSha256).put("feature", installation.featureId.toString())
                                .toString().encodeToByteArray())
                            while (!root.resolve("freeze-release").exists()) Thread.sleep(20)
                            return@migrateStorage prepared.runtime
                        }
                        val stop: (Int) -> Unit = { index ->
                            if (stopBeforeCommit && index == 0) {
                                permissions = java.nio.file.Files.getPosixFilePermissions(authority.parentFile.toPath())
                                java.nio.file.Files.setPosixFilePermissions(authority.parentFile.toPath(), setOf(
                                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                                    java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE))
                            } else if (!stopBeforeCommit && index == 1) {
                                val database = root.walkTopDown().single {
                                    it.isFile && it.name == "content.db" && it.parentFile?.name == "migration-objects"
                                }
                                val completed = androidx.sqlite.driver.bundled.BundledSQLiteDriver().open(database.absolutePath).use { db ->
                                    db.prepare("SELECT `key` FROM resource_objects WHERE owner = 'storage-migration-outputs' AND length >= 0").use { query ->
                                        check(query.step()) { "No complete output exists at the second output read" }
                                        query.getText(0)
                                    }
                                }
                                check(database.parentFile.resolve("objects/$completed.object").isFile)
                                val staged = requireNotNull(database.parentFile.resolve("staging").listFiles()).filter { it.isFile }
                                check(staged.isNotEmpty()) { "The next output must have started its staging writer" }
                                val authority = root.walkTopDown().single { it.isFile && it.name == "storage-authority.json" }
                                atomicWrite(root.toPath().resolve("process-ready.json"), JSONObject()
                                    .put("database", database.absolutePath).put("completedOutput", completed)
                                    .put("authority", authority.absolutePath).put("authorityBytes", authority.readText())
                                    .put("archive", installation.archiveSha256).put("feature", installation.featureId.toString())
                                    .toString().encodeToByteArray())
                                java.util.concurrent.CountDownLatch(1).await()
                            }
                        }
                        prepared.plan.caller.metadata.declaredProductType.getField("beforeOutputRead").set(null, stop)
                        prepared.runtime
                    })
                check(stopBeforeCommit && result.status == PluginMigrationTerminalStatus.FAILED &&
                    result.failureCode == "MIGRATION_COMMIT_UNCERTAIN") { "Unexpected migration result: $result" }
            } finally {
                permissions?.let { java.nio.file.Files.setPosixFilePermissions(authority.parentFile.toPath(), it) }
                data?.close()
                captured.runtime.close()
            }
            if (stopBeforeCommit) {
                check(authority.readText() == authorityBefore)
                val ledger = root.resolve("no-backup/plugin-runtime/plugin-state/plugin-migrations")
                    .walkTopDown().filter { it.isFile && it.extension == "json" }.single()
                val pending = JSONObject(ledger.readText())
                check(pending.getString("state") == "PREPARED")
                val outputs = pending.getJSONArray("outputs")
                check(outputs.length() >= 2)
                val database = root.walkTopDown().single {
                    it.isFile && it.name == "content.db" && it.parentFile?.name == "migration-objects"
                }
                for (index in 0 until outputs.length()) {
                    check(database.parentFile.resolve("objects/${outputs.getJSONObject(index).getString("key")}.object").isFile)
                }
                atomicWrite(root.toPath().resolve("process-ready.json"), JSONObject()
                    .put("database", database.absolutePath).put("completedOutput", outputs.getJSONObject(0).getString("key"))
                    .put("authority", authority.absolutePath).put("authorityBytes", authorityBefore)
                    .put("archive", installation.archiveSha256).put("feature", installation.featureId.toString())
                    .toString().encodeToByteArray())
                kotlinx.coroutines.awaitCancellation()
            }
            error("The interrupted Storage migration unexpectedly returned before process termination")
        }
        check(bootstrap.migrateStorage(installation, "diagnose-process-recovery", "diagnose.storage-v0-v1").status ==
            PluginMigrationTerminalStatus.COMMITTED)
        val database = root.walkTopDown().single {
            it.isFile && it.name == "content.db" && it.parentFile?.name == "migration-objects"
        }
        val keys = androidx.sqlite.driver.bundled.BundledSQLiteDriver().open(database.absolutePath).use { connection ->
            connection.prepare("SELECT `key` FROM resource_objects WHERE state = 'PREPARING' AND length >= 0").use { query ->
                buildList { while (query.step()) add(query.getText(0)) }
            }
        }
        check(keys.isNotEmpty()) { "The committed authority must still have unreconciled output content" }
        atomicWrite(root.toPath().resolve("process-ready.json"), JSONObject()
            .put("database", database.absolutePath).put("objects", org.json.JSONArray(keys)).toString().encodeToByteArray())
        // The controller kills this actual process before any new Host opens and reconciles its content.
        try { kotlinx.coroutines.awaitCancellation() } finally { captured.runtime.close() }
    }

    override fun onDestroy() {
        work.cancel()
        super.onDestroy()
    }
}
