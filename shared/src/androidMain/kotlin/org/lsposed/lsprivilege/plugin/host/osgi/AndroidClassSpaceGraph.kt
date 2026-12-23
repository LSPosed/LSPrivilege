package org.lsposed.lsprivilege.plugin.host.osgi

import java.util.Collections
import java.util.IdentityHashMap
import org.osgi.framework.Constants
import org.osgi.framework.namespace.BundleNamespace
import org.osgi.framework.namespace.PackageNamespace
import org.osgi.framework.wiring.BundleCapability
import org.osgi.framework.wiring.BundleWiring

/** Targets are supplied by the connector, never obtained from a provider wiring's managed loader. */
internal data class AndroidClassSpaceTarget(val id: String, val loader: ClassLoader)
internal data class AndroidPackageExport(val packageName: String, val include: String?, val exclude: String?)
internal data class AndroidPackageImport(val provider: AndroidClassSpaceTarget, val export: AndroidPackageExport)
internal data class AndroidRequiredBundle(val provider: AndroidClassSpaceTarget, val reexport: Boolean)
internal class AndroidClassSpaceNode(
    val target: AndroidClassSpaceTarget,
    imports: Map<String, AndroidPackageImport>, exports: List<AndroidPackageExport>, required: List<AndroidRequiredBundle>,
) {
    val imports: Map<String, AndroidPackageImport> = Collections.unmodifiableMap(LinkedHashMap(imports))
    val exports: List<AndroidPackageExport> = Collections.unmodifiableList(exports.toList())
    val required: List<AndroidRequiredBundle> = Collections.unmodifiableList(required.toList())
}

/** One publication barrier for all loader nodes, including mutually dependent bundles. */
internal class AndroidClassSpaceGraph(private val materialLifetime: AndroidMaterialLifetime? = null) {
    fun retainResource(url: java.net.URL): java.net.URL = materialLifetime?.retain(url) ?: url
    @Volatile private var nodes: Map<String, AndroidClassSpaceNode>? = null
    fun node(id: String): AndroidClassSpaceNode = checkNotNull(nodes) { "Android class-space graph has not been frozen" }.getValue(id)

    /** Wiring and capability references are capture-local and do not survive this call. */
    @Synchronized fun capture(targets: Map<BundleWiring, AndroidClassSpaceTarget>) {
        check(nodes == null) { "Android class-space graph is already frozen" }
        require(targets.values.map { it.id }.distinct().size == targets.size) { "Duplicate Android loader node" }
        val byWiring = IdentityHashMap<BundleWiring, AndroidClassSpaceTarget>().apply { putAll(targets) }
        fun requireCurrent(wiring: BundleWiring) {
            check(wiring.bundle.adapt(BundleWiring::class.java) === wiring) { "Resolved revision changed during Android class-space capture: ${wiring.bundle.location}" }
        }
        fun target(wiring: BundleWiring) = checkNotNull(byWiring[wiring]) {
            "UnmappedResolvedProvider: no connector-owned loader for ${wiring.bundle.location}"
        }
        fun export(capability: BundleCapability) = AndroidPackageExport(
            capability.attributes[PackageNamespace.PACKAGE_NAMESPACE] as String,
            capability.directives[Constants.INCLUDE_DIRECTIVE], capability.directives[Constants.EXCLUDE_DIRECTIVE],
        )
        targets.keys.forEach(::requireCurrent)
        val captured = targets.map { (wiring, ownTarget) ->
            val imports = linkedMapOf<String, AndroidPackageImport>()
            wiring.getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE).forEach { wire ->
                val fact = export(wire.capability)
                check(imports.put(fact.packageName, AndroidPackageImport(target(wire.providerWiring), fact)) == null) {
                    "More than one resolved import for ${fact.packageName}"
                }
            }
            val exports = wiring.getCapabilities(PackageNamespace.PACKAGE_NAMESPACE).map(::export)
            val required = wiring.getRequiredWires(BundleNamespace.BUNDLE_NAMESPACE).map { wire ->
                AndroidRequiredBundle(target(wire.providerWiring), wire.requirement.directives[BundleNamespace.REQUIREMENT_VISIBILITY_DIRECTIVE] == BundleNamespace.VISIBILITY_REEXPORT)
            }
            ownTarget.id to AndroidClassSpaceNode(ownTarget, imports, exports, required)
        }.toMap()
        targets.keys.forEach(::requireCurrent)
        nodes = Collections.unmodifiableMap(captured)
    }
}
