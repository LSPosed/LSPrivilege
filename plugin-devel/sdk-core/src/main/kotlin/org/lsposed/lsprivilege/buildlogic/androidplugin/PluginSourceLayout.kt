package org.lsposed.lsprivilege.buildlogic.androidplugin

internal data class PluginModuleInput(
    val id: String,
    val codeRoots: List<String>,
    val codeRootsExplicit: Boolean,
    val contentIds: Set<String>,
    val nativePaths: Set<String>,
)

internal data class SelectedAndroidCodeRoot(val moduleId: String, val root: AndroidCodeRoot)

internal class PluginSourceLayout(entries: LinkedHashMap<String, ByteArray>, modulesJson: String) {
    val moduleInputs: List<PluginModuleInput>
    val effectiveModuleRoots: MutableMap<String, List<String>>
    val classModuleOwners: MutableMap<String, String>
    val originalRoots: List<SelectedAndroidCodeRoot>
    init {
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val declaredModules = mapper.readTree(modulesJson).map { node ->
            PluginModuleInput(
                id = node.path("id").asText(),
                codeRoots = node.path("codeRoots").map { canonicalAndroidCodeRoot(it.asText()) },
                codeRootsExplicit = node.path("codeRootsExplicit").asBoolean(false),
                contentIds = node.path("contentIds").map { it.asText() }.toSet(),
                nativePaths = node.path("nativePaths").map { it.asText() }.toSet(),
            )
        }
        require(declaredModules.isNotEmpty() && declaredModules.first().id == "main") {
            "Unified plugin.conf requires the producer main module first"
        }
        require(declaredModules.map { it.id }.distinct().size == declaredModules.size && declaredModules.all {
            it.id.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*"))
        }) { "Module ids must be stable, valid and unique" }
        val environmentRoots = PluginEnvironmentSources.relocate(entries, declaredModules)
        moduleInputs = declaredModules.map { module ->
            module.copy(codeRoots = module.codeRoots + listOfNotNull(environmentRoots[module.id]))
        }
        val declaredRootOwners = linkedMapOf<String, String>()
        moduleInputs.forEach { module ->
            module.codeRoots.forEach { root ->
                val normalized = canonicalAndroidCodeRoot(root)
                val previous = declaredRootOwners.putIfAbsent(normalized, module.id)
                require(previous == null || previous == module.id) {
                    "Code root '$normalized' is assigned to both module $previous and ${module.id}"
                }
                require(previous == null) { "Code root '$normalized' is repeated in module ${module.id}" }
            }
        }
        val secondaryRoots = moduleInputs.drop(1).flatMap { it.codeRoots }.toSet()
        effectiveModuleRoots = linkedMapOf<String, List<String>>()
        moduleInputs.forEach { module ->
            val roots = if (module.id == "main" && !module.codeRootsExplicit) {
                defaultAndroidCodeRoots(entries, secondaryRoots)
            } else module.codeRoots
            effectiveModuleRoots[module.id] = roots.map(::canonicalAndroidCodeRoot)
        }
        val selectedRoots = moduleInputs.flatMap { module ->
            effectiveModuleRoots.getValue(module.id).flatMap { path ->
                androidCodeRoots(entries, listOf(path)).map { root -> SelectedAndroidCodeRoot(module.id, root) }
            }
        }
        val rootClassCandidates = linkedMapOf<String, MutableList<Pair<SelectedAndroidCodeRoot, String>>>()
        selectedRoots.forEach { selected ->
            selected.root.classes.forEach { (logicalPath, bytes) ->
                val internalName = org.objectweb.asm.ClassReader(bytes).className
                val physicalPath = selected.root.prefix?.let { it + logicalPath } ?: "${selected.root.path}!/$logicalPath"
                rootClassCandidates.getOrPut(internalName) { arrayListOf() } += selected to physicalPath
            }
        }
        val rootClassOwners = linkedMapOf<SelectedAndroidCodeRoot, MutableSet<String>>()
        classModuleOwners = linkedMapOf<String, String>()
        rootClassCandidates.forEach { (className, candidates) ->
            val physical = candidates.map { it.second }.distinct()
            require(physical.size == 1) { "Duplicate class across Android code roots: $className (${physical.joinToString()})" }
            val selected = candidates.maxBy { it.first.root.path.trimEnd('/').length }.first
            rootClassOwners.getOrPut(selected) { linkedSetOf() } += className
            classModuleOwners[className] = selected.moduleId
        }
        originalRoots = selectedRoots.map { selected ->
            val selectedClasses = selected.root.classes.filterValues { bytes ->
                org.objectweb.asm.ClassReader(bytes).className in rootClassOwners[selected].orEmpty()
            }.toMap(LinkedHashMap())
            SelectedAndroidCodeRoot(selected.moduleId, AndroidCodeRoot(
                selected.root.path,
                selected.root.prefix,
                selected.root.entries,
                selectedClasses,
            ))
        }

    }
}
