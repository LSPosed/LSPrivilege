package org.lsposed.lsprivilege.data.plugin

import android.content.ContentResolver
import android.net.Uri
import java.io.InputStream
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind

internal class AndroidContentUriPluginArchiveSource(
    private val resolver: ContentResolver,
    private val uri: Uri,
    override val expectedLength: Long? = null,
    override val expectedSha256: String? = null,
) : PluginArchiveSource {
    override val fact = PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)

    override fun openStream(): InputStream = requireNotNull(resolver.openInputStream(uri)) {
        "content provider returned no plugin archive stream"
    }
}
