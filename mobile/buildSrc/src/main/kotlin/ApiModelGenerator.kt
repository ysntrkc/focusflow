import groovy.json.JsonSlurper
import java.io.File

/**
 * Generates kotlinx.serialization model classes from `docs/openapi.json` (design §3.13, "Models").
 *
 * Only schemas become classes; the API calls are written by hand. Instants, dates and UUIDs stay
 * strings, as in the web client and the contract cases. Inline string enums are shared by their
 * value set and named through [ENUM_NAMES]; a new set fails generation until it gets a name.
 */
object ApiModelGenerator {
    const val PACKAGE = "dev.ysntrkc.focusflow.api.generated"

    private val ENUM_NAMES = mapOf(
        listOf("INBOX", "TODO", "DOING", "WAITING", "DONE", "DROPPED") to "TaskStatus",
        listOf("PENDING", "ACCEPTED", "EXPIRED", "REVOKED") to "InviteStatus",
        listOf("TIMED", "FLOW") to "TimerMode",
        listOf("FOCUS", "SHORT_BREAK", "LONG_BREAK") to "TimerPhase",
        listOf("IDLE", "RUNNING", "PAUSED") to "TimerStatus",
        listOf("MILESTONE", "TASKS") to "ForecastBasis",
        listOf("HISTORY", "GOAL") to "ForecastPaceSource",
        listOf("DONE", "COMPLETE", "NO_ESTIMATE", "OVERDUE", "OVER_ESTIMATE", "BEHIND", "AHEAD", "ON_TRACK")
            to "ForecastStatus",
        listOf("COMPLETED", "INTERRUPTED", "AUTO_COMPLETED") to "SessionOutcome",
        listOf("ADOPTED", "STORED_SEPARATELY", "ALREADY_APPLIED") to "OfflineSyncResult",
        listOf("KEEP", "DISCARD") to "ResolveSessionAction",
        listOf("RUNNING", "SUCCEEDED", "FAILED", "LOST") to "RunStatus",
        listOf("LIVE", "OFFLINE", "MANUAL") to "SessionSource",
        listOf("START", "PAUSE", "RESUME", "EXTEND", "FINISH", "DISCARD", "SWITCH_TASK", "EXCLUDE")
            to "TimerCommandType",
        listOf("USER", "ADMIN") to "UserRole",
    )

    private val KEYWORDS = setOf(
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in",
        "interface", "is", "null", "object", "package", "return", "super", "this", "throw", "true",
        "try", "typealias", "typeof", "val", "var", "when", "while",
    )

    private const val HEADER = "// Generated from docs/openapi.json by `./gradlew :shared:generateApiModels`. Do not edit.\n"

    /** Returns file name → content for the generated sources. */
    @Suppress("UNCHECKED_CAST")
    fun generate(openApi: File): Map<String, String> {
        val root = JsonSlurper().parse(openApi) as Map<String, Any?>
        val schemas = ((root["components"] as Map<String, Any?>)["schemas"] as Map<String, Any?>)
            .toSortedMap() as Map<String, Map<String, Any?>>
        val usedEnums = sortedMapOf<String, List<String>>()
        val patchBodies = patchBodies(root)

        val models = StringBuilder(HEADER)
        models.append("@file:Suppress(\"PropertyName\")\n\n")
        models.append("package $PACKAGE\n\n")
        models.append("import dev.ysntrkc.focusflow.api.Patch\n")
        models.append("import kotlinx.serialization.SerialName\n")
        models.append("import kotlinx.serialization.Serializable\n")
        models.append("import kotlinx.serialization.json.JsonElement\n")

        for ((name, schema) in schemas) {
            val (properties, required) = flatten(schema, schemas)
            models.append("\n@Serializable\n")
            if (properties.isEmpty()) {
                models.append("public class $name\n")
                continue
            }
            models.append("public data class $name(\n")
            for ((propName, prop) in properties.toSortedMap()) {
                val (type, nullable) = kotlinType(name, propName, prop, usedEnums)
                val isRequired = propName in required
                val (fullType, default) = when {
                    // PATCH bodies tell "leave alone" (absent) from "clear" (null), as PatchValue does.
                    name in patchBodies && !isRequired -> "Patch<${if (nullable) "$type?" else type}>" to " = Patch.Absent"
                    nullable || !isRequired -> "$type?" to " = null"
                    else -> type to ""
                }
                val escaped = if (propName in KEYWORDS) "`$propName`" else propName
                models.append("    @SerialName(\"$propName\") public val $escaped: $fullType$default,\n")
            }
            models.append(")\n")
        }

        val enums = StringBuilder(HEADER)
        enums.append("\npackage $PACKAGE\n\n")
        enums.append("import kotlinx.serialization.Serializable\n")
        for ((enumName, values) in usedEnums) {
            enums.append("\n@Serializable\npublic enum class $enumName {\n")
            values.forEach { enums.append("    $it,\n") }
            enums.append("}\n")
        }

        return mapOf("Models.kt" to models.toString(), "Enums.kt" to enums.toString())
    }

    /** Names of the schemas sent as PATCH request bodies. */
    @Suppress("UNCHECKED_CAST")
    private fun patchBodies(root: Map<String, Any?>): Set<String> =
        (root["paths"] as Map<String, Map<String, Any?>>).values.mapNotNull { operations ->
            val patch = operations["patch"] as Map<String, Any?>? ?: return@mapNotNull null
            val body = patch["requestBody"] as Map<String, Any?>? ?: return@mapNotNull null
            val content = body["content"] as Map<String, Map<String, Any?>>
            val schema = content["application/json"]?.get("schema") as Map<String, Any?>?
            (schema?.get("\$ref") as String?)?.let(::refName)
        }.toSet()

    @Suppress("UNCHECKED_CAST")
    private fun flatten(
        schema: Map<String, Any?>,
        schemas: Map<String, Map<String, Any?>>,
    ): Pair<Map<String, Map<String, Any?>>, Set<String>> {
        val properties = linkedMapOf<String, Map<String, Any?>>()
        val required = linkedSetOf<String>()
        (schema["allOf"] as List<Map<String, Any?>>?)?.forEach { part ->
            val resolved = part["\$ref"]?.let { schemas.getValue(refName(it as String)) } ?: part
            val (p, r) = flatten(resolved, schemas)
            properties.putAll(p)
            required.addAll(r)
        }
        (schema["properties"] as Map<String, Map<String, Any?>>?)?.let(properties::putAll)
        (schema["required"] as List<String>?)?.let(required::addAll)
        return properties to required
    }

    private fun refName(ref: String) = ref.substringAfterLast('/')

    /** Returns the Kotlin type without `?` and whether the schema allows null. */
    @Suppress("UNCHECKED_CAST")
    private fun kotlinType(
        owner: String,
        propName: String,
        prop: Map<String, Any?>,
        usedEnums: MutableMap<String, List<String>>,
    ): Pair<String, Boolean> {
        prop["\$ref"]?.let { return refName(it as String) to false }
        (prop["anyOf"] as List<Map<String, Any?>>?)?.let { options ->
            val nonNull = options.filter { it["type"] != "null" }
            require(nonNull.size == 1) { "$owner.$propName: only anyOf [T, null] is supported" }
            val (type, _) = kotlinType(owner, propName, nonNull.single(), usedEnums)
            return type to (nonNull.size != options.size)
        }
        val rawType = prop["type"]
        val types = when (rawType) {
            is List<*> -> rawType.map { it as String }
            is String -> listOf(rawType)
            else -> error("$owner.$propName: no type")
        }
        val nullable = "null" in types
        val type = types.single { it != "null" }
        val kotlin = when (type) {
            "string" -> (prop["enum"] as List<String>?)?.let { values ->
                val enumName = ENUM_NAMES[values]
                    ?: error("$owner.$propName: name the enum $values in ApiModelGenerator.ENUM_NAMES")
                usedEnums[enumName] = values
                enumName
            } ?: "String"
            "integer" -> if (prop["format"] == "int32") "Int" else "Long"
            "number" -> "Double"
            "boolean" -> "Boolean"
            "array" -> {
                val (item, itemNullable) =
                    kotlinType(owner, propName, prop["items"] as Map<String, Any?>, usedEnums)
                "List<${if (itemNullable) "$item?" else item}>"
            }
            "object" -> if (prop.containsKey("additionalProperties")) {
                "Map<String, JsonElement>"
            } else {
                "JsonElement"
            }
            else -> error("$owner.$propName: unsupported type $type")
        }
        return kotlin to nullable
    }
}
