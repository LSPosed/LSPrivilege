package org.lsposed.lsprivilege.plugin.host.osgi

import java.util.Collections
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.lsposed.lsprivilege.plugin.api.internal.ConstructorDependency
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*

internal data class PreparedPackageWire(val packageName: String, val providerLocation: String)
internal data class PreparedProviderMetadata(
    val location: String, val componentName: String, val serviceType: Class<*>, val declaredProductType: Class<*>,
    val dependencies: List<ConstructorDependency>, val wires: List<PreparedPackageWire>,
)

internal data class StandardBindingDiagnostic(val code: String, val subject: String, val detail: String) {
    override fun toString() = "$code: $subject: $detail"
}

internal class StandardProviderRoutes(
    val publication: StandardPublicationRef,
    val exactKey: String,
    val metadata: PreparedProviderMetadata,
    dependencyKeys: Map<String, String>, collectionKeys: Map<String, List<String>>,
    operations: Map<Class<*>, String>, extensions: Map<String, List<String>>,
    operationDiagnostics: Map<String, StandardBindingDiagnostic>, extensionDiagnostics: Map<String, StandardBindingDiagnostic>,
    constructionDiagnostics: List<StandardBindingDiagnostic>, diagnostics: List<StandardBindingDiagnostic>,
) {
    val dependencyKeys = immutableMap(dependencyKeys)
    val collectionKeys = immutableMap(collectionKeys.mapValues { immutableList(it.value) })
    val operations = immutableMap(operations)
    val extensions = immutableMap(extensions.mapValues { immutableList(it.value) })
    val operationDiagnostics = immutableMap(operationDiagnostics)
    val extensionDiagnostics = immutableMap(extensionDiagnostics)
    val constructionDiagnostics = immutableList(constructionDiagnostics)
    val diagnostics = immutableList(diagnostics)
}

/** Frozen business decisions only. Koin still performs creation; Felix still owns package resolution. */
internal class StandardBindingPlan private constructor(
    val hostDomainId: String, val revision: Long, val callerKey: String,
    providers: List<StandardProviderRoutes>, catalogDiagnostics: List<String>,
) {
    val providers = immutableList(providers)
    val catalogDiagnostics = immutableList(catalogDiagnostics)
    val caller: StandardProviderRoutes get() = providers.single { it.exactKey == callerKey }

    companion object {
        fun create(input: StandardPreparationInput, metadata: List<PreparedProviderMetadata>,
            resolveClass: (location: String, name: String) -> Class<*>?): StandardBindingPlan {
            data class Contract(val kind: String, val id: String)
            data class Fact(val location: String, val declaration: StaticPluginDeclaration, val ref: StandardPublicationRef?)
            data class Candidate(val fact: Fact, val metadata: PreparedProviderMetadata, val key: String)
            data class Selection(val keys: List<String>, val type: Class<*>?, val failure: StandardBindingDiagnostic?, val notes: List<StandardBindingDiagnostic>)
            val catalogDiagnostics = arrayListOf<String>()
            val facts = input.features.filter { it.installation in input.eligibleFeatures }.flatMap { feature ->
                feature.bundles.flatMap { bundle ->
                    val location = "bundle:${bundle.id}:${bundle.sha256}"
                    when (val state = bundle.declarationState) {
                        is DeclarationCatalogState.Available -> state.declarations.map { declaration ->
                            Fact(location, declaration, declaration.publication?.let { publication ->
                                StandardPublicationRef(feature.installation, bundle.id, bundle.sha256, declaration.kind, declaration.id, publication.componentName)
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
            fun key(ref: StandardPublicationRef) = JsonArray(listOf(ref.installation.archiveSha256, ref.installation.featureId.toString(),
                ref.bundleId.toString(), ref.bundleSha256, ref.kind, ref.declarationId, ref.componentName).map(::JsonPrimitive)).toString()
            val candidates = facts.filter { it.ref != null }.map { fact ->
                val matches = metadata.filter { it.location == fact.location && it.componentName == fact.ref!!.componentName }
                check(matches.size == 1) { "PublicationMetadataMismatch: ${fact.ref}" }
                val original = matches.single()
                val copied = original.copy(dependencies = immutableList(original.dependencies), wires = immutableList(original.wires))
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
                fun select(identity: Contract, requiredType: Class<*>? = null): Selection {
                    val declarations = contracts.getValue(identity)
                    val subject = "${requester.key}/${identity.kind}/${identity.id}"
                    fun failure(code: String, detail: String) = Selection(emptyList(), requiredType,
                        StandardBindingDiagnostic(code, subject, detail), emptyList())
                    val shapes = declarations.map { it.declaration.shape }.filter { it.status == "AVAILABLE" }.mapNotNull { it.value }.distinct()
                    if (shapes.size > 1) return failure("ContractShapeConflict", "Different exact shapes in the effective contract space")
                    if (catalogDiagnostics.isNotEmpty()) return failure("ContractMetadataUnavailable",
                        "Cannot prove the candidate set is complete while eligible declaration catalogs are uninterpretable: $catalogDiagnostics")
                    val shapeGaps = declarations.flatMap { it.declaration.shape.gaps }.distinct()
                    val incompleteShape = declarations.any { it.declaration.shape.status != "AVAILABLE" }
                    val shapeNote = if (incompleteShape) listOf(StandardBindingDiagnostic("ContractMetadataUnavailable", subject,
                        "Compatibility projection incomplete: $shapeGaps")) else emptyList()
                    val selected = candidates.filter { contract(it.fact) == identity && applicable(it) }
                    val points = declarations.map { it.declaration }.filter { it.kind == "extension-point" }
                    val cardinalities = points.mapNotNull { it.cardinality }.distinct()
                    if (identity.kind == "extension-point" && cardinalities.size != 1)
                        return failure("ContractMetadataUnavailable", "Point cardinality has no unique declaration")
                    val multiple = identity.kind == "extension-point" && cardinalities.single() == "MULTIPLE"
                    if (!multiple && selected.size != 1) return failure(
                        if (identity.kind == "operation") if (selected.isEmpty()) "MissingOperation" else "AmbiguousOperation"
                        else if (selected.isEmpty()) "MissingExtensionSelection" else "AmbiguousExtensionSelection",
                        "Exact candidates: ${selected.map { it.key }}")
                    val types = declarations.map(::contractType).distinct()
                    val resolved = types.mapNotNull { resolveClass(requester.fact.location, it) }.distinct()
                    val type = requiredType ?: resolved.singleOrNull()
                    if (type == null || type !in resolved) return failure("ClassSpaceMismatch", "No unique requester-resolved contract Class: $types")
                    if (selected.any { !type.isAssignableFrom(it.metadata.serviceType) })
                        return failure("ClassSpaceMismatch", "Selected member is not assignable; complete selection retained as failed")
                    // The same actual contract Class needs no cross-implementation structural substitute.
                    if (incompleteShape && selected.any { it.metadata.serviceType !== type })
                        return failure("ContractMetadataUnavailable", "Cross-Class compatibility still needs an exact shape: $shapeGaps")
                    return Selection(selected.map { it.key }, type, null, shapeNote)
                }
                val operations = linkedMapOf<Class<*>, String>()
                val extensions = linkedMapOf<String, List<String>>()
                val operationErrors = linkedMapOf<String, StandardBindingDiagnostic>()
                val extensionErrors = linkedMapOf<String, StandardBindingDiagnostic>()
                val ambiguousTypes = hashSetOf<Class<*>>()
                contracts.keys.filter { it.kind == "operation" }.sortedBy { it.id }.forEach { identity ->
                    val selection = select(identity)
                    notes += selection.notes
                    val names = contracts.getValue(identity).map(::contractType).distinct()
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
                        else identity.kind == "operation" && contracts.getValue(identity).any { fact ->
                            contractType(fact) == dependency.contract.name && resolveClass(requester.fact.location, contractType(fact)) === dependency.contract
                        }
                    }
                    if (identities.size != 1) constructionErrors += StandardBindingDiagnostic("UnresolvedDependency", "${requester.key}/${dependency.parameter}",
                        "No unique declared business contract: ${dependency.contract.name}, point=${dependency.point}")
                    else {
                        val selection = select(identities.single(), dependency.contract)
                        notes += selection.notes
                        if (selection.failure != null) constructionErrors += selection.failure
                        else if (dependency.point == null) dependencies[dependency.parameter] = selection.keys.single()
                        else collections[dependency.parameter] = selection.keys
                    }
                }
                StandardProviderRoutes(requireNotNull(requester.fact.ref).snapshot(), requester.key, requester.metadata,
                    dependencies, collections, operations, extensions, operationErrors, extensionErrors, constructionErrors, notes)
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
