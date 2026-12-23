package org.lsposed.lsprivilege.plugin.host.distribution

import java.security.Provider
import org.bouncycastle.jce.provider.BouncyCastleProvider

/** Android API31 has no platform Ed25519 JCA service; do not replace global providers. */
internal object RepositorySignatureProvider {
    val instance: Provider = BouncyCastleProvider()
}
