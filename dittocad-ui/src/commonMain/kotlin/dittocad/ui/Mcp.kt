package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * What the platform does to serve dittoCAD to an MCP client: listen where a client can reach it, hand each request to
 * [Mcp.answer] on the window's own thread, and stop. Null where the platform cannot listen, as in the browser.
 */
interface McpHost {
    /** Starts listening, each request answered by [answer]; returns where a client reaches it, or why it could not start. */
    fun start(answer: (String) -> String?): Result<String>

    fun stop()
}

/**
 * dittoCAD as an MCP server (owner, 2026-11-16): every command of the window a tool, run as a click on it runs, with
 * tools to read the document, pick what commands act on, and write the document whole, each change one undo step.
 * Off unless turned on in Settings, and kept so.
 */
class Mcp(private val preferences: Preferences, private val host: McpHost?, private val workspace: () -> Workspace) {
    /** Whether the platform can serve one, so Settings shows the choice. */
    val possible: Boolean get() = host != null

    /** Whether it is serving, as Settings shows it; off at first. */
    var serving: Boolean by mutableStateOf(false)
        private set

    /** Where a client reaches it while it serves, or why it could not start. */
    var address: String? by mutableStateOf(null)
        private set

    /** Starts serving where the user turned it on before. */
    fun resume() {
        if (preferences[MCP_SERVER] == ON) serve(true)
    }

    /** Turns serving on or off, and keeps the choice. */
    fun serve(on: Boolean) {
        val host = host ?: return
        preferences[MCP_SERVER] = if (on) ON else null
        if (!on) {
            host.stop()
            serving = false
            address = null
            return
        }
        if (serving) return
        host.start(::answer).fold(
            onSuccess = {
                serving = true
                address = it
            },
            onFailure = { address = "could not start: ${it.message}" },
        )
    }

    /** The answer to one JSON-RPC message, written; null for a notification, which has none. */
    fun answer(request: String): String? {
        val message = runCatching { Json.parseToJsonElement(request).jsonObject }.getOrNull()
            ?: return reply(JsonNull, error = PARSE_ERROR to "not a JSON object")
        val id = message["id"]
        val method = message["method"]?.jsonPrimitive?.contentOrNull ?: return reply(id ?: JsonNull, error = INVALID to "no method")
        if (id == null) return null
        val params = message["params"] as? JsonObject ?: JsonObject(emptyMap())
        return when (method) {
            "initialize" -> reply(id, result = initialized(params))
            "ping" -> reply(id, result = JsonObject(emptyMap()))
            "tools/list" -> reply(id, result = buildJsonObject { put("tools", JsonArray(tools().map { it.described() })) })
            "tools/call" -> reply(id, result = called(params))
            else -> reply(id, error = NO_METHOD to "no method $method")
        }
    }

    private fun initialized(params: JsonObject) = buildJsonObject {
        put("protocolVersion", params["protocolVersion"]?.jsonPrimitive?.contentOrNull ?: PROTOCOL)
        putJsonObject("capabilities") { putJsonObject("tools") {} }
        putJsonObject("serverInfo") {
            put("name", "dittoCAD")
            put("version", "1")
        }
        put(
            "instructions",
            "dittoCAD's window as tools: read the document, select what a command acts on, then run the command, as a " +
                "click on it would. Every change is one undo step in the window.",
        )
    }

    private fun called(params: JsonObject): JsonObject {
        val name = params["name"]?.jsonPrimitive?.contentOrNull
        val arguments = params["arguments"] as? JsonObject ?: JsonObject(emptyMap())
        val tool = tools().firstOrNull { it.name == name } ?: return toolResult("there is no tool $name", failed = true)
        return runCatching { tool.call(arguments) }.fold(
            onSuccess = { toolResult(it.text, it.failed) },
            onFailure = { toolResult(it.message ?: "it failed", failed = true) },
        )
    }

    /** The tools: the document's own, then every command of the window. */
    internal fun tools(): List<McpTool> = documentTools() + workspace().commands.map { command ->
        McpTool("run_${command.id.replace('.', '_').replace('-', '_')}", "${command.title} (${command.category})", emptyMap()) {
            val workspace = workspace()
            if (workspace.runCommand(command.id)) Done("ran ${command.title}") else Done("${command.title} cannot run now", failed = true)
        }
    }

    private fun documentTools(): List<McpTool> = listOf(
        McpTool("read_document", "The document in front, as dittoCAD saves it: its parts, elements, features and parameters", emptyMap()) {
            val session = front() ?: return@McpTool NONE_OPEN
            Done(DocumentFormat.encode(session.document))
        },
        McpTool("read_problems", "What failed in the part in front, and why", emptyMap()) {
            val session = front() ?: return@McpTool NONE_OPEN
            Done(
                session.evaluation.problems.joinToString("\n") {
                    listOfNotNull(it.feature?.value, it.message, it.remedy).joinToString(": ")
                }.ifEmpty { "none" },
            )
        },
        McpTool(
            "select",
            "Selects what commands act on, by kind and id as read_document and list_faces name them: a part (P1), an " +
                "element (E1), a feature (F1), a volume (F1) or a face (F1.top on volume F1); empty kind selects nothing",
            mapOf(
                "kind" to "part, element, feature, volume or face; empty for nothing",
                "id" to "The id, or for a face its name",
                "volume" to "For a face, the volume it is on; else empty",
            ),
        ) { arguments ->
            val session = front() ?: return@McpTool NONE_OPEN
            val text = { key: String -> arguments[key]?.jsonPrimitive?.contentOrNull.orEmpty() }
            val id = text("id")
            val selection = when (text("kind")) {
                "" -> Selection.Empty
                "part" -> PartId(id).takeIf { part -> session.document.parts.any { it.id == part } }?.let(Selection::Part)
                "element" -> ElementId(id).takeIf { it in session.part.elementsById }?.let(Selection::Element)
                "feature" -> FeatureId(id).takeIf { session.part.featureOrNull(it) != null }?.let(Selection::Feature)
                "volume" -> BodyId(id).takeIf { it in session.evaluation.bodies }?.let(Selection::Body)
                "face" -> session.view.shown.faces.firstOrNull { it.body == text("volume") && it.face.name.value == id }
                    ?.let { Selection.Faces(listOf(it)) }
                else -> return@McpTool Done("kind is part, element, feature, volume or face", failed = true)
            } ?: return@McpTool Done("the part in front has no ${text("kind")} $id", failed = true)
            session.view.select(selection)
            Done("selected ${text("kind")} ${id.ifEmpty { "nothing" }}")
        },
        McpTool("list_faces", "Every face of the part in front: its volume, then its name, one a line", emptyMap()) {
            val session = front() ?: return@McpTool NONE_OPEN
            Done(session.view.shown.faces.joinToString("\n") { "${it.body} ${it.face.name.value}" })
        },
        McpTool(
            "write_document",
            "Replaces the document in front with one written as read_document reads it: one undo step",
            mapOf("document" to "The whole document, as read_document gives it"),
        ) { arguments ->
            val session = front() ?: return@McpTool NONE_OPEN
            val text = arguments["document"]?.jsonPrimitive?.contentOrNull ?: return@McpTool Done("no document given", failed = true)
            session.changeDocument(DocumentFormat.decode(text))
            Done("written")
        },
    )

    private fun front(): Session? = workspace().front

    private fun toolResult(text: String, failed: Boolean) = buildJsonObject {
        putJsonArray("content") {
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", text)
                },
            )
        }
        put("isError", failed)
    }

    private fun reply(id: JsonElement, result: JsonObject? = null, error: Pair<Int, String>? = null): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        result?.let { put("result", it) }
        error?.let { (code, message) ->
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        }
    }.toString()

    private companion object {
        const val MCP_SERVER = "mcp.server"
        const val ON = "on"
        const val PROTOCOL = "2025-06-18"
        const val PARSE_ERROR = -32700
        const val INVALID = -32600
        const val NO_METHOD = -32601
        val NONE_OPEN = Done("no part is open in front", failed = true)
    }
}

/** What a tool did: its text for the client, and whether it failed. */
class Done(val text: String, val failed: Boolean = false)

/** One tool: its [name], what it does, its text [arguments] each with what it is, and what calling it does. */
class McpTool(val name: String, val description: String, val arguments: Map<String, String>, val call: (JsonObject) -> Done) {
    fun described(): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        putJsonObject("inputSchema") {
            put("type", "object")
            putJsonObject("properties") {
                arguments.forEach { (argument, about) ->
                    putJsonObject(argument) {
                        put("type", "string")
                        put("description", about)
                    }
                }
            }
            put("required", buildJsonArray { arguments.keys.forEach { add(JsonPrimitive(it)) } })
        }
    }
}
