package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.code.units.Dimension
import dittocad.code.units.Quantity
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Feature
import dittocad.model.document.SavedPick
import dittocad.model.evaluation.FeatureOutcome
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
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

    /** The tools: the document's own, then every command of the window, each described by its own inputs. */
    internal fun tools(): List<McpTool> = documentTools() + workspace().commands.map { command ->
        McpTool(toolName(command), describe(command), command.allInputs) { arguments -> run(command, arguments) }
    }

    private fun describe(command: Command): String =
        listOfNotNull("${command.title} (${command.category})", command.picks?.about ?: command.needs?.let { "Acts on $it" })
            .joinToString(". ")

    /**
     * Runs [command] as a click on it runs, on the picks given, the values given of what it makes then set as their
     * fields set them; a tool that makes something with values is applied, as Enter applies it. What stops it is thrown, said to the client.
     */
    private fun run(command: Command, arguments: JsonObject): Done {
        val workspace = workspace()
        val session = front()
        arguments[ToolInput.PICKS]?.let { given -> pick(checkNotNull(session) { NONE_OPEN.text }, given) }
        check(workspace.available(command.id)) { "${command.title} cannot run now" }
        command.picks?.takeIf { it.waits }?.let { check(command.onPicks(workspace)) { "${command.title}: ${it.about}" } }
        val given = command.values.mapNotNull { input -> arguments[input.name]?.let { input to it } }
        val parameters = session?.evaluation?.parameters?.inScope.orEmpty()
        given.forEach { (input, value) -> checked(input, value, parameters) }
        val before = session?.part?.features?.map { it.id }?.toSet().orEmpty()
        check(workspace.runCommand(command.id)) { "${command.title} cannot run now" }
        val made = session?.part?.features?.filter { it.id !in before }.orEmpty()
        if (session != null &&
            command.values.isNotEmpty()
        ) {
            given(session, command, made, given.map { (input, value) -> input.name to value })
        }
        val failed = made.firstNotNullOfOrNull { (session?.evaluation?.outcomes?.get(it.id) as? FeatureOutcome.Failed)?.problem }
        return failed?.let { Done("${ran(command, made)}, but it failed: ${Units.written(it.said)}", failed = true) }
            ?: Done(ran(command, made))
    }

    /** What [given] comes to for [input], as its field takes it; what it cannot be is thrown, said. */
    private fun checked(input: ToolInput, given: JsonElement, parameters: Map<String, Quantity>): JsonElement {
        fun expression(text: String, dimension: Dimension): String = when (val checked = expressionCheck(parameters, dimension)(text)) {
            is FieldCheck.Valid -> checked.definition
            is FieldCheck.Invalid -> error("${input.about}: ${checked.reason}")
        }
        return when (input) {
            is ToolInput.Size -> JsonPrimitive(expression(given.jsonPrimitive.content, input.dimension))
            is ToolInput.Choice -> given.also {
                check(it.jsonPrimitive.content in input.options) { "${input.about} is one of ${input.options.joinToString()}" }
            }
            is ToolInput.Point -> given.jsonArray.also { check(it.size == AXES) { "${input.about} is three lengths, x, y and z" } }
                .let { coordinates -> JsonArray(coordinates.map { JsonPrimitive(expression(it.jsonPrimitive.content, Dimension.LENGTH)) }) }
            is ToolInput.Picks, is ToolInput.Text -> given
        }
    }

    /** What [command] [made] set to the values [given], each as its field sets it, and the tool it opened applied. */
    private fun given(session: Session, command: Command, made: List<Feature>, given: List<Pair<String, JsonElement>>) {
        val parameters = session.evaluation.parameters.inScope
        given.forEach { (name, value) ->
            val feature = checkNotNull(made.singleOrNull()) { "${command.title} made nothing to set" }.id
            // Each read from the feature as it is now, so each sets what the one before left.
            val definition = checkNotNull(session.part.featureOrNull(feature)).definition
            val input = (definition.values() ?: command.values).first { it.name == name }
            val written = checked(input, value, parameters)
            when (input) {
                is ToolInput.Size -> session.setSize(feature, input, written.jsonPrimitive.content)
                is ToolInput.Choice -> session.setDefinition(feature, input.choose(written.jsonPrimitive.content))
                is ToolInput.Point -> session.setDefinition(feature, input.place(written.jsonArray.map { it.jsonPrimitive.content }))
                is ToolInput.Picks, is ToolInput.Text -> Unit
            }
        }
        if (session.toolOpen) session.applyTool()
    }

    private fun ran(command: Command, made: List<Feature>): String = "ran ${command.title}" +
        made.takeIf { it.isNotEmpty() }?.joinToString(prefix = ", made ") { "${it.name} (${it.id.value})" }.orEmpty()

    /** Selects [given] picks in [session]; any not there are thrown, said. */
    private fun pick(session: Session, given: JsonElement) {
        val picks = ToolSchemas.picksOf(given)
        val scene = session.view.shown
        val pickables = { session.view.picks.pickablesOf(scene) }
        val missing = picks.filterNot { pick ->
            when (pick) {
                is SavedPick.Feature -> session.part.featureOrNull(pick.id) != null
                is SavedPick.Element -> pick.id in session.part.elementsById
                is SavedPick.Volume -> pick.id in session.evaluation.bodies
                is SavedPick.Whole -> session.document.parts.any { it.id == pick.id }
                is SavedPick.WholeAssembly -> session.document.assemblies.any { it.id == pick.id }
                is SavedPick.Face, is SavedPick.Edge, is SavedPick.Vertex -> selectionOf(listOf(pick), scene, pickables) != Selection.Empty
            }
        }
        check(missing.isEmpty()) { "the part in front has no " + missing.joinToString(transform = ToolSchemas::written) }
        session.view.select(selectionOf(picks, scene, pickables))
    }

    private fun documentTools(): List<McpTool> = listOf(
        McpTool("read_document", "The document in front, as dittoCAD saves it: its parts, elements, features and parameters", emptyList()) {
            val session = front() ?: return@McpTool NONE_OPEN
            Done(DocumentFormat.encode(session.document))
        },
        McpTool("read_problems", "What failed in the part in front, and why", emptyList()) {
            val session = front() ?: return@McpTool NONE_OPEN
            Done(
                session.evaluation.problems.joinToString("\n") {
                    listOfNotNull(it.feature?.value, it.message, it.remedy).joinToString(": ")
                }.ifEmpty { "none" },
            )
        },
        McpTool(
            "select",
            "Selects what commands act on; no picks selects nothing",
            listOf(ToolInput.Picks(PickKind.entries.toSet(), "What to select", waits = false)),
        ) { arguments ->
            val session = front() ?: return@McpTool NONE_OPEN
            pick(session, arguments[ToolInput.PICKS] ?: JsonArray(emptyList()))
            Done("selected ${describe(session, session.view.selection) ?: "nothing"}")
        },
        McpTool("list_faces", "Every face of the part in front, one pick a line, as tools take them", emptyList()) {
            val session = front() ?: return@McpTool NONE_OPEN
            Done(Selection.Faces(session.view.shown.faces).savedPicks().joinToString("\n", transform = ToolSchemas::written))
        },
        McpTool("list_edges", "Every edge of the part in front, one pick a line, as tools take them", emptyList()) {
            val session = front() ?: return@McpTool NONE_OPEN
            val edges = session.view.picks.pickablesOf(session.view.shown).edges.map { it.key }
            Done(Selection.Edges(edges).savedPicks().joinToString("\n", transform = ToolSchemas::written))
        },
        McpTool(
            "write_document",
            "Replaces the document in front with one written as read_document reads it: one undo step",
            listOf(ToolInput.Text("document", "The whole document, as read_document gives it")),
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
        const val AXES = 3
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

/** A command's name as a tool: `run_` and its id, `feature.fillet` as `run_feature_fillet`. */
fun toolName(command: Command): String = "run_" + command.id.replace('.', '_').replace('-', '_')

/** One tool: its [name], what it does, what it takes, described from [inputs] alone, and what calling it does. */
class McpTool(val name: String, val description: String, val inputs: List<ToolInput>, val call: (JsonObject) -> Done) {
    fun described(): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put("inputSchema", ToolSchemas.of(inputs))
    }
}
