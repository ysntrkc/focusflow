package dev.ysntrkc.focusflow.timer

import dev.ysntrkc.focusflow.api.generated.TimerCommand
import dev.ysntrkc.focusflow.api.generated.TimerSnapshot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Runs every contract/timer case through [TimerMachine] step by step, as the api and web suites
 * do (contract/README.md).
 */
class ContractTimerTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
    }

    private val caseFiles: List<File> = File(
        System.getProperty("focusflow.contractDir") ?: error("focusflow.contractDir is not set"),
    ).listFiles { file -> file.name.endsWith(".json") }.orEmpty().sortedBy { it.name }

    @Test
    fun should_find_contract_cases_when_the_directory_is_set() {
        assertTrue(caseFiles.isNotEmpty(), "no contract/timer/*.json files found")
    }

    @Test
    fun should_match_every_contract_case_when_run_through_the_machine() {
        val failures = caseFiles.mapNotNull { file ->
            runCatching { runCase(file) }.exceptionOrNull()?.let { "${file.name}: ${it.message}" }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    private fun runCase(file: File) {
        val steps = json.parseToJsonElement(file.readText()) as JsonArray
        var state = TimerMachine.initialState()
        val applied = ArrayDeque<String>()
        val appliedSet = mutableSetOf<String>()

        steps.forEachIndexed { index, rawStep ->
            val step = rawStep.jsonObject
            val nowMs = parseInstant(step.getValue("at").jsonPrimitive.content)
            val stored = mutableListOf<StoredSession>()
            val isPresence = step["presence"]?.jsonPrimitive?.booleanOrNull == true
            val command = step["command"]?.let { json.decodeFromJsonElement(TimerCommand.serializer(), it) }

            val expiry = TimerMachine.expire(state, nowMs)
            state = expiry.state
            expiry.storedSession?.let(stored::add)

            var statusCode = if (isPresence) 204 else 200
            var code: String? = null
            if (command != null || isPresence) state = TimerMachine.seenAt(state, nowMs)

            if (command != null && command.commandId !in appliedSet) {
                val result = TimerMachine.apply(state, command, nowMs, 4)
                state = result.state
                when (result.decision) {
                    MachineDecision.CONFLICT -> statusCode = 409
                    MachineDecision.APPLIED -> {
                        applied.addLast(command.commandId)
                        appliedSet += command.commandId
                        if (applied.size > 200) appliedSet -= applied.removeFirst()
                    }
                    MachineDecision.UNCHANGED -> Unit
                    else -> {
                        statusCode = 422
                        code = result.decision.name
                    }
                }
                result.storedSession?.let(stored::add)
            }

            val snapshot = json.encodeToJsonElement(TimerSnapshot.serializer(), TimerMachine.snapshotAt(state, nowMs)).jsonObject
            val actual = buildJsonObject {
                snapshot.forEach { (key, value) -> put(key, value) }
                put("statusCode", statusCode)
                put("code", code)
                put("storedSessions", JsonArray(stored.map { json.encodeToJsonElement(StoredSession.serializer(), it) }))
            }
            assertMatches(actual, step.getValue("expect"), "step ${index + 1}")
        }
    }

    private fun assertMatches(actual: JsonElement?, expected: JsonElement, path: String) {
        when (expected) {
            is JsonObject -> {
                if (actual !is JsonObject) fail("$path: expected an object, got $actual")
                expected.forEach { (key, value) -> assertMatches(actual[key], value, "$path.$key") }
            }
            is JsonArray -> {
                if (actual !is JsonArray) fail("$path: expected an array, got $actual")
                assertEquals(expected.size, actual.size, "$path: length")
                expected.forEachIndexed { i, value -> assertMatches(actual[i], value, "$path[$i]") }
            }
            is JsonNull -> if (actual != null && actual != JsonNull) fail("$path: expected null, got $actual")
            is JsonPrimitive -> {
                if (actual !is JsonPrimitive || actual is JsonNull) fail("$path: expected $expected, got $actual")
                val sameNumber = !expected.isString && !actual.isString &&
                    expected.doubleOrNull != null && expected.doubleOrNull == actual.doubleOrNull
                if (!sameNumber) assertEquals(expected.content, actual.content, path)
            }
        }
    }
}
