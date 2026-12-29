package org.lsposed.lsprivilege.buildlogic.androidplugin

import java.nio.file.Files

/** JDK fallback for callers outside a build tool; waitFor remains interruptible. */
object SdkToolProcess {
    fun run(command: List<String>): ByteArray {
        val output = Files.createTempFile("lsprivilege-tool-", ".out")
        val errors = Files.createTempFile("lsprivilege-tool-", ".err")
        try {
            val process = ProcessBuilder(command).redirectOutput(output.toFile()).redirectError(errors.toFile()).start()
            try {
                check(process.waitFor() == 0) {
                    "SDK tool failed: ${command.first()}\n${Files.readString(output)}\n${Files.readString(errors)}"
                }
                return Files.readAllBytes(output)
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        } finally {
            Files.deleteIfExists(output)
            Files.deleteIfExists(errors)
        }
    }
}
