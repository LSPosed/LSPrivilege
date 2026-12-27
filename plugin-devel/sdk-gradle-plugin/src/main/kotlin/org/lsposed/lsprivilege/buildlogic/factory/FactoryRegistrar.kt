package org.lsposed.lsprivilege.buildlogic.factory

import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.backend.common.IrElementTransformerVoidWithContext
import org.jetbrains.kotlin.ir.declarations.*
import org.jetbrains.kotlin.ir.expressions.*
import org.jetbrains.kotlin.ir.builders.*
import org.jetbrains.kotlin.backend.common.lower.DeclarationIrBuilder
import org.jetbrains.kotlin.ir.symbols.IrSimpleFunctionSymbol
import org.jetbrains.kotlin.ir.util.*

@OptIn(ExperimentalCompilerApi::class, org.jetbrains.kotlin.ir.symbols.UnsafeDuringIrConstructionAPI::class)
class FactoryRegistrar : CompilerPluginRegistrar() {
    override val pluginId = "org.lsposed.lsprivilege.default-factory"
    override val supportsK2 = true
    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        org.jetbrains.kotlin.backend.jvm.extensions.ClassGeneratorExtension.registerExtension(OperationDefaultGenerator())
        IrGenerationExtension.registerExtension(object : IrGenerationExtension {
            override fun generate(moduleFragment: IrModuleFragment, pluginContext: IrPluginContext) {
                moduleFragment.transformChildren(object : IrElementTransformerVoidWithContext() {
                    override fun visitCall(expression: IrCall): IrExpression {
                        expression.transformChildren(this, null)
                        if (expression.symbol.owner.fqNameWhenAvailable?.asString() != "org.lsposed.lsprivilege.plugin.api.internal.invokeDefaultFactory") return expression
                        val variable = (expression.arguments[0] as IrGetValue).symbol.owner as IrVariable
                        // Kotlin 2.5 retains bound receivers in rich references at this phase.
                        val reference = variable.initializer
                        val symbol = when (reference) {
                            is IrRichFunctionReference -> reference.reflectionTargetSymbol
                            is IrFunctionReference -> reference.symbol
                            else -> error("Generated default factory must reference a function")
                        } as IrSimpleFunctionSymbol
                        val target = symbol.owner
                        val receivers = target.parameters.filter { it.kind != IrParameterKind.Regular }
                        val bound = when (reference) {
                            is IrRichFunctionReference -> reference.boundValues.also {
                                check(it.size == receivers.size) { "Default factory receiver mismatch" }
                            }
                            is IrFunctionReference -> receivers.map { parameter ->
                                checkNotNull(reference.arguments[parameter.indexInParameters])
                            }
                            else -> error("Unsupported factory reference")
                        }
                        val indexes = ((expression.arguments[1] as IrConst).value as String).split(',').filter { it.isNotEmpty() }.map(String::toInt)
                        val supplied = (expression.arguments[2] as? IrVararg)?.elements.orEmpty().map { it as IrExpression }
                        check(indexes.size == supplied.size)
                        val builder = DeclarationIrBuilder(pluginContext, currentScope!!.scope.scopeOwnerSymbol, expression.startOffset, expression.endOffset)
                        check(target.typeParameters.isEmpty()) { "Generated default factories cannot have type parameters" }
                        return builder.irCall(symbol, expression.type).apply {
                            val regular = target.parameters.filter { it.kind == IrParameterKind.Regular }
                            receivers.zip(bound).forEach { (parameter, value) ->
                                arguments[parameter.indexInParameters] = value.deepCopyWithSymbols()
                            }
                            indexes.zip(supplied).forEach { (index, value) ->
                                val parameter = regular[index]
                                arguments[parameter.indexInParameters] = builder.irImplicitCast(value, parameter.type)
                            }
                        }
                    }
                }, null)
            }
        })
    }
}
