package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import java.io.ByteArrayOutputStream
import javax.xml.stream.XMLOutputFactory

internal data class StandardDsComponent(
    val implementation: String,
    val service: String,
    val contractId: String,
    val contributionId: String,
    val extension: Boolean,
    val cardinality: String?,
    val shape: String?,
    val shapeGaps: List<String>,
    val definitionProvider: String,
    val declaredProductType: String,
    val factory: Boolean,
)

internal class StandardDsRenderer(private val codeGenerator: CodeGenerator) {
    fun generate(component: StandardDsComponent, dependencies: Dependencies) {
        val output = ByteArrayOutputStream()
        val xml = XMLOutputFactory.newFactory().createXMLStreamWriter(output, "UTF-8")
        try {
            xml.writeStartDocument("UTF-8", "1.0")
            val namespace = "http://www.osgi.org/xmlns/scr/v1.4.0"
            xml.writeStartElement("scr", "component", namespace)
            xml.writeNamespace("scr", namespace)
            xml.writeAttribute("name", component.implementation)
            xml.writeAttribute("init", "0")
            xml.writeEmptyElement("implementation")
            xml.writeAttribute("class", component.definitionProvider)
            xml.writeStartElement("service")
            xml.writeEmptyElement("provide")
            xml.writeAttribute("interface", "org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider")
            xml.writeEndElement()
            fun property(name: String, value: String) {
                xml.writeEmptyElement("property")
                xml.writeAttribute("name", name)
                xml.writeAttribute("value", value)
            }
            property("lsprivilege.contribution.id", component.contributionId)
            property("lsprivilege.service.type", component.service)
            property(if (component.factory) "lsprivilege.factory" else "lsprivilege.implementation.type", component.implementation)
            property("lsprivilege.declared.product.type", component.declaredProductType)
            property(if (component.extension) "lsprivilege.extension.point" else "lsprivilege.operation.id", component.contractId)
            property("lsprivilege.contract.shape.format", "canonical-callable-v1")
            property("lsprivilege.contract.shape.status", if (component.shape == null) "UNAVAILABLE" else "AVAILABLE")
            component.shape?.let { property(if (component.extension) "lsprivilege.extension.shape" else "lsprivilege.operation.shape", it) }
            if (component.shapeGaps.isNotEmpty()) property("lsprivilege.contract.shape.gaps", component.shapeGaps.joinToString("; "))
            component.cardinality?.let { property("lsprivilege.extension.cardinality", it) }
            xml.writeEndElement()
            xml.writeEndDocument()
            xml.flush()
        } finally {
            xml.close()
        }
        codeGenerator.createNewFileByPath(
            dependencies, "OSGI-INF/lsprivilege/${component.implementation}.xml", extensionName = "",
        ).use { it.write(output.toByteArray()) }
    }
}
