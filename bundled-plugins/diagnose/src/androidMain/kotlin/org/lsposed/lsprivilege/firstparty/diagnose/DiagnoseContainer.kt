package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ExportWriteResult
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ExportSink
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource
import android.os.Process
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import java.nio.file.Files
import kotlin.reflect.typeOf
import kotlin.reflect.full.createType
import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.Exporter
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.channels.Channel
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.container", domains = [ExecutionDomain.APP_UID])
class DiagnoseContainer {
    suspend fun prepareStaticEnvironment() {
        PluginEnv.module.settings.edit { it[stringPreferencesKey("diagnose.domain.marker")] = "static" }
        Files.write(PluginEnv.module.storage.resolveData("domain-marker.txt"), "static".encodeToByteArray())
    }

    suspend fun verifyStaticEnvironment(container: Container): List<Int> {
        val host = Process.myPid()
        val block = captureStaticEnvironment("static")
        check(block.javaClass.declaredFields.none { PluginContext::class.java.isAssignableFrom(it.type) ||
            PluginModule::class.java.isAssignableFrom(it.type) })
        val result = container.execute(block)
        check(result[0] == PluginEnv.context.plugin.release.versionCode.toString())
        check(result[1] == PluginEnv.module.identity.moduleId)
        check(result[2] == PluginEnv.module.identity.plugin.release.toString())
        check(result[3] == PluginEnv.module.storage.dataRoot.toString())
        check(result[4] == PluginEnv.module.storage.temporaryRoot.toString())
        return listOf(host, result[5].toInt())
    }

    fun captureStaticEnvironment(marker: String): suspend () -> List<String> = {
        val module = PluginEnv.module
        check(module.settings.data.first()[stringPreferencesKey("diagnose.domain.marker")] == marker)
        check(Files.readAllBytes(module.storage.resolveData("domain-marker.txt")).decodeToString() == marker)
        val source = PluginEnv.context.files.open("diagnose.fixture") as PluginFileOpenResult.Found
        val bytes = source.source.use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val count = input.read(buffer, 0, buffer.size)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            output.toByteArray().decodeToString().trim()
        }
        check(bytes == "diagnose-context-services")
        val type = ResourceType.of<DiagnoseContainerDocument>("diagnose.container.document")
        val result = PluginEnv.context.resourceLibrary.create(type,
            ResourceCreateRequest(DiagnoseContainerDocument("static-environment", Process.myPid())))
        check(result is ResourceMutationResult.Committed) { "$result" }
        check(PluginEnv.context.resourceLibrary.delete(result.record.ref, result.record.ref.revision) == ResourceDeleteResult.Deleted)
        listOf(PluginEnv.context.plugin.release.versionCode.toString(), module.identity.moduleId, module.identity.plugin.release.toString(),
            module.storage.dataRoot.toString(), module.storage.temporaryRoot.toString(), Process.myPid().toString())
    }

    fun newTransferProbe(token: String): Any = DiagnoseTransferProbe(token)

    fun resetTransferObject() = DiagnoseTransferSingleton.reset()

    fun transferObjectFacts(): List<Int> = listOf(System.identityHashCode(DiagnoseTransferSingleton), DiagnoseTransferSingleton.calls)

    suspend fun verifyTransfer(container: Container, probe: Any, wait: Boolean): List<String> {
        val original = probe as DiagnoseTransferProbe
        return container.execute {
            val result = original.work(wait)
            if (wait) result else result + DiagnoseTransferSingleton.report()
        }
    }

    suspend fun verifyThreadTransfer(container: Container, probe: Any, wait: Boolean): List<String> {
        val original = probe as DiagnoseTransferProbe
        return container.execute {
            onDiagnoseTransferThread {
                original.work(wait) + DiagnoseTransferSingleton.report() + Thread.currentThread().name
            }
        }
    }

    suspend fun verifyEndedTransfer(container: Container, probe: Any, signalPath: String, reportPath: String): Int {
        val original = probe as DiagnoseTransferProbe
        return container.execute {
            retainDiagnoseTransferReceiver(original, signalPath, reportPath)
            android.os.Process.myPid()
        }
    }

    suspend fun checkSharedDirectoryIsolation() {
        check(PluginEnv.module.settings.data.first()[androidx.datastore.preferences.core.intPreferencesKey("shared.count")] == null)
        check(!Files.exists(PluginEnv.module.storage.resolveData("shared-final.bin")))
    }

    suspend fun checkNewSharedContext(expectedDataRoot: String) {
        check(PluginEnv.module.storage.dataRoot.toString() == expectedDataRoot)
        PluginEnv.module.settings.data.first { it[androidx.datastore.preferences.core.intPreferencesKey("shared.count")] == 80 }
        check(Files.readAllBytes(PluginEnv.module.storage.resolveData("shared-final.bin")).decodeToString() == "SHst")
        val temporary = PluginEnv.module.storage.resolveTemporary("worker-new-context.txt")
        Files.write(temporary, "new-context".encodeToByteArray())
        PluginEnv.module.settings.edit { it[stringPreferencesKey("shared.workerTemporary")] = temporary.toString() }
    }

    suspend fun verifySharedDirectory(container: Container): List<Int> = coroutineScope {
        val settings = PluginEnv.module.settings
        val storage = PluginEnv.module.storage
        val operations = PluginEnv.context.operations
        val count = androidx.datastore.preferences.core.intPreferencesKey("shared.count")
        val ready = androidx.datastore.preferences.core.booleanPreferencesKey("shared.ready")
        val start = androidx.datastore.preferences.core.booleanPreferencesKey("shared.start")
        settings.edit { it[count] = 0; it[ready] = false; it[start] = false }
        val path = storage.resolveData("shared.bin")
        Files.write(path, "host".encodeToByteArray())
        Files.write(storage.resolveCache("shared-cache.txt"), "cache".encodeToByteArray())
        Files.write(storage.resolveTemporary("shared-temporary.txt"), "temporary".encodeToByteArray())
        val capturedPath = path.toString()
        val host = Process.myPid()
        java.io.RandomAccessFile(path.toFile(), "rw").use { file ->
            val lock = file.channel.lock()
            try {
                val worker = async {
                    container.execute {
                        check(Process.myUid() == 2000)
                        // Preserve the OS errno: Files.isDirectory otherwise collapses denial into false.
                        android.system.Os.stat(capturedPath)
                        val current = storage.resolveData("shared.bin")
                        check(Files.readAllBytes(current).decodeToString() == "host")
                        check(Files.readAllBytes(storage.resolveCache("shared-cache.txt")).decodeToString() == "cache")
                        check(Files.readAllBytes(storage.resolveTemporary("shared-temporary.txt")).decodeToString() == "temporary")
                        java.io.RandomAccessFile(current.toFile(), "rw").use { shared ->
                            val unexpected = shared.channel.tryLock()
                            unexpected?.release()
                            check(unexpected == null) { "App and shell did not share the file lock" }
                        }
                        settings.edit { it[ready] = true }
                        settings.data.first { it[start] == true }
                        repeat(40) { settings.edit { it[count] = (it[count] ?: 0) + 1 }; delay(1) }
                        java.io.RandomAccessFile(current.toFile(), "rw").use { shared ->
                            shared.channel.lock().use {
                                shared.channel.map(java.nio.channels.FileChannel.MapMode.READ_WRITE, 0, 4).apply {
                                    put(0, 'S'.code.toByte()); force()
                                }
                            }
                        }
                        val fd = android.system.Os.open(current.toString(), android.system.OsConstants.O_RDWR, 0)
                        try {
                            android.system.Os.lseek(fd, 1, android.system.OsConstants.SEEK_SET)
                            android.system.Os.write(fd, byteArrayOf('H'.code.toByte()), 0, 1)
                            android.system.Os.fsync(fd)
                        } finally { android.system.Os.close(fd) }
                        Files.move(current, storage.resolveData("shared-final.bin"), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                        operations.resolve<DiagnoseContainer>().checkNewSharedContext(storage.dataRoot.toString())
                        listOf(Process.myPid(), Process.myUid())
                    }
                }
                settings.data.first { it[ready] == true }
                lock.release()
                settings.edit { it[start] = true }
                repeat(40) { settings.edit { it[count] = (it[count] ?: 0) + 1 }; delay(1) }
                val identity = worker.await()
                check(settings.data.first { it[count] == 80 }[count] == 80)
                check(Files.readAllBytes(storage.resolveData("shared-final.bin")).decodeToString() == "SHst")
                val workerTemporary = requireNotNull(settings.data.first()[stringPreferencesKey("shared.workerTemporary")])
                check(Files.readAllBytes(java.nio.file.Paths.get(workerTemporary)).decodeToString() == "new-context")
                check(identity[0] != host)
                listOf(host, identity[0], identity[1])
            } finally { if (lock.isValid) lock.release() }
        }
    }

    suspend fun verifyKrpcSlowConsumer(container: Container): List<Int> = verifyKrpcConsumer(container, false)

    suspend fun verifyKrpcWaitingConsumer(container: Container): List<Int> = verifyKrpcConsumer(container, true)

    private suspend fun verifyKrpcConsumer(container: Container, waitForCancellation: Boolean): List<Int> {
        val host = Process.myPid()
        val worker = container.execute {
            val logger = PluginEnv.module.logger("container-krpc-consumer")
            logger.info("Diagnose kRPC identity {} {}", Process.myPid(), Process.myUid())
            // Exceeds the kRPC window while staying below the existing worker log buffer.
            repeat(160) { logger.info("Diagnose kRPC consumer {}", it) }
            if (waitForCancellation) kotlinx.coroutines.awaitCancellation()
            Process.myPid()
        }
        check(worker != host)
        return listOf(host, worker)
    }

    suspend fun verifyBlockedLogWriter(container: Container): List<Int> {
        val host = Process.myPid()
        val worker = container.execute {
            val logger = PluginEnv.module.logger("container-blocked-writer")
            repeat(2_048) { logger.info("Diagnose blocked writer {}", it) }
            Process.myPid()
        }
        check(worker != host)
        return listOf(host, worker)
    }

    suspend fun verifyLogExport(container: Container): List<Int> {
        val host = Process.myPid()
        val worker = container.execute {
            val logger = PluginEnv.module.logger("container-log-export")
            repeat(32) { logger.info("Diagnose exported record {}", it) }
            logger.error("Diagnose exported throwable", IllegalStateException("diagnose-export-cause"))
            Process.myPid()
        }
        check(worker != host)
        return listOf(host, worker)
    }

    suspend fun verifyLogBurst(container: Container): List<Int> {
        val host = Process.myPid()
        val worker = container.execute {
            val logger = PluginEnv.module.logger("container-log-burst")
            repeat(20_000) { logger.info("Diagnose log burst {}", it) }
            Process.myPid()
        }
        check(worker != host)
        return listOf(host, worker)
    }

    suspend fun verifyOrdinaryCallable(container: Container, callables: List<() -> List<String>>): List<Int> {
        val caller = Process.myPid()
        val node = Node("ordinary-captured").also { it.next = it }
        val ordinary: () -> Map<String, List<Any?>> = {
            check(Process.myPid() != caller)
            check(node.next === node)
            node.next = null
            linkedMapOf("values" to listOf(node, node, null, 73, "ordinary"), "pid" to listOf(Process.myPid()))
        }
        // Pass the existing Function0 directly; Kotlin supplies the suspend conversion.
        val result = container.execute(ordinary)
        val values = result.getValue("values")
        val copied = values[0] as Node
        check(copied === values[1] && copied !== node && copied.next == null)
        check(copied.text == "ordinary-captured" && values.drop(2) == listOf(null, 73, "ordinary"))
        check(node.next === node) { "Worker mutation unexpectedly wrote back into the Host capture" }
        val worker = result.getValue("pid").single() as Int
        check(worker != caller)
        val external = container.execute(callables.single())
        check(external[0] == "independently-compiled-ordinary")
        check(external[1].contains("diagnose-plan-provider") && external[2].length == 64)
        val externalWorker = external[3].toInt()
        check(externalWorker != caller)
        val nullable: () -> String? = { check(Process.myPid() != caller); null }
        check(container.execute(nullable) == null)
        return listOf(caller, worker, externalWorker)
    }

    suspend fun verifyPrecompiledCallable(container: Container, callables: List<() -> List<String>>): List<Int> {
        val host = Process.myPid()
        val callable = callables.single()
        val result = container.execute { listOf(callable(), callable) }
        @Suppress("UNCHECKED_CAST")
        val workerValue = result[0] as List<String>
        check(workerValue[0] == "precompiled-library" && workerValue[1].contains("diagnose-plan-provider"))
        check(workerValue[2].length == 64 && workerValue[4] == "1")
        check(workerValue[5].startsWith("org.apache.commons.lang3.function.FailableFunction"))
        val worker = workerValue[3].toInt()
        check(worker != host)
        val gone = runCatching { android.system.Os.kill(worker, 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        @Suppress("UNCHECKED_CAST")
        val returned = result[1] as () -> List<String>
        check(returned.javaClass === callable.javaClass && returned !== callable)
        val returnedValue = returned()
        check(returnedValue[3].toInt() == host && returnedValue[4] == "2" && returnedValue[5] == workerValue[5])
        val originalValue = callable()
        check(originalValue[3].toInt() == host && originalValue[4] == "1")
        PluginEnv.module.logger("container-precompiled").info("Precompiled function worker={} class={}", worker, workerValue[5])
        return listOf(host, worker)
    }

    suspend fun verifyLateNative(container: Container, callables: List<() -> List<String>>): List<Int> {
        val host = Process.myPid()
        check(callables.size == 2)
        val result = container.execute {
            val first = callables.map { it() }
            val second = callables.map { it() }
            first.zip(second).forEach { (before, after) ->
                fun count(value: String) = value.substringAfter(':').toInt()
                check(count(before[0]) == 1) { "JNI state was initialized or shared before first use: $before" }
                check(count(before[2]) == count(before[1]) + 1)
                val ownDelta = count(before[3]) - count(before[0])
                check(ownDelta == 1 || ownDelta == 3)
                check(count(after[0]) == count(before[3]) + 1) { "Another version changed JNI state" }
                check(count(after[1]) == count(before[2]) + ownDelta) { "Another version changed JNA state" }
                check(count(after[2]) == count(after[1]) + 1)
                check(after.drop(4) == before.drop(4))
            }
            check(first.map { it[0].substringBefore(':') } == listOf("one", "two"))
            check(first.map { it[6] } == listOf("shared", "private"))
            check(first.map { it[4] }.distinct().size == 2 && first.map { it[5] }.distinct().size == 2)
            first + second
        }
        val worker = result.map { it[7].toInt() }.distinct().single()
        check(worker != host)
        PluginEnv.module.logger("container-native").info("Worker native versions and paths: {}", result)
        return listOf(host, worker)
    }

    suspend fun verifyVersionedCallables(container: Container, callables: List<suspend () -> List<String>>): List<Int> {
        val callerPid = Process.myPid()
        check(callables.size == 3)
        check(callables[0].javaClass.name == callables[1].javaClass.name)
        check(callables[0].javaClass !== callables[1].javaClass)
        val result = container.execute {
            check(callables[0].javaClass.name == callables[1].javaClass.name)
            check(callables[0].javaClass !== callables[1].javaClass)
            check(callables[2].javaClass.classLoader !== callables[0].javaClass.classLoader)
            callables.map { it() }
        }
        check(result.map { it[0] } == listOf("one", "two", "independently-compiled"))
        check(result[0][1].toLong() == PluginEnv.context.plugin.release.versionCode && result[1][1].toLong() == PluginEnv.context.plugin.release.versionCode + 1L)
        check(result[2][1].contains("diagnose-plan-provider"))
        check(result.map { it[2] }.distinct().size == 3)
        val workerPid = result.map { it[3].toInt() }.distinct().single()
        check(workerPid != callerPid)
        return listOf(callerPid, workerPid)
    }

    class BoundWork(private val caller: Int) {
        suspend fun execute(): List<Int> {
            delay(1)
            check(Process.myPid() != caller)
            return listOf(caller, Process.myPid())
        }
    }

    suspend fun verifyBoundMethod(container: Container): List<Int> =
        container.execute(BoundWork(Process.myPid())::execute)

    fun hostOnlyForeignType(): kotlin.reflect.KType = typeOf<BoundWork>()

    suspend fun verifyHostOnly(container: Container, callable: suspend () -> List<Int>): List<Int> {
        val result = container.execute(callable)
        check(result[0] == Process.myPid() && result[1] != result[0])
        val gone = runCatching { android.system.Os.kill(result[1], 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        return result
    }

    private var capturedReference: ResourceRef<DiagnoseContainerDocument>? = null
    private var frozenDocument: ResourceSnapshot<DiagnoseContainerDocument>? = null

    suspend fun prepareFrozenServices(): String {
        PluginEnv.module.settings.edit { it[stringPreferencesKey("diagnose.domain.marker")] = "old" }
        Files.write(PluginEnv.module.storage.resolveData("domain-marker.txt"), "old".encodeToByteArray())
        prepareFrozenResources()
        return PluginEnv.module.storage.dataRoot.toString()
    }

    suspend fun prepareFrozenResources() {
        val type = ResourceType.of<DiagnoseContainerDocument>("diagnose.container.document")
        val value = DiagnoseContainerDocument("before-delete", Process.myPid())
        val created = PluginEnv.context.resourceLibrary.create(type, ResourceCreateRequest(value))
        check(created is ResourceMutationResult.Committed) { "Resource preparation failed: $created" }
        val record = created.record
        frozenDocument = (PluginEnv.context.resourceLibrary.snapshot<DiagnoseContainerDocument>(typeOf<DiagnoseContainerDocument>(), record.ref) as ResourceReadResult.Value).value
        check(PluginEnv.context.resourceLibrary.delete(record.ref, record.ref.revision) == ResourceDeleteResult.Deleted)
        capturedReference = (PluginEnv.context.resourceLibrary.create(type,
            ResourceCreateRequest(DiagnoseContainerDocument("captured-reference", Process.myPid()))) as ResourceMutationResult.Committed).record.ref
    }

    suspend fun deleteCapturedResource() {
        val ref = requireNotNull(capturedReference)
        check(PluginEnv.context.resourceLibrary.delete(ref, ref.revision) == ResourceDeleteResult.Deleted)
    }

    suspend fun updateSharedServices() {
        check(PluginEnv.module.settings.data.first()[stringPreferencesKey("diagnose.domain.marker")] == "old")
        check(Files.readAllBytes(PluginEnv.module.storage.resolveData("domain-marker.txt")).decodeToString() == "old")
        PluginEnv.module.settings.edit { it[stringPreferencesKey("diagnose.domain.marker")] = "updated-by-host" }
        Files.write(PluginEnv.module.storage.resolveData("domain-marker.txt"), "updated-by-host".encodeToByteArray())
    }

    suspend fun checkSharedWorkerWrite() {
        check(PluginEnv.module.settings.data.first()[stringPreferencesKey("diagnose.domain.marker")] == "old-written-by-worker")
        check(Files.readAllBytes(PluginEnv.module.storage.resolveData("domain-marker.txt")).decodeToString() == "old-written-by-worker")
    }

    suspend fun prepareIndependentServices() {
        PluginEnv.module.settings.edit { it[stringPreferencesKey("diagnose.domain.marker")] = "other-domain" }
        Files.write(PluginEnv.module.storage.resolveData("domain-marker.txt"), "other-domain".encodeToByteArray())
        prepareFrozenResources()
    }

    suspend fun verifyFrozenServices(container: Container): List<Int> {
        val capturedContext = PluginEnv.module
        val settings = PluginEnv.module.settings
        val storage = PluginEnv.module.storage
        val resources = PluginEnv.context.resourceLibrary
        val snapshot = requireNotNull(frozenDocument)
        val reference = requireNotNull(capturedReference)
        val host = Process.myPid()
        val worker = container.execute {
            val pid = Process.myPid()
            check(pid != host)
            val key = stringPreferencesKey("diagnose.domain.marker")
            check(settings === capturedContext.settings)
            check(storage === capturedContext.storage)
            check(settings.data.first()[key] == "updated-by-host")
            check(Files.readAllBytes(storage.resolveData("domain-marker.txt")).decodeToString() == "updated-by-host")
            settings.edit { it[key] = "old-written-by-worker" }
            Files.write(storage.resolveData("domain-marker.txt"), "old-written-by-worker".encodeToByteArray())
            check(snapshot.read().containerStamp == "before-delete")
            check((resources.read<DiagnoseContainerDocument>(typeOf<DiagnoseContainerDocument>(), reference)
                as ResourceReadResult.Value).value.containerStamp == "captured-reference")
            val frozenJson = resources.freeze(reference).bytes.decodeToString()
            check(frozenJson.contains("\"containerStamp\":\"captured-reference\"") &&
                frozenJson.contains("\"workerPid\":$host"))
            val type = ResourceType.of<DiagnoseContainerDocument>("diagnose.container.document")
            val created = (resources.create(type, ResourceCreateRequest(DiagnoseContainerDocument("worker-created", pid))) as ResourceMutationResult.Committed).record
            check((resources.read(type, created.ref, created.ref.revision) as ResourceReadResult.Value).value.workerPid == pid)
            val updated = (resources.update(type, ResourceUpdateRequest(created.ref, created.ref.revision,
                DiagnoseContainerDocument("worker-updated", pid))) as ResourceMutationResult.Committed).record
            check((resources.read<DiagnoseContainerDocument>(typeOf<DiagnoseContainerDocument>(), updated.ref) as ResourceReadResult.Value).value.containerStamp == "worker-updated")
            val fromReader = (resources.read<DiagnoseContainerDocument>(typeOf<DiagnoseContainerDocument>(), 42) as ResourceReadResult.Value).value
            check(fromReader.containerStamp == "reader:42" && fromReader.workerPid == pid)
            check(resources.delete(updated.ref, updated.ref.revision) == ResourceDeleteResult.Deleted)
            pid
        }
        check(PluginEnv.module.settings.data.first()[stringPreferencesKey("diagnose.domain.marker")] == "old-written-by-worker")
        check(Files.readAllBytes(PluginEnv.module.storage.resolveData("domain-marker.txt")).decodeToString() == "old-written-by-worker")
        check(snapshot.read().containerStamp == "before-delete")
        return listOf(host, worker)
    }

    fun capturedIndependentServices(): List<Any> = listOf(PluginEnv.module.settings, PluginEnv.module.storage, PluginEnv.context.resourceLibrary, requireNotNull(capturedReference))

    fun captureIndependentGraph(): suspend () -> List<Any> {
        val settings = PluginEnv.module.settings
        val storage = PluginEnv.module.storage
        val resources = PluginEnv.context.resourceLibrary
        val reference = requireNotNull(capturedReference)
        val snapshot = requireNotNull(frozenDocument)
        return {
            listOf(settings.data.first()[stringPreferencesKey("diagnose.domain.marker")]!!,
                Files.readAllBytes(storage.resolveData("domain-marker.txt")).decodeToString(),
                snapshot.read(), resources.freeze(reference).bytes.decodeToString(), Node("origin"), Process.myPid())
        }
    }

    suspend fun verifyIndependentGraphs(container: Container, other: suspend () -> List<Any>): List<Int> {
        val own = captureIndependentGraph()
        val firstClass = own()[4].javaClass
        val secondClass = other()[4].javaClass
        check(firstClass.name == secondClass.name && firstClass !== secondClass)
        val host = Process.myPid()
        val result = container.execute {
            val first = own()
            val second = other()
            check(first[4].javaClass.name == second[4].javaClass.name && first[4].javaClass !== second[4].javaClass)
            check(first[0] == "old" && first[1] == "old")
            check(second[0] == "other-domain" && second[1] == "other-domain")
                check((first[3] as String).contains("\"containerStamp\":\"captured-reference\""))
                check((second[3] as String).contains("\"containerStamp\":\"captured-reference\""))
            listOf(first, second)
        }
        check(result[0][4].javaClass === firstClass && result[1][4].javaClass === secondClass)
        check((result[0][2] as DiagnoseContainerDocument).containerStamp == "before-delete")
        check(result[1][2].javaClass.name == result[0][2].javaClass.name && result[1][2].javaClass !== result[0][2].javaClass)
        val worker = result.map { it[5] as Int }.distinct().single()
        check(worker != host)
        return listOf(host, worker)
    }

    private var capturedArtifact: ArtifactSnapshot? = null
    private var returnedArtifact: ArtifactSnapshot? = null
    private var capturedPackage: ArtifactSnapshot? = null

    suspend fun prepareFrozenPayloads() {
        val bytes = ByteArray(128 * 1024) { (it % 251).toByte() }
        val input = object : ReadablePayload {
            override fun open(): ArtifactReader {
                val stream = bytes.inputStream()
                return object : ArtifactReader {
                    override val size = bytes.size.toLong()
                    override fun read(buffer: ByteArray, offset: Int, length: Int) = stream.read(buffer, offset, length)
                    override fun close() = stream.close()
                }
            }
        }
        val ref = (PluginEnv.context.artifacts.ingest("diagnose.container.frozen", "Frozen", "application/octet-stream", input)
            as ArtifactIngestResult.Committed).ref
        capturedArtifact = PluginEnv.context.artifacts.snapshot(ref)
        returnedArtifact = PluginEnv.context.artifacts.snapshot(ref)
        check(PluginEnv.context.artifacts.delete(ref) == ArtifactDeleteResult.Deleted)
        val packaged = PluginEnv.context.artifacts.observe("diagnose.packaged").first().single()
        capturedPackage = PluginEnv.context.artifacts.snapshot(packaged.ref)
    }

    suspend fun closeCapturedPayloads() {
        capturedArtifact?.close()
        returnedArtifact?.close()
        capturedPackage?.close()
    }

    data class PayloadReply(val pid: Int, val artifact: ArtifactSnapshot, val packaged: ArtifactSnapshot, val uid: Int = Process.myUid())

    fun exportInputs(): List<Any> = listOf(PluginEnv.context.resourceLibrary,
        ResourceType.of<DiagnoseContainerDocument>("diagnose.container.document"), PluginEnv.context.artifacts)

    data class ExportReply(val pid: Int, val source: FrozenExportSource, val bytes: ByteArray)

    class ExportMemorySink : ExportSink {
        private val output = java.io.ByteArrayOutputStream()
        override val destinationFact = "diagnose-container-memory"
        override fun writer(): ArtifactWriter = object : ArtifactWriter {
            override fun write(buffer: ByteArray, offset: Int, length: Int) = output.write(buffer, offset, length)
            override fun finish() = output.size().toLong()
            override fun close() = Unit
        }
        fun bytes() = output.toByteArray()
        override fun close() = Unit
    }

    class ExportChecks {
        fun metadata(source: FrozenExportSource): List<Any> = when (source) {
            is FrozenExportSource.Resource -> listOf(source.ref, source.view, source.contract, source.digest,
                source.length, source.mediaType, source.suggestedName)
            is FrozenExportSource.Artifact -> listOf(source.ref, source.mediaType, source.suggestedName)
            is FrozenExportSource.RunResult -> listOf(source.runId, source.descriptor, source.mediaType, source.suggestedName)
        }
        fun bytes(source: FrozenExportSource): ByteArray = source.payload.open().use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer, 0, buffer.size)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    }

    suspend fun verifyFrozenExport(container: Container, source: FrozenExportSource): List<Any> {
        val checks = ExportChecks()
        val expected = checks.bytes(source)
        val metadata = checks.metadata(source)
        val extensions = PluginEnv.context.extensions
        val caller = Process.myPid()
        val reply = container.execute {
            check(Process.myPid() != caller)
            check(checks.metadata(source) == metadata)
            val exporter = extensions.extensions(ExtensionPointName("lsprivilege.exporter", Exporter::class.java)).single()
            ExportMemorySink().use { sink ->
                val result = exporter.export(source, sink)
                val bytes = sink.bytes()
                check(result is ExportWriteResult.Completed && result.bytesWritten == bytes.size.toLong())
                check(bytes.contentEquals("Diagnose report\n".encodeToByteArray() + expected))
                ExportReply(Process.myPid(), source, bytes)
            }
        }
        val gone = runCatching { android.system.Os.kill(reply.pid, 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        reply.source.use {
            check(checks.metadata(it) == metadata)
            check(checks.bytes(it).contentEquals(expected))
        }
        return listOf(caller, reply.pid, reply.bytes)
    }

    suspend fun verifyInFlightCancellation(container: Container): List<Int> = coroutineScope {
        val storage = PluginEnv.module.storage
        val store = PluginEnv.context.artifacts
        val caller = Process.myPid()
        val started = storage.resolveData("container-cancellation-started")
        val cleaned = storage.resolveData("container-cancellation-cleaned")
        val execution = launch {
            container.execute {
                coroutineScope {
                    val observed = kotlinx.coroutines.CompletableDeferred<Unit>()
                    launch { store.observe("diagnose.container.cancellation").collect { observed.complete(Unit) } }
                    observed.await()
                    try {
                        Files.write(storage.resolveData("container-cancellation-started"), "${Process.myPid()}\n".encodeToByteArray())
                        kotlinx.coroutines.awaitCancellation()
                    } finally {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                            // Cleanup still needs the captured Host service after cancellation reaches the body.
                            check(store.observe("diagnose.container.cancellation").first().isEmpty())
                            Files.write(storage.resolveData("container-cancellation-cleaned"), Process.myPid().toString().encodeToByteArray())
                        }
                    }
                }
            }
        }
        try {
            var readyPid: Int? = null
            while (execution.isActive && readyPid == null) {
                readyPid = runCatching {
                    Files.readAllBytes(started).decodeToString().takeIf { it.endsWith('\n') }?.removeSuffix("\n")?.toIntOrNull()
                }.getOrNull()
                if (readyPid == null) delay(10)
            }
            check(execution.isActive) { "Worker did not reach cancellation readiness" }
            val worker = requireNotNull(readyPid)
            check(worker != caller)
            execution.cancelAndJoin()
            check(execution.isCancelled)
            check(Files.readAllBytes(cleaned).decodeToString().toInt() == worker)
            val gone = runCatching { android.system.Os.kill(worker, 0) }.exceptionOrNull()
            check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
            check(store.observe("diagnose.container.cancellation").first().isEmpty())
            listOf(caller, worker)
        } finally { execution.cancelAndJoin() }
    }

    suspend fun verifyArtifactTransferCancellation(container: Container): List<Int> = coroutineScope {
        val storage = PluginEnv.module.storage
        val store = PluginEnv.context.artifacts
        val caller = Process.myPid()
        val started = storage.resolveData("container-upload-started")
        val closed = storage.resolveData("container-upload-closed")
        val execution = async {
            container.execute {
                val pid = Process.myPid()
                check(pid != caller)
                val executionContext = kotlinx.coroutines.currentCoroutineContext()
                val payload = object : ReadablePayload {
                    override fun open(): ArtifactReader = object : ArtifactReader {
                        override val size = 16384L
                        private var sent = false
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            if (!sent) {
                                sent = true
                                buffer.fill(37, offset, offset + length)
                                return length
                            }
                            // A second read starts only after the original Host ingest accepts the first chunk.
                            Files.write(storage.resolveData("container-upload-started"), "$pid\n".encodeToByteArray())
                            while (true) { executionContext.ensureActive(); Thread.sleep(5) }
                        }
                        override fun close() {
                            Files.write(storage.resolveData("container-upload-closed"), "$pid\n".encodeToByteArray(),
                                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
                        }
                    }
                }
                store.ingest("diagnose.container.cancelled-upload", "Cancelled upload", "application/octet-stream", payload)
                error("Cancelled upload unexpectedly returned")
            }
        }
        try {
            var readyPid: Int? = null
            while (execution.isActive && readyPid == null) {
                readyPid = runCatching {
                    Files.readAllBytes(started).decodeToString().takeIf { it.endsWith('\n') }?.removeSuffix("\n")?.toIntOrNull()
                }.getOrNull()
                if (readyPid == null) delay(10)
            }
            check(execution.isActive) { "Worker did not reach partial upload readiness" }
            val worker = requireNotNull(readyPid)
            check(worker != caller)
            execution.cancelAndJoin()
            check(execution.isCancelled)
            check(Files.readAllLines(closed) == listOf(worker.toString()))
            check(store.observe("diagnose.container.cancelled-upload").first().isEmpty())
            val gone = runCatching { android.system.Os.kill(worker, 0) }.exceptionOrNull()
            check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
            val nextWorker = container.execute {
                val packaged = store.observe("diagnose.packaged").first().single()
                store.snapshot(packaged.ref).use { snapshot ->
                    val ref = (store.ingest("diagnose.container.cancelled-upload", "After cancellation",
                        snapshot.mediaType, snapshot.source) as ArtifactIngestResult.Committed).ref
                    check(store.observe("diagnose.container.cancelled-upload").first().single().ref == ref)
                    check(store.delete(ref) == ArtifactDeleteResult.Deleted)
                }
                Process.myPid()
            }
            check(nextWorker != caller && nextWorker != worker)
            check(store.observe("diagnose.container.cancelled-upload").first().isEmpty())
            listOf(caller, worker, nextWorker)
        } finally { execution.cancelAndJoin() }
    }

    suspend fun verifyArtifactTransferDeath(container: Container): List<Int> {
        val storage = PluginEnv.module.storage
        val store = PluginEnv.context.artifacts
        val caller = Process.myPid()
        val failure = runCatching {
            container.execute {
                val pid = Process.myPid()
                check(pid != caller)
                val payload = object : ReadablePayload {
                    override fun open(): ArtifactReader = object : ArtifactReader {
                        override val size = 16384L
                        private var sent = false
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            check(Process.myPid() == pid && pid != caller)
                            if (!sent) {
                                sent = true
                                buffer.fill(53, offset, offset + length)
                                return length
                            }
                            // The first chunk has reached Host ingest; kill the actual producer before EOF.
                            Files.write(storage.resolveData("container-upload-dead-worker"), pid.toString().encodeToByteArray())
                            Process.killProcess(pid)
                            error("Worker survived its termination signal")
                        }
                        override fun close() {
                            Files.write(storage.resolveData("container-upload-death-close"), "unexpected".encodeToByteArray())
                        }
                    }
                }
                store.ingest("diagnose.container.dead-upload", "Interrupted upload", "application/octet-stream", payload)
                error("Interrupted upload unexpectedly returned")
            }
        }.exceptionOrNull()
        check(failure is RunInfrastructureFailure) { "Producer death was not infrastructure failure: $failure" }
        val worker = Files.readAllBytes(storage.resolveData("container-upload-dead-worker")).decodeToString().toInt()
        check(worker != caller)
        check(!Files.exists(storage.resolveData("container-upload-death-close")))
        check(store.observe("diagnose.container.dead-upload").first().isEmpty())
        val gone = runCatching { android.system.Os.kill(worker, 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        val nextWorker = container.execute {
            val packaged = store.observe("diagnose.packaged").first().single()
            store.snapshot(packaged.ref).use { snapshot ->
                val ref = (store.ingest("diagnose.container.dead-upload", "After producer death",
                    snapshot.mediaType, snapshot.source) as ArtifactIngestResult.Committed).ref
                check(store.observe("diagnose.container.dead-upload").first().single().ref == ref)
                check(store.delete(ref) == ArtifactDeleteResult.Deleted)
            }
            Process.myPid()
        }
        check(nextWorker != caller && nextWorker != worker)
        check(store.observe("diagnose.container.dead-upload").first().isEmpty())
        return listOf(caller, worker, nextWorker)
    }

    suspend fun verifyWorkerDeath(container: Container): List<Int> {
        val storage = PluginEnv.module.storage
        val store = PluginEnv.context.artifacts
        val caller = Process.myPid()
        var infrastructureFailure = false
        try {
            container.execute {
                check(Process.myPid() != caller) { "Worker death scenario must never execute in the Host" }
                check(store.observe("diagnose.container.death").first().isEmpty())
                Files.write(storage.resolveData("container-dead-worker"), Process.myPid().toString().encodeToByteArray())
                try {
                    Process.killProcess(Process.myPid())
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    Files.write(storage.resolveData("container-death-finally"), "unexpected".encodeToByteArray())
                }
            }
        } catch (_: RunInfrastructureFailure) {
            infrastructureFailure = true
        }
        check(infrastructureFailure) { "Worker death was not reported as infrastructure failure" }
        val worker = Files.readAllBytes(storage.resolveData("container-dead-worker")).decodeToString().toInt()
        check(worker != caller)
        check(!Files.exists(storage.resolveData("container-death-finally")))
        val gone = runCatching { android.system.Os.kill(worker, 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        // The same launcher must release its run slot and accept the next execution after Binder death.
        val nextWorker = container.execute {
            check(store.observe("diagnose.container.death").first().isEmpty())
            Process.myPid()
        }
        check(nextWorker != caller && nextWorker != worker)
        return listOf(caller, worker, nextWorker)
    }

    suspend fun verifyArtifactTerminalCleanup(container: Container): List<Int> {
        val store = PluginEnv.context.artifacts
        val caller = Process.myPid()
        val worker = container.execute {
            val observed = kotlinx.coroutines.CompletableDeferred<Unit>()
            val detached = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
            detached.launch {
                store.observe("diagnose.container.detached").collect { observed.complete(Unit) }
            }
            observed.await()
            // Deliberately leave the run's subscription active at normal body return.
            Process.myPid()
        }
        val gone = runCatching { android.system.Os.kill(worker, 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        return listOf(caller, worker)
    }

    suspend fun verifyArtifactSourceFailures(container: Container): List<Int> {
        val store = PluginEnv.context.artifacts
        val caller = Process.myPid()
        val worker = container.execute {
            val pid = Process.myPid()
            check(pid != caller)
            for (failOnClose in listOf(false, true)) {
                var reads = 0
                var closes = 0
                val payload = object : ReadablePayload {
                    override fun open(): ArtifactReader = object : ArtifactReader {
                        override val size = 8192L
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            check(Process.myPid() == pid)
                            if (reads++ == 0) { buffer.fill(7, offset, offset + length); return length }
                            if (!failOnClose) error("diagnose source read failure")
                            return -1
                        }
                        override fun close() {
                            check(Process.myPid() == pid)
                            closes++
                            if (failOnClose) error("diagnose source close failure")
                        }
                    }
                }
                val result = store.ingest("diagnose.container.failed", "Failed source", "application/octet-stream", payload)
                check(result is ArtifactIngestResult.Failed)
                check(reads == 2 && closes == 1)
                check(store.observe("diagnose.container.failed").first().isEmpty())
            }
            pid
        }
        check(store.observe("diagnose.container.failed").first().isEmpty())
        return listOf(caller, worker)
    }

    suspend fun verifyRuntimeArtifacts(container: Container): List<Int> {
        val store = PluginEnv.context.artifacts
        val caller = Process.myPid()
        val reply = container.execute {
            coroutineScope {
                val pid = Process.myPid()
                check(pid != caller)
                val changes = Channel<List<ArtifactRecord>>(1)
                val observer = launch { store.observe("diagnose.container.dynamic").collect { changes.send(it) } }
                try {
                    check(changes.receive().isEmpty())
                    var opened = 0
                    var reads = 0
                    var closed = 0
                    val payload = object : ReadablePayload {
                        override fun open(): ArtifactReader {
                            check(Process.myPid() == pid)
                            opened++
                            return object : ArtifactReader {
                                override val size = 24L * 1024
                                private var position = 0
                                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                                    check(Process.myPid() == pid)
                                    reads++
                                    if (position == size.toInt()) return -1
                                    val count = minOf(length, size.toInt() - position)
                                    repeat(count) { buffer[offset + it] = ((position + it) % 251).toByte() }
                                    position += count
                                    return count
                                }
                                override fun close() { check(Process.myPid() == pid); closed++ }
                            }
                        }
                    }
                    val ref = (store.ingest("diagnose.container.dynamic", "Worker content", "application/octet-stream", payload)
                        as ArtifactIngestResult.Committed).ref
                    check(opened == 1 && reads > 1 && closed == 1)
                    check(changes.receive().single().ref == ref)
                    check(store.pin(ref, true) is ArtifactPinResult.Updated)
                    check(changes.receive().single().retention == ArtifactRetention.PINNED)
                    check(store.pin(ref, false) is ArtifactPinResult.Updated)
                    check(changes.receive().single().retention == ArtifactRetention.PERSISTENT)
                    val snapshot = store.snapshot(ref)
                    check(store.delete(ref) == ArtifactDeleteResult.Deleted)
                    check(changes.receive().isEmpty())
                    val packaged = store.observe("diagnose.packaged").first().single()
                    PayloadReply(pid, snapshot, store.snapshot(packaged.ref))
                } finally { observer.cancelAndJoin(); changes.close() }
            }
        }
        val gone = runCatching { android.system.Os.kill(reply.pid, 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        check(store.observe("diagnose.container.dynamic").first().isEmpty())
        reply.artifact.use { snapshot -> snapshot.source.open().use { input ->
            var position = 0
            val bytes = ByteArray(8192)
            while (true) {
                val count = input.read(bytes, 0, bytes.size)
                if (count < 0) break
                repeat(count) { check(bytes[it] == ((position + it) % 251).toByte()) }
                position += count
            }
            check(position == 24 * 1024)
        } }
        reply.packaged.use { it.source.open().use { reader -> check(reader.read(ByteArray(1), 0, 1) == 1) } }
        return listOf(caller, reply.pid)
    }

    suspend fun verifyFrozenPayloads(container: Container): List<Int> {
        val original = requireNotNull(capturedArtifact)
        val raw = original.source
        val forReturn = requireNotNull(returnedArtifact)
        val packaged = requireNotNull(capturedPackage)
        val caller = Process.myPid()
        val reply = container.execute {
            check(Process.myPid() != caller)
            check(original.source === raw)
            val first = raw.open()
            val second = raw.open()
            try {
                val a = ByteArray(31)
                val b = ByteArray(31)
                check(first.read(a, 0, a.size) == a.size)
                check(second.read(b, 0, b.size) == b.size && a.contentEquals(b))
                original.close()
                var position = a.size
                val buffer = ByteArray(8192)
                while (true) {
                    val count = first.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    repeat(count) { index -> check(buffer[index] == ((position + index) % 251).toByte()) }
                    position += count
                }
                check(position == 128 * 1024)
            } finally { first.close(); second.close() }
            packaged.source.open().use { check(it.read(ByteArray(1), 0, 1) == 1) }
            PayloadReply(Process.myPid(), forReturn, packaged, Process.myUid())
        }
        val gone = runCatching { android.system.Os.kill(reply.pid, 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        reply.artifact.use { snapshot ->
            snapshot.source.open().use { input ->
                var position = 0
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    repeat(count) { index -> check(buffer[index] == ((position + index) % 251).toByte()) }
                    position += count
                }
                check(position.toLong() == snapshot.size)
            }
        }
        reply.packaged.use { snapshot -> snapshot.source.open().use { check(it.read(ByteArray(1), 0, 1) == 1) } }
        return listOf(caller, reply.pid, reply.uid)
    }

    data class LargeReply(val pid: Int, val bytes: ByteArray)

    suspend fun verifyLargeGraph(container: Container): List<Int> {
        val input = ByteArray(android.os.IBinder.getSuggestedMaxIpcSizeBytes() * 4) { (it % 256).toByte() }
        val resources = PluginEnv.context.resourceLibrary
        val host = Process.myPid()
        val result = container.execute {
            val pid = Process.myPid()
            check(pid != host)
            input.forEachIndexed { index, value -> check(value == (index % 256).toByte()) }
            coroutineScope {
                List(2) { index -> async {
                    val stamp = "x".repeat(input.size) + index
                    val type = ResourceType.of<DiagnoseContainerDocument>("diagnose.container.large-document")
                    val record = (resources.create(type, ResourceCreateRequest(DiagnoseContainerDocument(stamp, pid)))
                        as ResourceMutationResult.Committed).record
                    val frozenJson = resources.freeze(record.ref).bytes.decodeToString()
                    check(frozenJson.contains("\"containerStamp\":\"$stamp\"") &&
                        frozenJson.contains("\"workerPid\":$pid"))
                    check(resources.delete(record.ref, record.ref.revision) == ResourceDeleteResult.Deleted)
                } }.awaitAll()
            }
            LargeReply(pid, input.reversedArray())
        }
        check(result.bytes.contentEquals(input.reversedArray()))
        return listOf(host, result.pid)
    }

    suspend fun verifyCapturedContext(container: Container): List<Int> {
        val captured = PluginEnv.module
        return container.execute {
            captured.settings.data.first()
            listOf(Process.myPid())
        }
    }

    class Node(val text: String, var next: Node? = null)
    data class Reply(val pid: Int, val first: Node, val alias: Node, val optional: String?)

    class Failure(val pid: Int) : IllegalArgumentException("diagnose-remote-failure")

    class RuntimeValueFailure(val value: Any) : IllegalStateException("diagnose-runtime-value-failure")

    suspend fun verifyResultEncodingFailure(container: Container): List<Int> {
        val storage = PluginEnv.module.storage
        val caller = Process.myPid()
        val marker = storage.resolveData("container-result-encoding-effect")
        val failure = runCatching {
            container.execute {
                val worker = Process.myPid()
                check(worker != caller)
                // The body commits its effect before returning a type with no captured code provenance.
                Files.write(storage.resolveData("container-result-encoding-effect"), "$worker\n".encodeToByteArray(),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
                val dynamicValue = java.lang.reflect.Proxy.newProxyInstance(
                    object : ClassLoader(Runnable::class.java.classLoader) {}, arrayOf(Runnable::class.java),
                ) { _, _, _ -> null }
                dynamicValue.javaClass.kotlin.createType()
            }
        }.exceptionOrNull()
        check(failure is RunInfrastructureFailure) { "Result encoding failure was not infrastructure failure: $failure" }
        check(failure.message?.contains("Type is outside the captured code graph:") == true) { failure.stackTraceToString() }
        val effects = Files.readAllLines(marker)
        check(effects.size == 1) { "Body was retried after its result failed to encode" }
        val worker = effects.single().toInt()
        check(worker != caller)
        val gone = runCatching { android.system.Os.kill(worker, 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        val nextWorker = container.execute {
            check(Files.readAllLines(storage.resolveData("container-result-encoding-effect")).size == 1)
            Process.myPid()
        }
        check(nextWorker != caller && nextWorker != worker)
        return listOf(caller, worker, nextWorker)
    }

    suspend fun verifyBodyFailureBoundaries(container: Container): List<Int> {
        val storage = PluginEnv.module.storage
        val caller = Process.myPid()
        val namedFailure = runCatching {
            container.execute {
                check(Process.myPid() != caller)
                Files.write(storage.resolveData("container-body-failure-worker"), Process.myPid().toString().encodeToByteArray())
                throw RunInfrastructureFailure("diagnose-body-named-infrastructure")
            }
        }.exceptionOrNull()
        check(namedFailure is RunInfrastructureFailure)
        check(namedFailure.message == "diagnose-body-named-infrastructure")
        check(namedFailure.cause == null)
        check(namedFailure.stackTrace.any { it.className.contains("DiagnoseContainer") })
        val namedWorker = Files.readAllBytes(storage.resolveData("container-body-failure-worker")).decodeToString().toInt()
        val fallbackWorkers = listOf(false, true).map { failDuringEncoding ->
            val fallback = runCatching { container.execute {
                check(Process.myPid() != caller)
                Files.write(storage.resolveData("container-fallback-worker-$failDuringEncoding"), Process.myPid().toString().encodeToByteArray())
                val dynamicValue = java.lang.reflect.Proxy.newProxyInstance(
                    object : ClassLoader(Runnable::class.java.classLoader) {}, arrayOf(Runnable::class.java),
                ) { _, _, _ -> null }
                throw RuntimeValueFailure(if (failDuringEncoding) dynamicValue.javaClass.kotlin.createType() else dynamicValue)
            } }.exceptionOrNull()
            check(fallback is RemoteExecutionException) { "Body failure lost its remote fallback: $fallback" }
            check(fallback.message?.contains("RuntimeValueFailure") == true)
            check(fallback.message?.contains("diagnose-runtime-value-failure") == true)
            check(fallback.stackTrace.any { it.className.contains("DiagnoseContainer") })
            Files.readAllBytes(storage.resolveData("container-fallback-worker-$failDuringEncoding")).decodeToString().toInt()
        }
        val workers = listOf(namedWorker) + fallbackWorkers
        check(caller !in workers && workers.distinct().size == workers.size)
        return listOf(caller) + workers
    }

    suspend fun verifyFailure(container: Container): List<Int> {
        val caller = Process.myPid()
        try {
            container.execute { throw Failure(Process.myPid()) }
        } catch (failure: Failure) {
            check(failure.message == "diagnose-remote-failure")
            check(failure.pid != caller)
            check(failure.stackTrace.any { it.className.contains("DiagnoseContainer") })
            return listOf(caller, failure.pid)
        }
    }

    suspend fun verify(container: Container): List<Int> {
        val node = Node("captured")
        node.next = node
        val callerPid = Process.myPid()
        val function: suspend () -> Reply = {
            delay(1)
            check(node.next === node)
            Reply(Process.myPid(), node, node, null)
        }
        val result = container.execute(function)
        check(result.pid != callerPid)
        check(result.first === result.alias && result.first.next === result.first)
        check(result.first !== node && result.first.text == "captured" && result.optional == null)
        return listOf(callerPid, result.pid)
    }
}
