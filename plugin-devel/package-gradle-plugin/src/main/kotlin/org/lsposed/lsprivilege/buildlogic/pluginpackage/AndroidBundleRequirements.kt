package org.lsposed.lsprivilege.buildlogic.pluginpackage

import aQute.bnd.header.Attrs
import aQute.bnd.header.Parameters
import aQute.bnd.osgi.Analyzer
import aQute.bnd.service.AnalyzerPlugin

/** Adds platform facts to the builder without deleting author-supplied requirements. */
class AndroidBundleRequirements : AnalyzerPlugin {
    override fun analyzeJar(analyzer: Analyzer): Boolean {
        analyzer.setProperty("-noee", "true")
        val requirements = Parameters(analyzer.getProperty("Require-Capability"))
        val minSdk = requireNotNull(analyzer.getProperty("-sdk-android-min")).toInt()
        requirements.add("org.lsposed.lsprivilege.android", Attrs().apply {
            put("filter:", "(sdk>=$minSdk)")
        })
        val components = Parameters(analyzer.getProperty("Service-Component"))
        val sdkComponents = analyzer.jar.resources.keys.filter { it.startsWith("OSGI-INF/lsprivilege/") && it.endsWith(".xml") }
        sdkComponents.forEach { if (!components.containsKey(it)) components.add(it, Attrs()) }
        if (components.isNotEmpty()) analyzer.setProperty("Service-Component", components.toString())
        if (sdkComponents.isNotEmpty()) {
            requirements.add("osgi.extender", Attrs().apply {
                put("filter:", "(&(osgi.extender=osgi.component)(version>=1.4.0)(!(version>=2.0.0)))")
            })
        }
        analyzer.setProperty("Require-Capability", requirements.toString())
        return false
    }
}
