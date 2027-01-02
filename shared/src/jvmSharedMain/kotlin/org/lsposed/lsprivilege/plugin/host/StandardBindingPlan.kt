package org.lsposed.lsprivilege.plugin.host

import java.util.Collections
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.lsposed.lsprivilege.plugin.api.internal.ConstructorDependency
import org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider
import org.lsposed.lsprivilege.plugin.host.distribution.*

internal data class PreparedProviderMetadata(
    val location: String, val publicationId: String, val provider: PluginDefinitionProvider,
    val serviceType: Class<*>, val declaredProductType: Class<*>,
    val dependencies: List<ConstructorDependency>,
    val extensionPointId: String? = null,
    val contractId: String? = null,
    val resourceReader: DeclarationResourceReader? = null,
    val resourceReaderTypes: org.lsposed.lsprivilege.plugin.api.internal.ResourceReaderTypes? = null,
)

internal data class StandardBindingDiagnostic(val code: String, val subject: String, val detail: String,
    val candidates: List<StandardPublicationRef> = emptyList(), val contractKind: String? = null, val contractId: String? = null) {
    override fun toString() = "$code: $subject: $detail"
}

internal class StandardProviderRoutes(
    val publication: StandardPublicationRef,
    val exactKey: String,
    val metadata: PreparedProviderMetadata,
    dependencyKeys: Map<String, String>, collectionKeys: Map<String, List<String>>,
    operations: Map<Class<*>, String>, missingOperations: List<Class<*>>, extensions: Map<String, List<String>>,
    operationDiagnostics: Map<String, StandardBindingDiagnostic>, extensionDiagnostics: Map<String, StandardBindingDiagnostic>,
    constructionDiagnostics: List<StandardBindingDiagnostic>, diagnostics: List<StandardBindingDiagnostic>,
    val operationEntries: List<OperationEntryReferences> = emptyList(),
    selectionChoices: Map<Pair<String, String>, () -> StandardSelectionChoice> = emptyMap(),
    constructionContracts: Set<Pair<String, String>> = emptySet(),
    operationContracts: Map<String, List<String>> = emptyMap(),
) {
    val moduleIdentity = projectModuleIdentity(projectIdentity(publication.installation.featureId),
        publication.bundleId)
    val exactReference = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
        moduleIdentity, metadata.contractId ?: publication.declarationId, publication.declarationId)
    val dependencyKeys = immutableMap(dependencyKeys)
    val collectionKeys = immutableMap(collectionKeys.mapValues { immutableList(it.value) })
    val operations = immutableMap(operations)
    val missingOperations = immutableList(missingOperations)
    val extensions = immutableMap(extensions.mapValues { immutableList(it.value) })
    val operationDiagnostics = immutableMap(operationDiagnostics)
    val extensionDiagnostics = immutableMap(extensionDiagnostics)
    val constructionDiagnostics = immutableList(constructionDiagnostics)
    val diagnostics = immutableList(diagnostics)
    private val selectionChoices = immutableMap(selectionChoices)
    fun selectionChoice(kind: String, id: String): StandardSelectionChoice? = selectionChoices[kind to id]?.invoke()
    val constructionContracts = Collections.unmodifiableSet(constructionContracts.toSet())
    val operationContracts = immutableMap(operationContracts.mapValues { immutableList(it.value) })

    fun hasKnownUse(kind: String, id: String): Boolean = (kind to id) in constructionContracts ||
        kind == "operation" && operationEntries.any { entry -> entry.requests.any { request ->
            id in operationContracts[request.type].orEmpty()
        } }
}

/** Frozen caller bindings and generated construction keys for one captured publication set. */
internal class StandardBindingPlan private constructor(
    val hostDomainId: String, val revision: Long, val callerKey: String,
    providers: List<StandardProviderRoutes>, catalogDiagnostics: List<String>,
) {
    val providers = immutableList(providers)
    val catalogDiagnostics = immutableList(catalogDiagnostics)
    val caller: StandardProviderRoutes get() = providers.single { it.exactKey == callerKey }

    /** Inspect only the requested entry and its selected construction/call dependencies. */
    fun prepareEntry(publication: StandardPublicationRef, name: String? = null, descriptor: String? = null): StandardEntryPreparation =
        inspectEntry(publication, name, descriptor, collectChoices = false).preparation

    fun inspectEntry(publication: StandardPublicationRef, name: String? = null, descriptor: String? = null,
        collectChoices: Boolean = true): StandardEntryInspection {
        val choices = linkedMapOf<Triple<InstalledFeatureIdentity, String, String>, StandardOperationChoice>()
        val editable = linkedMapOf<Triple<InstalledFeatureIdentity, String, String>, StandardSelectionChoice>()
        val failures = arrayListOf<StandardBindingDiagnostic>()
        val visited = hashSetOf<Triple<String, String?, String?>>()
        fun track(routes: StandardProviderRoutes, kind: String, id: String) {
            val key = Triple(routes.publication.installation, kind, id)
            if (!collectChoices || key in editable) return
            routes.selectionChoice(kind, id)?.let {
                editable[key] = it
            }
        }
        fun diagnostic(routes: StandardProviderRoutes, issue: StandardBindingDiagnostic) {
            if (issue.code in setOf("AmbiguousOperation", "AmbiguousExtensionSelection") && issue.candidates.isNotEmpty()) {
                val kind = requireNotNull(issue.contractKind); val contract = requireNotNull(issue.contractId)
                choices[Triple(routes.publication.installation, kind, contract)] = StandardOperationChoice(
                    routes.publication, kind, contract, issue.candidates)
            } else failures += issue
        }
        fun visit(routes: StandardProviderRoutes, method: String?, desc: String?) {
            if (!visited.add(Triple(routes.exactKey, method, desc))) return
            routes.constructionContracts.forEach { (kind, id) -> track(routes, kind, id) }
            routes.constructionDiagnostics.forEach { diagnostic(routes, it) }
            (routes.dependencyKeys.values + routes.collectionKeys.values.flatten()).distinct().forEach { key ->
                visit(providers.single { it.exactKey == key }, null, null)
            }
            val entries = routes.operationEntries.filter { it.name == "<construction>" || it.name == method && it.descriptor == desc }
            if (method != null && entries.none { it.name == method && it.descriptor == desc }) {
                failures += StandardBindingDiagnostic("EntryFactsUnavailable", routes.exactKey, "$method$desc")
            }
            entries.forEach { entry ->
                if (entry.name == "<construction>" || name != null) entry.unknown.forEach { failures += StandardBindingDiagnostic("UnknownOperationRequirement", routes.exactKey, it) }
                entry.requests.forEach { request ->
                    val error = routes.operationDiagnostics[request.type]
                    if (!request.conditional && !(request.optional && error?.code == "MissingOperation")) {
                        routes.operationContracts[request.type].orEmpty().forEach { track(routes, "operation", it) }
                    }
                    if (request.optional && error?.code == "MissingOperation") {
                        // Even a null-guarded call cannot execute when the captured optional binding is absent.
                    } else if (request.conditional) {
                        failures += StandardBindingDiagnostic("UnknownOperationRequirement", routes.exactKey,
                            "Conditional binding/call: ${request.type}/${request.method.orEmpty()}")
                    } else if (request.dependency) {
                        val dependencies = routes.metadata.dependencies.filter { it.contract.name == request.type && it.point == null }
                        val selected = dependencies.mapNotNull { routes.dependencyKeys[it.parameter] }.distinct()
                        if (selected.size == 1) visit(providers.single { it.exactKey == selected.single() }, request.method, request.descriptor)
                        else if (dependencies.isEmpty()) failures += StandardBindingDiagnostic("UnknownOperationRequirement", routes.exactKey,
                            "Field receiver is not a generated injected dependency: ${request.type}")
                        // An unresolved injected dependency already has its precise construction diagnostic.
                    } else if (error != null) {
                        if (!(request.optional && error.code == "MissingOperation")) diagnostic(routes, error)
                    } else {
                        val selected = routes.operations.entries.singleOrNull { it.key.name == request.type }
                        if (selected == null) failures += StandardBindingDiagnostic("UnresolvedOperationReference", routes.exactKey, request.type)
                        else visit(providers.single { it.exactKey == selected.value }, request.method, request.descriptor)
                    }
                }
            }
        }
        visit(providers.single { it.publication == publication }, name, descriptor)
        val preparation = when {
            failures.isNotEmpty() -> StandardEntryPreparation.Unavailable(failures.distinct())
            choices.isNotEmpty() -> StandardEntryPreparation.NeedsSelection(hostDomainId, revision, publication, name, descriptor, choices.values.toList())
            else -> StandardEntryPreparation.Ready
        }
        return StandardEntryInspection(preparation, editable.values.toList())
    }

    fun inspectSelection(publication: StandardPublicationRef, kind: String, id: String): StandardSelectionChoice? =
        providers.single { it.publication == publication }.selectionChoice(kind, id)

    /** Creates definitions, not products. Context and business construction happen only on demand. */
    fun definitions(): org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph {
        val definitions = providers.map { routes ->
            val input = org.lsposed.lsprivilege.plugin.api.internal.DefinitionInput(
                routes.exactKey,
                routes.dependencyKeys, routes.collectionKeys,
            )
            val definition = routes.metadata.provider.definition(input)
            require(definition.exactKey == routes.exactKey) { "Definition changed its captured publication key" }
            org.lsposed.lsprivilege.plugin.api.internal.CallerDefinition(routes.exactKey) { lookup ->
                val prepared = prepareEntry(routes.publication)
                if (prepared != StandardEntryPreparation.Ready) throw StandardEntryPreparationException(prepared)
                definition.create(lookup).also { product ->
                    require(routes.metadata.declaredProductType.isInstance(product) && routes.metadata.serviceType.isInstance(product)) {
                        "Factory product differs from its declared Class: ${routes.exactKey}"
                    }
                }
            }
        }
        return org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph(definitions)
    }

    internal fun contextFor(
        plugin: org.lsposed.lsprivilege.plugin.api.PluginIdentity,
        graph: org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph,
        create: (org.lsposed.lsprivilege.plugin.api.PluginIdentity, org.lsposed.lsprivilege.plugin.api.Operations,
            org.lsposed.lsprivilege.plugin.api.ExtensionArea) -> org.lsposed.lsprivilege.plugin.api.PluginContext,
    ): org.lsposed.lsprivilege.plugin.api.PluginContext {
        val pluginRoutes = providers.filter { it.moduleIdentity.plugin == plugin }
        val operationKeys = linkedMapOf<Class<*>, String>()
        pluginRoutes.forEach { routes -> routes.operations.forEach { (type, key) ->
            val prior = operationKeys.putIfAbsent(type, key)
            require(prior == null || prior == key) { "Plugin has inconsistent frozen Operation selections: ${type.name}" }
        } }
        val operationDiagnostics = pluginRoutes.flatMap { it.operationDiagnostics.entries }.associate { it.toPair() }
        val operations = ScopedOperations(operationKeys.mapValues { (_, key) -> { graph.get(key) } },
            operationDiagnostics, pluginRoutes.flatMap { it.missingOperations }.toSet())
        fun extensionKeys(point: String, allowAbsentPoint: Boolean = false): List<String> {
            val selections = pluginRoutes.mapNotNull { it.extensions[point] }.distinct()
            require(selections.size <= 1) { "Plugin has inconsistent frozen contribution selections: $point" }
            val failure = pluginRoutes.firstNotNullOfOrNull { it.extensionDiagnostics[point] }
            if (selections.isEmpty() && failure == null && allowAbsentPoint) return emptyList()
            return selections.singleOrNull() ?: error(failure?.toString() ?: "No frozen extension point: $point")
        }
        val extensions = object : ResourceReaderExtensionArea {
            override fun resourceReaders(): List<ResourceReaderCandidate> {
                val point = "lsprivilege.resource-reader"
                return extensionKeys(point, allowAbsentPoint = true).map { key ->
                    val selected = providers.single { it.exactKey == key }
                    require(org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader::class.java.isAssignableFrom(selected.metadata.serviceType)) {
                        "ResourceReader Class identity differs: $key"
                    }
                    ResourceReaderCandidate(key, requireNotNull(selected.metadata.resourceReaderTypes),
                        requireNotNull(selected.metadata.resourceReader),
                        (selected.metadata.serviceType.classLoader as? CapturedRuntimeClassLoader)?.containerOrigin) {
                        @Suppress("UNCHECKED_CAST")
                        (graph.get(key) as org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader<Any?, Any>)
                    }
                }
            }

            private fun <T : Any> selected(point: org.lsposed.lsprivilege.plugin.api.ExtensionPointName<T>): List<StandardProviderRoutes> {
                val keys = extensionKeys(point.name)
                return keys.map { key -> providers.single { it.exactKey == key } }.also { selected ->
                    selected.forEach { provider ->
                        require(point.type.isAssignableFrom(provider.metadata.serviceType)) {
                            "Extension Class identity differs for ${point.name}: ${provider.exactKey}"
                        }
                    }
                }
            }

            override fun <T : Any> references(point: org.lsposed.lsprivilege.plugin.api.ExtensionPointName<T>): List<org.lsposed.lsprivilege.plugin.api.ExactExtensionRef> =
                selected(point).map { it.exactReference }

            override fun <T : Any> extensions(point: org.lsposed.lsprivilege.plugin.api.ExtensionPointName<T>): List<T> =
                selected(point).map { point.type.cast(graph.get(it.exactKey)) }
        }
        return create(plugin, operations, extensions)
    }

    companion object {
        fun create(input: StandardPreparationInput, metadata: List<PreparedProviderMetadata>,
            resolveClass: (location: String, name: String) -> Class<*>?): StandardBindingPlan {
            data class Contract(val kind: String, val id: String)
            data class Fact(val location: String, val declaration: StaticPluginDeclaration, val ref: StandardPublicationRef?,
            )
            data class Candidate(val fact: Fact, val metadata: PreparedProviderMetadata, val key: String)
            data class Selection(val keys: List<String>, val type: Class<*>?, val failure: StandardBindingDiagnostic?, val notes: List<StandardBindingDiagnostic>)
            val catalogDiagnostics = arrayListOf<String>()
            val facts = input.features.filter { it.installation in input.eligibleFeatures }.flatMap { feature ->
                feature.bundles.flatMap { bundle ->
                    val location = bundle.location
                    when (val state = bundle.declarationState) {
                        is DeclarationCatalogState.Available -> state.declarations.map { declaration ->
                            Fact(location, declaration, declaration.publication?.let { publication ->
                                StandardPublicationRef(feature.installation, bundle.id, declaration.kind, declaration.id, publication.publicationId)
                            })
                        }
                        else -> { catalogDiagnostics += "${feature.installation}/${bundle.id}: $state"; emptyList() }
                    }
                }
            }
            fun contract(fact: Fact): Contract = fact.declaration.let { declaration ->
                declaration.contract?.let { Contract(it.kind, it.id) } ?: Contract(declaration.kind, declaration.id)
            }
            fun contractType(fact: Fact) = fact.declaration.contract?.type ?: fact.declaration.type
            fun key(ref: StandardPublicationRef) = JsonArray(listOf(ref.installation.featureId.toString(),
                ref.bundleId.toString(), ref.kind, ref.declarationId, ref.publicationId).map(::JsonPrimitive)).toString()
            val candidates = facts.filter { it.ref != null }.map { fact ->
                val matches = metadata.filter { it.location == fact.location && it.publicationId == fact.ref!!.publicationId }
                check(matches.size == 1) { "PublicationMetadataMismatch: ${fact.ref}" }
                val original = matches.single()
                val copied = original.copy(dependencies = immutableList(original.dependencies))
                Candidate(fact, copied, key(fact.ref!!))
            }.sortedBy { it.key }
            check(candidates.map { it.key }.distinct().size == candidates.size) { "DuplicatePublicationIdentity" }
            val contracts = facts.groupBy(::contract)
            fun applicable(candidate: Candidate): Boolean = candidate.fact.declaration.let { declaration ->
                if (declaration.contract?.kind == "extension-point") true
                else input.domain.record.executionDomain.name in declaration.domains ||
                    declaration.callables.any { input.domain.record.executionDomain.name in it.domains }
            }
            val routes = candidates.map { requester ->
                val notes = arrayListOf<StandardBindingDiagnostic>()
                val selectionQueries = linkedMapOf<Contract, MutableList<() -> StandardSelectionChoice>>()
                val constructionContracts = linkedSetOf<Pair<String, String>>()
                val operationContracts = linkedMapOf<String, MutableList<String>>()
                fun resolveSelection(identity: Contract, requiredType: Class<*>? = null, editing: Boolean = false): Selection {
                    val declarations = contracts.getValue(identity)
                    val subject = "${requester.key}/${identity.kind}/${identity.id}"
                    fun failure(code: String, detail: String, type: Class<*>? = requiredType,
                        choices: List<StandardPublicationRef> = emptyList()) = Selection(emptyList(), type,
                        StandardBindingDiagnostic(code, subject, detail, choices, identity.kind, identity.id), emptyList())
                    val shapes = declarations.map { it.declaration.shape }.filter { it.status == "AVAILABLE" }.mapNotNull { it.value }.distinct()
                    if (shapes.size > 1) return failure("ContractShapeConflict", "Different exact shapes in the effective contract space")
                    val defaults = declarations.map { it.declaration.shape.defaultArguments.sorted() }.distinct()
                    if (defaults.size > 1) return failure("ContractDefaultConflict", "Different optional parameter contracts in the effective contract space")
                    if (catalogDiagnostics.isNotEmpty()) return failure("ContractMetadataUnavailable",
                        "Cannot prove the candidate set is complete while eligible declaration catalogs are uninterpretable: $catalogDiagnostics")
                    val shapeGaps = declarations.flatMap { it.declaration.shape.gaps }.distinct()
                    val incompleteShape = declarations.any { it.declaration.shape.status != "AVAILABLE" }
                    val shapeNote = if (incompleteShape) listOf(StandardBindingDiagnostic("ContractMetadataUnavailable", subject,
                        "Compatibility projection incomplete: $shapeGaps")) else emptyList()
                    val eligible = candidates.filter { contract(it.fact) == identity && applicable(it) }
                    val saved = input.domain.record.selections.filter {
                        it.caller == requester.fact.ref!!.installation && it.contractKind == identity.kind && it.contractId == identity.id
                    }.map { it.implementation }.distinct()
                    val explicit = saved.singleOrNull()
                    val points = declarations.map { it.declaration }.filter { it.kind == "extension-point" }
                    val cardinalities = points.mapNotNull { it.cardinality }.distinct()
                    if (identity.kind == "extension-point" && cardinalities.size != 1)
                        return failure("ContractMetadataUnavailable", "Point cardinality has no unique declaration")
                    val multiple = identity.kind == "extension-point" && cardinalities.single() == "MULTIPLE"
                    if (editing && multiple) return failure("MultipleSelectionNotEditable", "MULTIPLE preserves the complete contribution set")
                    if (multiple && explicit != null) return failure("InvalidMultipleSelection", "MULTIPLE preserves the complete contribution set")
                    if (!editing && saved.size > 1) return failure(
                        if (identity.kind == "operation") "AmbiguousOperation" else "AmbiguousExtensionSelection",
                        "Conflicting publication-level choices require one plugin-level selection", choices = eligible.map { requireNotNull(it.fact.ref) })
                    val selected = if (editing || explicit == null) eligible else eligible.filter { it.fact.ref == explicit }
                    if (!editing && explicit != null && selected.size != 1) return failure("SelectedPublicationUnavailable",
                        "The exact captured selection is missing or inapplicable: $explicit")
                    val types = declarations.map(::contractType).distinct()
                    val resolved = types.mapNotNull { resolveClass(requester.fact.location, it) }.distinct()
                    val type = requiredType ?: resolved.singleOrNull()
                    if (type == null || type !in resolved) return failure("ClassSpaceMismatch", "No unique requester-resolved contract Class: $types")
                    if (selected.any { !type.isAssignableFrom(it.metadata.serviceType) })
                        return failure("ClassSpaceMismatch", "Selected member is not assignable; complete selection retained as failed")
                    // The same actual contract Class needs no cross-implementation structural substitute.
                    if (incompleteShape && selected.any { it.metadata.serviceType !== type })
                        return failure("ContractMetadataUnavailable", "Cross-Class compatibility still needs an exact shape: $shapeGaps")
                    if (!multiple && (selected.isEmpty() || !editing && selected.size != 1)) return failure(
                        if (identity.kind == "operation") if (selected.isEmpty()) "MissingOperation" else "AmbiguousOperation"
                        else if (selected.isEmpty()) "MissingExtensionSelection" else "AmbiguousExtensionSelection",
                        "Exact candidates: ${selected.map { it.key }}", type, selected.map { requireNotNull(it.fact.ref) })
                    return Selection(selected.map { it.key }, type, null, shapeNote)
                }
                fun select(identity: Contract, requiredType: Class<*>? = null): Selection {
                    val selected = resolveSelection(identity, requiredType)
                    selectionQueries.getOrPut(identity) { arrayListOf() }.add {
                        val complete = resolveSelection(identity, requiredType, editing = true)
                        val explicit = input.domain.record.selections.filter {
                            it.caller == requester.fact.ref!!.installation && it.contractKind == identity.kind && it.contractId == identity.id
                        }.map { it.implementation }.distinct().singleOrNull()
                        val completeCandidates = complete.keys.map { candidateKey -> requireNotNull(candidates.single { it.key == candidateKey }.fact.ref) }
                        StandardSelectionChoice(
                            StandardOperationChoice(requireNotNull(requester.fact.ref), identity.kind, identity.id, completeCandidates),
                            explicit ?: selected.keys.singleOrNull()?.let { key -> candidates.single { it.key == key }.fact.ref },
                            selected.failure, complete.failure,
                        )
                    }
                    return selected
                }
                val operations = linkedMapOf<Class<*>, String>()
                val missingOperations = linkedSetOf<Class<*>>()
                val extensions = linkedMapOf<String, List<String>>()
                val operationErrors = linkedMapOf<String, StandardBindingDiagnostic>()
                val extensionErrors = linkedMapOf<String, StandardBindingDiagnostic>()
                val ambiguousTypes = hashSetOf<Class<*>>()
                contracts.keys.filter { it.kind == "operation" }.sortedBy { it.id }.forEach { identity ->
                    val selection = select(identity)
                    notes += selection.notes
                    val names = contracts.getValue(identity).map(::contractType).distinct()
                    names.forEach { operationContracts.getOrPut(it) { arrayListOf() }.add(identity.id) }
                    if (selection.failure?.code == "MissingOperation") missingOperations += requireNotNull(selection.type)
                    if (selection.failure != null) names.forEach { name ->
                        operationErrors[name] = selection.failure
                        operations.keys.filter { it.name == name }.toList().forEach(operations::remove)
                    }
                    else {
                        val type = requireNotNull(selection.type)
                        val prior = operations[type]
                        if (type in ambiguousTypes || prior != null && prior != selection.keys.single()) {
                            ambiguousTypes += type
                            operations.remove(type)
                            operationErrors[type.name] = StandardBindingDiagnostic("AmbiguousOperation", requester.key, "More than one business contract uses this Class")
                        } else if (type.name !in operationErrors) operations[type] = selection.keys.single()
                    }
                }
                contracts.keys.filter { it.kind == "extension-point" }.sortedBy { it.id }.forEach { identity ->
                    val selection = select(identity)
                    notes += selection.notes
                    if (selection.failure != null) extensionErrors[identity.id] = selection.failure else extensions[identity.id] = selection.keys
                }
                val dependencies = linkedMapOf<String, String>()
                val collections = linkedMapOf<String, List<String>>()
                val constructionErrors = arrayListOf<StandardBindingDiagnostic>()
                if (!applicable(requester)) constructionErrors += StandardBindingDiagnostic("CallerDomainInapplicable", requester.key,
                    "Publication does not apply to captured domain ${input.domain.record.executionDomain}")
                requester.metadata.dependencies.forEach { dependency ->
                    val identities = contracts.keys.filter { identity ->
                        if (dependency.point != null) identity.kind == "extension-point" && identity.id == dependency.point
                        else identity.kind in setOf("operation", "extension-point") && contracts.getValue(identity).any { fact ->
                            contractType(fact) == dependency.contract.name && resolveClass(requester.fact.location, contractType(fact)) === dependency.contract
                        }
                    }
                    if (identities.size != 1) constructionErrors += StandardBindingDiagnostic("UnresolvedDependency", "${requester.key}/${dependency.parameter}",
                        "No unique declared business contract: ${dependency.contract.name}, point=${dependency.point}")
                    else {
                        constructionContracts += identities.single().let { it.kind to it.id }
                        val selection = select(identities.single(), dependency.contract)
                        notes += selection.notes
                        if (selection.failure != null) constructionErrors += selection.failure
                        else if (dependency.point == null) {
                            if (selection.keys.size == 1) dependencies[dependency.parameter] = selection.keys.single()
                            else constructionErrors += StandardBindingDiagnostic("UnresolvedDependency", "${requester.key}/${dependency.parameter}",
                                "A scalar dependency requires exactly one selected publication; found ${selection.keys.size}")
                        }
                        else collections[dependency.parameter] = selection.keys
                    }
                }
                StandardProviderRoutes(requireNotNull(requester.fact.ref).snapshot(), requester.key, requester.metadata,
                    dependencies, collections, operations, missingOperations.toList(), extensions, operationErrors, extensionErrors, constructionErrors, notes,
                    requester.fact.declaration.operationEntries,
                    selectionQueries.mapKeys { it.key.kind to it.key.id }.mapValues { (_, queries) -> {
                        val checked = queries.map { it() }
                        val first = checked.first()
                        first.copy(selectionFailure = checked.firstNotNullOfOrNull { it.selectionFailure },
                            unavailable = checked.firstNotNullOfOrNull { it.unavailable } ?: checked.takeIf {
                                it.any { result -> result.choice.candidates.toSet() != first.choice.candidates.toSet() }
                            }?.let { StandardBindingDiagnostic("ClassSpaceMismatch", requester.key,
                                "Requester types do not prove the same complete candidate set") })
                    } }, constructionContracts, operationContracts)
            }
            val root = requireNotNull(input.domain.record.caller)
            val caller = routes.singleOrNull { it.publication == root }
                ?: error("CallerPublicationUnavailable: $root")
            return StandardBindingPlan(input.domain.record.hostDomainId, input.domain.revision, caller.exactKey, routes, catalogDiagnostics)
        }
    }
}

private fun <T> immutableList(value: List<T>): List<T> = Collections.unmodifiableList(value.toList())
private fun <K, V> immutableMap(value: Map<K, V>): Map<K, V> = Collections.unmodifiableMap(LinkedHashMap(value))

internal data class StandardOperationChoice(val caller: StandardPublicationRef, val contractKind: String,
    val contractId: String, val candidates: List<StandardPublicationRef>)
internal data class StandardSelectionChoice(val choice: StandardOperationChoice, val selected: StandardPublicationRef?,
    val selectionFailure: StandardBindingDiagnostic?, val unavailable: StandardBindingDiagnostic?)
internal data class StandardEntryInspection(val preparation: StandardEntryPreparation, val choices: List<StandardSelectionChoice>)
internal sealed interface StandardEntryPreparation {
    data object Ready : StandardEntryPreparation
    data class NeedsSelection(val hostDomainId: String, val revision: Long, val publication: StandardPublicationRef,
        val entryName: String?, val descriptor: String?, val choices: List<StandardOperationChoice>) : StandardEntryPreparation
    data class Unavailable(val diagnostics: List<StandardBindingDiagnostic>) : StandardEntryPreparation
}
internal class StandardEntryPreparationException(val preparation: StandardEntryPreparation) :
    IllegalStateException("Host entry is not prepared: $preparation")
