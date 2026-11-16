package dittocad.ui

import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureId
import dittocad.model.document.PatternFeature
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** dittoCAD as an MCP server: off at first, every command a tool, the document read and written (owner, 2026-11-16). */
class McpTest {
    /** A host that listens nowhere, answering what it is given as a client's requests. */
    private class Host : McpHost {
        var answer: ((String) -> String?)? = null

        override fun start(answer: (String) -> String?): Result<String> = Result.success("test").also { this.answer = answer }

        override fun stop() {
            answer = null
        }
    }

    private fun call(mcp: Mcp, id: Int, method: String, params: String = "{}"): JsonObject = Json.parseToJsonElement(
        checkNotNull(mcp.answer("""{"jsonrpc":"2.0","id":$id,"method":"$method","params":$params}""")),
    ).jsonObject

    private fun tool(mcp: Mcp, id: Int, name: String, arguments: String = "{}"): JsonObject =
        call(mcp, id, "tools/call", """{"name":"$name","arguments":$arguments}""").getValue("result").jsonObject

    @Test
    fun itIsOffUntilTurnedOnAndKeptOn() {
        val preferences = RunPreferences()
        val host = Host()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences, mcpHost = host)
        assertFalse(workspace.mcp.serving, "off by default")
        assertNull(host.answer)
        workspace.mcp.serve(true)
        assertTrue(workspace.mcp.serving)
        assertEquals("test", workspace.mcp.address)
        val again = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences, mcpHost = Host())
        again.mcp.resume()
        assertTrue(again.mcp.serving, "kept on")
        workspace.mcp.serve(false)
        assertNull(host.answer)
    }

    @Test
    fun everyCommandIsATool() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val mcp = workspace.mcp
        val initialized = call(mcp, 1, "initialize", """{"protocolVersion":"2025-06-18"}""").getValue("result").jsonObject
        assertEquals("dittoCAD", initialized.getValue("serverInfo").jsonObject.getValue("name").jsonPrimitive.content)
        assertNull(mcp.answer("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""), "a notification has no answer")
        val names = call(mcp, 2, "tools/list").getValue("result").jsonObject.getValue("tools").jsonArray
            .map { it.jsonObject.getValue("name").jsonPrimitive.content }.toSet()
        val missing = workspace.commands.map { "run_" + it.id.replace('.', '_').replace('-', '_') }.filterNot { it in names }
        assertEquals(emptyList(), missing, "every command")
        assertTrue(listOf("read_document", "write_document", "select", "list_faces", "read_problems").all { it in names })
    }

    @Test
    fun aClientSelectsAFeatureRunsACommandOnItAndReadsWhatItMade() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val session = checkNotNull(workspace.front)
        val mcp = workspace.mcp
        val block = session.part.features.first { it.definition.operation != null && session.volumesOf(it.id).isNotEmpty() }.id
        val selected = tool(mcp, 1, "select", """{"kind":"feature","id":"${block.value}"}""")
        assertFalse(selected.getValue("isError").jsonPrimitive.boolean, "$selected")
        val ran = tool(mcp, 2, "run_feature_pattern")
        assertFalse(ran.getValue("isError").jsonPrimitive.boolean, "$ran")
        assertTrue(session.part.features.any { (it.definition as? PatternFeature)?.source == block }, "a pattern of it")
        val text = tool(mcp, 3, "read_document").getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content
        assertEquals(session.document, DocumentFormat.decode(text), "read as saved")
        val fewer = session.document.updatingPart(session.active) { part -> part.copy(features = part.features.dropLast(1)) }
        val written =
            tool(
                mcp,
                4,
                "write_document",
                Json.encodeToString(
                    JsonObject.serializer(),
                    JsonObject(mapOf("document" to kotlinx.serialization.json.JsonPrimitive(DocumentFormat.encode(fewer)))),
                ),
            )
        assertFalse(written.getValue("isError").jsonPrimitive.boolean, "$written")
        assertTrue(session.part.features.none { it.definition is PatternFeature }, "written whole")
        session.undo()
        assertTrue(session.part.features.any { it.definition is PatternFeature }, "one undo step")
        val refused = tool(mcp, 5, "select", """{"kind":"feature","id":"F999"}""")
        assertTrue(refused.getValue("isError").jsonPrimitive.boolean, "nothing of that id")
        assertTrue(FeatureId("F999") != block)
    }
}
