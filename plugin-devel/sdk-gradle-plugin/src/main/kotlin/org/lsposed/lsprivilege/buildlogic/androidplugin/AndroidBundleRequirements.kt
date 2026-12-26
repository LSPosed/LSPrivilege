package org.lsposed.lsprivilege.buildlogic.androidplugin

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
        analyzer.setProperty("Require-Capability", requirements.toString())
        return false
    }
}
