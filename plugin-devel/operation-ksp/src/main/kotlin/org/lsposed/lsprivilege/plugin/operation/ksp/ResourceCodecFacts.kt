package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSType
import kotlinx.serialization.json.JsonObject

internal data class ResourceCodecFacts(val valueType: KSType, val schema: JsonObject, val origins: List<KSFile>)
