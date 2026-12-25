package org.lsposed.lsprivilege.buildlogic.pluginpackage

import com.fasterxml.jackson.databind.ObjectMapper
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*
import org.gradle.work.DisableCachingByDefault

/** Explicit release action; ordinary assemble and remote XML generation need no signing key. */
@DisableCachingByDefault(because = "Signing reads a release key only during execution")
abstract class AndroidPluginRepositoryFreshnessTask : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val repositoryDirectory: DirectoryProperty
    @get:Internal abstract val privateKeyFile: RegularFileProperty
    @get:Input abstract val repositoryId: Property<String>
    @get:Input abstract val generation: Property<Long>
    @get:Input abstract val issuedAtEpochMillis: Property<Long>
    @get:Input abstract val expiresAtEpochMillis: Property<Long>
    @get:Input abstract val keyId: Property<String>
    @get:OutputDirectory abstract val signedRepository: DirectoryProperty

    init { outputs.upToDateWhen { false } }

    @TaskAction fun publish() {
        require(generation.get() >= 0 && issuedAtEpochMillis.get() >= 0 && expiresAtEpochMillis.get() >= issuedAtEpochMillis.get())
        require(repositoryId.get().matches(Regex("[A-Za-z0-9._-]+")) && keyId.get().matches(Regex("[A-Za-z0-9._-]+")))
        val mapper = ObjectMapper()
        val input = repositoryDirectory.get().asFile
        val index = input.resolve("repository.xml").readBytes()
        val sha = MessageDigest.getInstance("SHA-256").digest(index).joinToString("") { "%02x".format(it) }
        val raw = mapper.writeValueAsBytes(mapOf("schemaVersion" to 1, "repositoryId" to repositoryId.get(),
            "generation" to generation.get(), "issuedAtEpochMillis" to issuedAtEpochMillis.get(),
            "expiresAtEpochMillis" to expiresAtEpochMillis.get(), "indexLength" to index.size.toLong(), "indexSha256" to sha))
        val encodedKey = privateKeyFile.get().asFile.readBytes()
        val signature = try {
            val key = KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(encodedKey))
            Signature.getInstance("Ed25519").apply { initSign(key); update(raw) }.sign()
        } finally { encodedKey.fill(0) }
        // Own the complete signed release separately from the unsigned producer's rebuilt directory.
        val output = signedRepository.get().asFile
        output.deleteRecursively()
        input.copyRecursively(output, overwrite = true)
        output.resolve("repository-freshness.json").writeBytes(raw)
        output.resolve("repository-freshness.json.sig").writeBytes(mapper.writeValueAsBytes(
            mapOf("keyId" to keyId.get(), "signature" to Base64.getEncoder().encodeToString(signature))))
    }
}
