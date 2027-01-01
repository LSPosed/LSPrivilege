package org.lsposed.lsprivilege.firstparty.diagnose

import java.io.File
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.Loader
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.javacpp", domains = [ExecutionDomain.APP_UID])
class DiagnoseJavaCpp {
    private var pointer: BytePointer? = null

    fun allocate(value: Int): String {
        check(pointer == null)
        check(BytePointer::class.java.classLoader === javaClass.classLoader)
        pointer = BytePointer(1L).put(value.toByte())
        return requireNotNull(Loader.getVersion())
    }

    fun read(): Int = requireNotNull(pointer).get().toInt()

    fun write(value: Int) {
        requireNotNull(pointer).put(value.toByte())
    }

    fun nativePath(): String = File(requireNotNull(requireNotNull(javaClass.classLoader)
        .getResource("libjnijavacpp.so")).toURI()).canonicalPath

    fun close() {
        pointer?.close()
        pointer = null
    }
}
