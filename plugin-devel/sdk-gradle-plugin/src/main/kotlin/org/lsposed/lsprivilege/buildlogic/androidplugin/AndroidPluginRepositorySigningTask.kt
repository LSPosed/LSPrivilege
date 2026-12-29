package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.ObjectMapper
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*
import org.gradle.work.DisableCachingByDefault

/** Explicit publishing action; ordinary packaging never reads a signing key. */
@DisableCachingByDefault(because = "Signing reads a release key only during execution")
abstract class AndroidPluginRepositorySigningTask : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val repositoryDirectory: DirectoryProperty
    @get:Internal abstract val privateKeyFile: RegularFileProperty
    @get:Input abstract val keyId: Property<String>
    @get:OutputDirectory abstract val signedRepository: DirectoryProperty

    init { outputs.upToDateWhen { false } }

    @TaskAction fun publish() {
        require(keyId.get().matches(Regex("[A-Za-z0-9._-]+")))
        val input = repositoryDirectory.get().asFile
        val raw = input.resolve("repository-catalog.json").readBytes()
        val encodedKey = privateKeyFile.get().asFile.readBytes()
        val signature = try {
            val key = KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(encodedKey))
            Signature.getInstance("Ed25519").apply { initSign(key); update(raw) }.sign()
        } finally { encodedKey.fill(0) }
        // Keep the complete signed release independent of unsigned producer rebuilds.
        val output = signedRepository.get().asFile
        require(output.canonicalFile != input.canonicalFile) { "Signed and unsigned directories must differ" }
        output.deleteRecursively()
        check(input.copyRecursively(output, overwrite = true))
        output.resolve("repository-catalog.json.sig").writeBytes(ObjectMapper().writeValueAsBytes(
            mapOf("keyId" to keyId.get(), "signature" to Base64.getEncoder().encodeToString(signature))))
    }
}
