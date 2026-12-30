package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.ObjectMapper

/** Optional product information written into the one generated plugin.conf. */
class PluginPresentationDeclaration {
    var displayName: String? = null
    var description: String? = null
    var versionName: String? = null
    var versionCode: Int? = null
    var author: String? = null
    var updateUrl: String? = null
    var icon: String? = null

    fun json(): String {
        val values = linkedMapOf<String, Any>()
        listOf(
            "displayName" to displayName,
            "description" to description,
            "versionName" to versionName,
            "author" to author,
            "updateUrl" to updateUrl,
            "icon" to icon,
        ).forEach { (name, value) ->
            value?.let {
                require(it.isNotBlank()) { "Plugin presentation $name must not be blank" }
                values[name] = it
            }
        }
        versionCode?.let { values["versionCode"] = it }
        return ObjectMapper().writeValueAsString(values)
    }
}
