package org.lsposed.lsprivilege.buildlogic.androidplugin

import kotlin.metadata.*
import kotlin.metadata.jvm.*
import org.objectweb.asm.tree.AnnotationNode
import org.objectweb.asm.tree.ClassNode

/** Keep the language contract consistent with the projected abstract JVM class. */
internal object OperationContractMetadata {
    @Suppress("UNCHECKED_CAST")
    fun copy(original: ClassNode, contract: ClassNode) {
        val annotation = original.visibleAnnotations?.singleOrNull { it.desc == "Lkotlin/Metadata;" } ?: return
        val values = annotation.values.chunked(2).associate { it[0] as String to it[1] }
        val metadata = Metadata(
            kind = values["k"] as Int?,
            metadataVersion = (values["mv"] as List<Int>?)?.toIntArray(),
            data1 = (values["d1"] as List<String>?)?.toTypedArray(),
            data2 = (values["d2"] as List<String>?)?.toTypedArray(),
            extraString = values["xs"] as String?,
            packageName = values["pn"] as String?,
            extraInt = values["xi"] as Int?,
        )
        val parsed = KotlinClassMetadata.readStrict(metadata) as? KotlinClassMetadata.Class
            ?: error("Operation class has non-class Kotlin metadata: ${original.name}")
        val model = parsed.kmClass
        model.kind = ClassKind.CLASS
        model.modality = Modality.ABSTRACT
        model.constructors.clear()
        model.constructors += KmConstructor().apply {
            visibility = Visibility.PROTECTED
            signature = JvmMethodSignature("<init>", "()V")
        }
        val methods = contract.methods.map { it.name + it.desc }.toSet()
        model.functions.removeAll { it.signature?.let { method -> method.name + method.descriptor !in methods } != false }
        model.functions.forEach { it.modality = Modality.ABSTRACT }
        model.properties.removeAll { it.getterSignature?.let { method -> method.name + method.descriptor !in methods } != false }
        model.properties.forEach {
            it.modality = Modality.ABSTRACT
            it.getter.modality = Modality.ABSTRACT
            it.setter?.modality = Modality.ABSTRACT
            it.fieldSignature = null
        }
        val rewritten = parsed.write()
        contract.visibleAnnotations = original.visibleAnnotations.orEmpty().filterNot { it.desc == "Lkotlin/Metadata;" }.toMutableList()
        contract.visibleAnnotations.add(AnnotationNode("Lkotlin/Metadata;").apply {
            this.values = mutableListOf("k", rewritten.kind, "mv", rewritten.metadataVersion.toList(),
                "d1", rewritten.data1.toList(), "d2", rewritten.data2.toList(), "xs", rewritten.extraString,
                "pn", rewritten.packageName, "xi", rewritten.extraInt)
        })
        contract.invisibleAnnotations = original.invisibleAnnotations
    }
}
