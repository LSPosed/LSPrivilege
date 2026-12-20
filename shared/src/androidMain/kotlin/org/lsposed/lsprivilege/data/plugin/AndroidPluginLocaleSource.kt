package org.lsposed.lsprivilege.data.plugin

import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.lsposed.lsprivilege.plugin.host.canonicalPluginLocale

internal class AndroidPluginLocaleSource(context: Context) : ComponentCallbacks {
    private val applicationContext = context.applicationContext
    private val mutableLocale = MutableStateFlow(localeFrom(applicationContext.resources.configuration))
    val locale: StateFlow<String> = mutableLocale.asStateFlow()

    init {
        applicationContext.registerComponentCallbacks(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        mutableLocale.value = localeFrom(newConfig)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() = Unit

    private fun localeFrom(configuration: Configuration): String {
        val selected = configuration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()
        return canonicalPluginLocale(selected.toLanguageTag())
    }
}
