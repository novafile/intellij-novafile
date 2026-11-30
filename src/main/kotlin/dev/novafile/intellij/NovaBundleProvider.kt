package dev.novafile.intellij

import com.intellij.openapi.extensions.PluginAware
import com.intellij.openapi.extensions.PluginDescriptor
import org.jetbrains.plugins.textmate.api.TextMateBundleProvider
import org.jetbrains.plugins.textmate.api.TextMateBundleProvider.PluginBundle

/** Registers the NOVA TextMate bundle shipped in the plugin's `bundle` directory. */
class NovaBundleProvider : TextMateBundleProvider, PluginAware {
    private var plugin: PluginDescriptor? = null

    override fun setPluginDescriptor(pluginDescriptor: PluginDescriptor) {
        plugin = pluginDescriptor
    }

    override fun getBundles(): List<PluginBundle> {
        val path = plugin?.pluginPath ?: return emptyList()
        return listOf(PluginBundle("NOVA", path.resolve("bundle")))
    }
}
