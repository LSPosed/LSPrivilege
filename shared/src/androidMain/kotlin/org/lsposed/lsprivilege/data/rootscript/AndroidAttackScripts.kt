package org.lsposed.lsprivilege.data.rootscript

import android.content.Context
import android.net.Uri
import android.system.Os
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.lsposed.lsprivilege.core.rootscript.PayloadScriptRenderer
import org.lsposed.lsprivilege.core.rootscript.RootScriptRenderer
import org.lsposed.lsprivilege.core.runhost.*
import org.lsposed.lsprivilege.domain.finish.FinishDefinition
import org.lsposed.lsprivilege.domain.finish.FinishKind
import org.lsposed.lsprivilege.domain.payload.PayloadDefinition
import org.lsposed.lsprivilege.domain.payload.PayloadKind
import org.lsposed.lsprivilege.domain.payload.PayloadRootManagers
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.*
import org.lsposed.lsprivilege.plugin.host.CapturedAttackMaterial
import org.lsposed.lsprivilege.plugin.host.PreparedAttackScripts
import org.lsposed.lsprivilege.plugin.host.PluginMaterialRetention

/** Resolves accepted settings and source bytes before the Container captures its invocation. */
internal suspend fun prepareAttackScripts(context: Context, payload: PayloadDefinition, finish: FinishDefinition): AttackScripts {
    var prepared: PreparedAttackScripts? = null
    return try { withContext(Dispatchers.IO) {
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "attack-materials-")
        val owner = PluginMaterialRetention(directory.toFile())
        val materials = arrayListOf<AttackScriptMaterial>()
        val artifacts = linkedMapOf<String, String>()
        fun material(id: String, input: InputStream, suffix: String = ""): String {
            val path = "inputs/$id$suffix"
            check(artifacts.put(id, path) == null) { "Duplicate Attack script material: $id" }
            val target = directory.resolve(path)
            Files.createDirectories(target.parent)
            Files.newOutputStream(target).use { output -> input.copyTo(output) }
            check(target.toFile().setReadOnly()) { "Cannot seal Attack script material" }
            materials += AttackScriptMaterial(path, CapturedAttackMaterial(target, owner))
            return id
        }
        fun uri(id: String, value: String?, suffix: String = ""): String {
            val source = value ?: throw AttackInputException("Missing source for $id")
            return context.contentResolver.openInputStream(Uri.parse(source))?.use { material(id, it, suffix) }
                ?: throw AttackInputException("Cannot open source for $id")
        }
        try {
            val payloadItems = payload.enabledItems().map { item ->
                var artifact: String? = null
                val kind: ProductPayloadKind
                val args: List<String>
                when (item.kind) {
                    PayloadKind.Command -> {
                        kind = if (item.scriptMode == 0) ProductPayloadKind.COMMAND else ProductPayloadKind.SCRIPT
                        if (item.scriptMode == 0) args = PayloadScriptRenderer.tokenize(item.command)
                        else { artifact = uri(item.id, item.scriptUri); args = emptyList() }
                    }
                    PayloadKind.Lkm -> {
                        kind = ProductPayloadKind.LKM
                        val moduleUri = Uri.parse(requireNotNull(item.lkmUri))
                        val displayName = if (moduleUri.scheme == "file") File(requireNotNull(moduleUri.path)).name else
                            context.contentResolver.query(moduleUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                                if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) else null
                            }
                        val name = displayName
                            ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+\\.ko")) }
                            ?: throw AttackInputException("The module source must identify its .ko name")
                        artifact = uri(item.id, item.lkmUri, "/$name")
                        args = PayloadScriptRenderer.tokenize(item.lkmParams)
                    }
                    PayloadKind.RootManager -> {
                        kind = ProductPayloadKind.ROOT_MANAGER
                        val manager = PayloadRootManagers.find(payload.rootManager)
                            ?: throw AttackInputException("Unknown root manager")
                        if (manager.launchOnly) throw AttackInputException("This root manager does not provide a handoff executable")
                        val app = manager.packages.firstNotNullOfOrNull { name ->
                            runCatching { context.packageManager.getApplicationInfo(name, 0) }.getOrNull()
                        } ?: throw AttackInputException("The selected root manager is not installed")
                        val extracted = File(app.nativeLibraryDir, manager.binary).takeIf(File::isFile)
                        artifact = if (extracted != null) extracted.inputStream().use { material(item.id, it) } else ZipFile(app.sourceDir).use { zip ->
                            val abi = android.os.Build.SUPPORTED_ABIS.first()
                            zip.getEntry("lib/$abi/${manager.binary}")?.let { entry -> zip.getInputStream(entry).use { material(item.id, it) } }
                        } ?: throw AttackInputException("The root manager executable is unavailable")
                        val release = Os.uname().release
                        val match = Regex("^(\\d+\\.\\d+)\\..*-android(\\d+)(?:-|$)").find(release)
                            ?: throw AttackInputException("The kernel does not expose an Android KMI identity")
                        args = manager.args + listOf("--kmi", "android${match.groupValues[2]}-${match.groupValues[1]}") +
                            listOfNotNull("--safe-mode".takeIf { payload.safeMode })
                    }
                }
                ProductPayloadItem(item.id, kind, item.required, artifact, args,
                    ProductPayloadAcceptance.valueOf(when (item.acceptance.name) {
                        "ExitZero" -> "EXIT_ZERO"; "DaemonAck" -> "DAEMON_ACK"; else -> "MODULE_PRESENT"
                    }))
            }
            val finishItems = finish.items.map { item ->
                ProductFinishItem(item.id, ProductFinishKind.valueOf(item.kind.name.uppercase()),
                    if (item.severity.name == "SafetyCritical") ProductFinishSeverity.SAFETY_CRITICAL else ProductFinishSeverity.NORMAL,
                    item.alwaysRun, if (item.kind == FinishKind.Script) uri(item.id, item.artifactUri) else null, item.args.toList())
            }
            val plan = ProductRootScriptPlanMapper().map(RunHostIdentity(UUID.randomUUID().toString().replace("-", ""), 1L),
                ProductRootScriptPlanInput(payloadItems, finishItems), artifacts)
            val (payloadScript, finishScript) = RootScriptRenderer().renderScripts(plan)
            PreparedAttackScripts(payloadScript, finishScript, plan, materials.toList(), sourceOwner = owner).also { prepared = it }
        } catch (failure: Throwable) {
            materials.forEach { (it.source as AutoCloseable).close() }
            runCatching(owner::close).onFailure(failure::addSuppressed)
            if (failure is kotlinx.coroutines.CancellationException || failure is AttackInputException) throw failure
            throw AttackInputException(failure.message ?: "Cannot prepare Attack scripts")
        }
    } } catch (failure: Throwable) {
        prepared?.let { runCatching(it::close).onFailure(failure::addSuppressed) }
        throw failure
    }
}
