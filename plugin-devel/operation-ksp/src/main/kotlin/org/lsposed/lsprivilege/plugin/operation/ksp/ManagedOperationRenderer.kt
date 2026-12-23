package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies

internal class ManagedOperationRenderer(private val codeGenerator: CodeGenerator) {
    fun generate(model: SurfaceModel, dependencies: Dependencies) {
        val holderName = model.generatedStem + "ManagedOperationHolder"
        val holderClass = "${model.packageName}.$holderName"
        val componentResource = "OSGI-INF/lsprivilege/${model.generatedStem}.xml"
        codeGenerator.createNewFile(dependencies, model.packageName, holderName).use {
            it.write(renderHolder(model, holderName).toByteArray(Charsets.UTF_8))
        }
        codeGenerator.createNewFileByPath(dependencies, componentResource, extensionName = "").use {
            it.write(renderComponent(holderClass).toByteArray(Charsets.UTF_8))
        }
        codeGenerator.createNewFileByPath(
            dependencies,
            "META-INF/lsprivilege/managed-operations/${model.generatedStem}.json",
            extensionName = "",
        ).use {
            it.write(renderIndex(model, holderClass, componentResource).toByteArray(Charsets.UTF_8))
        }
    }

    private fun renderHolder(model: SurfaceModel, holderName: String): String = """
        package ${model.packageName}

        import org.lsposed.lsprivilege.plugin.api.GeneratedOperationContribution
        import org.lsposed.lsprivilege.plugin.api.internal.ManagedOperationContext
        import org.lsposed.lsprivilege.plugin.api.internal.ManagedOperationInstance

        public class $holderName : ManagedOperationInstance {
            override val contribution: GeneratedOperationContribution<*> = ${model.generatedStem}GeneratedContribution()
            private var constructionContext: ManagedOperationContext? = null
            @Volatile private var active: Active? = null

            override val target: Any
                get() = checkNotNull(active) { "Managed Operation is not active: $holderName" }.target

            @Synchronized
            public fun bindConstructionContext(context: ManagedOperationContext) {
                check(constructionContext == null || constructionContext === context) { "Construction context is already bound" }
                constructionContext = context
            }

            @Synchronized
            public fun unbindConstructionContext(context: ManagedOperationContext) {
                if (constructionContext === context) constructionContext = null
            }

            @Synchronized
            public fun activate(properties: Map<String, Any>) {
                check(active == null) { "Managed Operation is already active: $holderName" }
                val context = checkNotNull(constructionContext) { "Construction context is not bound" }
                val bindingId = properties["lsprivilege.context.id"] as? String
                check(!bindingId.isNullOrBlank() && bindingId == context.bindingId) { "Construction context identity mismatch" }
                val target = contribution.create(context.pluginContext)
                active = Active(context, target)
            }

            @Synchronized
            public fun deactivate() {
                val owned = active ?: return
                active = null
                try {
                    owned.context.release(contribution, owned.target)
                } catch (error: Throwable) {
                    owned.context.reportCleanupFailure(error)
                }
            }

            private class Active(val context: ManagedOperationContext, val target: Any)
        }
    """.trimIndent() + "\n"

    private fun renderComponent(holderClass: String): String = buildString {
        val holder = xml(holderClass)
        appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        appendLine("<scr:component xmlns:scr=\"http://www.osgi.org/xmlns/scr/v1.4.0\" name=\"$holder\" factory=\"$holder\" activate=\"activate\" deactivate=\"deactivate\">")
        appendLine("  <implementation class=\"$holder\"/>")
        appendLine("  <service><provide interface=\"$INSTANCE_TYPE\"/></service>")
        appendLine("  <reference name=\"constructionContext\" interface=\"$CONTEXT_TYPE\" cardinality=\"1..1\" policy=\"static\" bind=\"bindConstructionContext\" unbind=\"unbindConstructionContext\"/>")
        appendLine("</scr:component>")
    }

    private fun renderIndex(model: SurfaceModel, holderClass: String, componentResource: String): String = buildString {
        append("{\"schemaVersion\":1")
        append(",\"moduleId\":${json(model.moduleId)}")
        append(",\"contractId\":${json(model.localId)}")
        append(",\"shape\":${json(model.callables.map(CallableModel::shapeEntry).sorted().joinToString(";"))}")
        append(",\"contributionClass\":${json("${model.packageName}.${model.generatedStem}GeneratedContribution")}")
        append(",\"holderClass\":${json(holderClass)}")
        append(",\"componentResource\":${json(componentResource)}}\n")
    }

    private fun xml(value: String): String = buildString {
        value.forEach { character ->
            append(when (character) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                '"' -> "&quot;"
                '\'' -> "&apos;"
                else -> character.toString()
            })
        }
    }

    private fun json(value: String): String = buildString {
        append('"')
        value.forEach { character ->
            when (character) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (character.code < 0x20) append("\\u%04x".format(character.code)) else append(character)
            }
        }
        append('"')
    }

    private companion object {
        const val CONTEXT_TYPE = "org.lsposed.lsprivilege.plugin.api.internal.ManagedOperationContext"
        const val INSTANCE_TYPE = "org.lsposed.lsprivilege.plugin.api.internal.ManagedOperationInstance"
    }
}
