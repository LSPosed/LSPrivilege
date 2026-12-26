package org.lsposed.lsprivilege.firstparty.diagnose

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import org.lsposed.lsprivilege.plugin.api.ResourceCodec

class DiagnosePlanGroup(val rows: Iterable<DiagnosePlanDocument>) {
    object Codec : ResourceCodec<DiagnosePlanGroup> {
        override fun encode(value: DiagnosePlanGroup): ByteArray = JsonArray(value.rows.map {
            Json.parseToJsonElement(DiagnosePlanCodec.encode(it).decodeToString())
        }).toString().encodeToByteArray()

        override fun decode(bytes: ByteArray) = DiagnosePlanGroup(Json.parseToJsonElement(bytes.decodeToString()).jsonArray.map {
            DiagnosePlanCodec.decode(it.toString().encodeToByteArray())
        })
    }
}
