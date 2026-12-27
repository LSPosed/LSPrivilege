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
                    if (intent.getBooleanExtra("committedStorage", false)) prepareCommittedStorage(root)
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

    private suspend fun prepareCommittedStorage(root: File) {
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
        java.nio.file.Files.write(java.nio.file.Paths.get(release), byteArrayOf(1))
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
