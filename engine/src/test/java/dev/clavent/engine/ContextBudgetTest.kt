package dev.clavent.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBudgetTest {
    @Test fun discoverySkipsMalformedAliasesAndHonoursOutputCaps() {
        val data = """{"data":[
            {"id":"a","context_length":0,"context_window":"8192","max_output_tokens":512},
            {"id":"b","inputTokenLimit":32768,"outputTokenLimit":2048},
            {"id":"c","max_input_tokens":4096,"max_tokens":-1},
            {"id":"d","contextWindow":"bad","maxOutputTokens":"256"}
        ]}"""
        val profiles = ModelDiscovery().listing(Json.parseToJsonElement(data).jsonObject).profiles
        assertEquals(listOf(8192, 32768, 4096, null), profiles.values.map { it.contextTokens })
        assertEquals(listOf(512, 2048, null, 256), profiles.values.map { it.outputTokens })
    }

    @Test fun everyWindowLeavesRoomForRetainedMessagesAndSummary() {
        for (window in listOf(4, 128, 2048, 8192, 32768, 65536, 131072, 1000000, Int.MAX_VALUE)) {
            for (limit in listOf(null, 1, 512, 65536)) {
                val budget = ContextBudget.forModel(ModelLimits(window, limit))
                val messages = window - budget.reply
                val threshold = minOf((window * 0.8).toInt(), messages - budget.headroom)
                assertEquals(window, budget.window)
                assertTrue(budget.reply in 1..(limit ?: 16384))
                assertTrue(budget.summary in 1..budget.reply)
                assertTrue(budget.summary <= budget.headroom)
                assertTrue(threshold > (messages * 0.16).toInt())
            }
        }
    }

    @Test fun invalidOrMissingLimitsKeepPriorDefaults() {
        val budget = ContextBudget.forModel(null)
        assertEquals(131072, budget.window)
        assertEquals(16384, budget.reply)
        assertEquals(16384, budget.headroom)
        assertEquals(budget, ContextBudget.forModel(ModelLimits(-1, 0)))
    }

    @Test fun launchRoundTripAndPatchKeepSameNamedModelsSeparate() {
        val a = Provider("a", "A", "https://example.org/v1", AppLayerPatch.API_CHAT, listOf("chat"), true)
        val b = a.copy(id = "b", limitsByModel = mapOf("chat" to ModelLimits(8192, 512)))
        val launch = EngineLaunchValues("", "", listOf(a, b), emptyMap(), emptyMap(), emptyList())
        val patch = AppLayerPatch.render(EngineLaunchValues.fromJson(launch.toJson()).providers, null)

        fun config(id: String) = Json.parseToJsonElement(patch.substringAfter("- id: $id\n  config: ").substringBefore('\n')).jsonObject
        val providers = config("llm-service-lite").getValue("providers").jsonObject
        val rules = config("compaction-basic").getValue("modelPolicies").jsonArray
        for (id in listOf("a", "b")) {
            val model = providers.getValue(id).jsonObject.getValue("models").jsonArray.single().jsonObject
            val rule = rules.single { it.jsonObject["provider"]?.jsonPrimitive?.content == id }.jsonObject
            val reply = if (id == "a") 16384 else 512
            assertEquals(if (id == "a") 131072 else 8192, model.getValue("contextWindow").jsonPrimitive.int)
            assertEquals(reply, model.getValue("maxTokens").jsonPrimitive.int)
            assertEquals(reply, model.getValue("defaults").jsonObject.getValue("maxTokens").jsonPrimitive.int)
            assertEquals(if (id == "a") 16384 else 1024, rule.getValue("headroomTokens").jsonPrimitive.int)
            assertEquals(reply, rule.getValue("maxTokens").jsonPrimitive.int)
        }
    }
}
