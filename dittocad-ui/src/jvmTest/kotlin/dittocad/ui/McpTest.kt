package dittocad.ui

import dittocad.kernel.blend.BlendCorner
import dittocad.model.document.Across
import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.Direction
import dittocad.model.document.DocumentFormat
import dittocad.model.document.DraftFeature
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SavedPick
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.FeatureOutcome
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** dittoCAD as an MCP server: off by default, every command a tool, the document read and written (owner, 2026-11-16). */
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
    fun itIsOffUntilTurnedOnAndKeptSo() {
        val preferences = RunPreferences()
        val host = Host()
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences, mcpHost = host)
        workspace.mcp.resume()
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
        val last = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences, mcpHost = Host())
        last.mcp.resume()
        assertFalse(last.mcp.serving, "kept off")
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
        val missing = workspace.commands.map(::toolName).filterNot { it in names }
        assertEquals(emptyList(), missing, "every command")
        assertTrue(listOf("read_document", "write_document", "select", "list_faces", "list_edges", "read_problems").all { it in names })
    }

    @Test
    fun everyToolIsDescribedWholeByItsOwnInputs() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val listed = call(workspace.mcp, 1, "tools/list").getValue("result").jsonObject.getValue("tools").jsonArray.associate {
            it.jsonObject.getValue("name").jsonPrimitive.content to it.jsonObject
        }
        workspace.commands.forEach { command ->
            val tool = listed.getValue(toolName(command))
            val schema = tool.getValue("inputSchema").jsonObject
            assertEquals("object", schema.getValue("type").jsonPrimitive.content, command.id)
            val properties = schema.getValue("properties").jsonObject
            val declared = command.allInputs(workspace.front)
            assertEquals(declared.map { it.input.name }.toSet(), properties.keys, "${command.id} takes what it declares")
            assertEquals(declared.size, properties.keys.size, "${command.id} names each input once")
            val required = schema.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet()
            declared.map { it.input }.forEach { input ->
                assertDescribed(command.id, input, properties.getValue(input.name).jsonObject, input.name in required)
            }
            if (command.forSelection) assertTrue(ToolInput.PICKS in properties, "${command.id} acts on picks, so takes them")
        }
        val fillet = listed.getValue(toolName(workspace.commands.first { it.id == Commands.FILLET })).getValue("inputSchema").jsonObject
        val filletInputs = fillet.getValue("properties").jsonObject
        assertEquals(listOf("picks", "shape", "radius", "corners", "distance"), filletInputs.keys.toList())
        assertTrue(
            filletInputs.getValue(
                "distance",
            ).jsonObject.getValue("description").jsonPrimitive.content.endsWith("Applies when Shape is Chamfer."),
            "a value another choice brings says when it applies",
        )
    }

    /** That [property] of [command]'s schema describes [input] whole: what it is, what it takes, and where it starts. */
    private fun assertDescribed(command: String, input: ToolInput, property: JsonObject, required: Boolean) {
        val words = { name: String -> property.getValue(name).jsonArray.map { it.jsonPrimitive.content } }
        assertTrue(property.getValue("description").jsonPrimitive.content.isNotBlank(), "$command ${input.name} says what it is")
        assertEquals(ToolSchemas.required(input), required, "$command ${input.name} is required only as it must be given")
        when (input) {
            is ToolInput.Picks -> {
                val kinds = property.getValue("items").jsonObject.getValue("oneOf").jsonArray.map {
                    it.jsonObject.getValue("properties").jsonObject.getValue("type").jsonObject.getValue("const").jsonPrimitive.content
                }
                assertEquals(input.kinds.map { it.word }.toSet(), kinds.toSet(), "$command takes picks of its kinds")
                assertEquals(input.waits, required, "$command needs the picks it waits for")
            }
            is ToolInput.Size -> assertEquals(
                input.start,
                property.getValue("default").jsonPrimitive.content,
                "$command ${input.name} starts",
            )
            is ToolInput.Number -> assertEquals(input.written, property.getValue("default").jsonPrimitive.content)
            is ToolInput.Choice -> {
                assertEquals(input.options, words("enum"))
                assertEquals(input.chosen, property.getValue("default").jsonPrimitive.content)
            }
            is ToolInput.Code -> assertEquals(input.source, property.getValue("default").jsonPrimitive.content)
            is ToolInput.OnOff -> assertEquals(input.on, property.getValue("default").jsonPrimitive.boolean)
            is ToolInput.Point -> assertEquals(input.coordinates, words("default"))
            is ToolInput.Text -> assertTrue(required)
            is ToolInput.Operation -> assertEquals(Makes.entries.map { it.label }, words("enum"))
            is ToolInput.Reference -> if (input.options.isNotEmpty() && (input.picks == null || input.picks == OnModel.PATH)) {
                assertEquals(input.options, words("enum"))
            }
            is ToolInput.Targets -> assertEquals("array", property.getValue("type").jsonPrimitive.content)
            is ToolInput.Reading -> error("$command lists ${input.text}, which is read, as an input")
        }
    }

    @Test
    fun picksAreKeptInTheFormSelectionGroupsKeepThem() {
        val kinds = SavedPick.serializer().descriptor.getElementDescriptor(1).elementDescriptors.map { it.serialName }.toSet()
        assertEquals(kinds, PickKind.entries.map { it.word }.toSet(), "one pick kind for each kind of saved pick")
    }

    @Test
    fun aClientFilletsAnEdgeAtARadiusInOneCall() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val session = checkNotNull(workspace.front)
        val mcp = workspace.mcp
        val edges = tool(mcp, 1, "list_edges").getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content
        val edge = edges.lines().first { it.contains("\"F1\"") }
        val ran = tool(mcp, 2, "run_feature_fillet", """{"picks":[$edge],"radius":"1.5 mm","corners":"Even"}""")
        assertFalse(ran.getValue("isError").jsonPrimitive.boolean, "$ran")
        val fillet = session.part.features.last()
        val definition = fillet.definition as BlendFeature
        assertEquals("1.5 mm", definition.size, "sized as its field sizes it")
        assertEquals(BlendCorner.EVEN, definition.corner)
        assertNull(session.openTool(), "applied")
        assertIs<FeatureOutcome.Done>(session.evaluation.outcomes[fillet.id])
        val wrong = tool(mcp, 3, "run_feature_fillet", """{"picks":[$edge],"radius":"3 deg"}""")
        assertTrue(wrong.getValue("isError").jsonPrimitive.boolean, "a radius is a length")
        val none = tool(mcp, 4, "run_feature_fillet", """{"picks":[{"type":"feature","id":"F999"}]}""")
        assertTrue(none.getValue("isError").jsonPrimitive.boolean, "nothing of that id")
    }

    @Test
    fun aClientDraftsFacesWithEveryValueTheInspectorShows() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val session = checkNotNull(workspace.front)
        val faces = tool(
            workspace.mcp,
            1,
            "list_faces",
        ).getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content
        val face = faces.lines().first { it.contains("\"F1.side") }
        val ran = tool(
            workspace.mcp,
            2,
            "run_feature_draft",
            """{"picks":[$face],"angle":"5 deg","parallel_to":"XY","through":["1 mm","2 mm","3 mm"],"pull":"Against the normal"}""",
        )
        assertFalse(ran.getValue("isError").jsonPrimitive.boolean, "$ran")
        val draft = session.part.features.last().definition as DraftFeature
        val plane = PlaneReference.Principal(SketchPlane.XY, listOf("1 mm", "2 mm", "3 mm"))
        assertEquals(DraftFeature(draft.faces, "5 deg", plane, flipped = true), draft)
        val values = checkNotNull(draft.values(session)).map { it.name }
        val schema = call(workspace.mcp, 3, "tools/list").getValue("result").jsonObject.getValue("tools").jsonArray
            .first { it.jsonObject.getValue("name").jsonPrimitive.content == "run_feature_draft" }.jsonObject
            .getValue("inputSchema").jsonObject.getValue("properties").jsonObject.keys
        assertEquals(listOf("picks") + values, schema.toList(), "the tool takes what the inspector shows, from one list")
        val wrong = tool(workspace.mcp, 4, "run_feature_draft", """{"picks":[$face],"parallel_to":"QQ"}""")
        assertTrue(wrong.getValue("isError").jsonPrimitive.boolean, "one of its options only")
    }

    @Test
    fun aClientAddsABoxOfTheSizeItAsks() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val session = checkNotNull(workspace.front)
        val ran = tool(workspace.mcp, 1, "run_create_box", """{"width":"30 mm","distance":"5 mm"}""")
        assertFalse(ran.getValue("isError").jsonPrimitive.boolean, "$ran")
        val box = session.part.features.last().definition as ExtrudeFeature
        val profile = box.profile as ProfileDefinition.Rectangle
        assertEquals("30 mm", profile.width)
        assertEquals("20 mm", profile.height, "left out, as the tool starts it")
        assertEquals("5 mm", box.distance)
    }

    @Test
    fun aClientSetsAValueAnotherChoiceBringsOnlyOnceThatChoiceIsMade() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val session = checkNotNull(workspace.front)
        val ran =
            tool(workspace.mcp, 1, "run_create_box", """{"profile":"Circle","radius":"7 mm","extent":"Infinite","direction":"Against"}""")
        assertFalse(ran.getValue("isError").jsonPrimitive.boolean, "$ran")
        val cylinder = session.part.features.last().definition as ExtrudeFeature
        assertEquals(ProfileDefinition.Circle("7 mm"), cylinder.profile)
        assertEquals(Extent.ThroughAll(Direction.AGAINST), cylinder.extent)
        assertIs<Operation.Cut>(cylinder.operation, "without end it only takes away, as its inspector makes it")
        val early = tool(workspace.mcp, 2, "run_create_box", """{"radius":"7 mm"}""")
        assertTrue(early.getValue("isError").jsonPrimitive.boolean, "a box has no radius")
        assertTrue(
            "Profile is Circle" in early.getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content,
            "$early",
        )
    }

    @Test
    fun aClientKeepsAVolumeOutOfWhatItCuts() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val session = checkNotNull(workspace.front)
        val plate = session.part.features.first().id
        val body = session.evaluation.bodies.keys.first { it.creator == plate }
        val ran = tool(workspace.mcp, 1, "run_create_cut_box", """{"acts_on":[{"volume":"${body.value}","acts":false}]}""")
        assertFalse(ran.getValue("isError").jsonPrimitive.boolean, "$ran")
        val cut = session.part.features.last().definition as ExtrudeFeature
        assertEquals(setOf(body), cut.operation.targets?.exclude?.toSet(), "kept out as its switch keeps it out")
        val none = tool(workspace.mcp, 2, "run_create_cut_box", """{"acts_on":[{"volume":"B999","acts":false}]}""")
        assertTrue(none.getValue("isError").jsonPrimitive.boolean, "no such volume")
    }

    @Test
    fun aClientPatternsAVolumeInRowsAndMirrorsItInAPlane() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val session = checkNotNull(workspace.front)
        val plate = session.part.features.first().id
        tool(workspace.mcp, 1, "select", """{"picks":[{"type":"feature","id":"${plate.value}"}]}""")
        val ran = tool(
            workspace.mcp,
            2,
            "run_feature_pattern",
            """{"count":"4","spacing":"90 mm","rows":"Several (grid)","rows_along":"Z","row_count":"3","row_spacing":"50 mm"}""",
        )
        assertFalse(ran.getValue("isError").jsonPrimitive.boolean, "$ran")
        val pattern = session.part.features.last().definition as PatternFeature
        assertEquals("4", pattern.count)
        assertEquals("90 mm", (pattern.placement as Placement.Along).spacing)
        assertEquals(Across(Axis.Z, "50 mm", "3"), pattern.across)
        tool(workspace.mcp, 3, "select", """{"picks":[{"type":"feature","id":"${plate.value}"}]}""")
        val mirrored =
            tool(workspace.mcp, 4, "run_feature_mirror", """{"plane":"principal","parallel_to":"XY","through":["0 mm","0 mm","-5 mm"]}""")
        assertFalse(mirrored.getValue("isError").jsonPrimitive.boolean, "$mirrored")
        val mirror = session.part.features.last().definition as MirrorFeature
        assertEquals(PlaneReference.Principal(SketchPlane.XY, listOf("0 mm", "0 mm", "-5 mm")), mirror.plane)
    }

    @Test
    fun everyKindAToolMakesIsSetFromItsOwnValues() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val made = workspace.commands.mapNotNull { command -> command.makes?.let { command.id to it } }
        assertTrue(made.isNotEmpty())
        made.forEach { (id, definition) ->
            val all = checkNotNull(definition.allValues(workspace.front)) { "$id declares the values of what it makes" }
            assertEquals(all.map { it.input.name }.distinct(), all.map { it.input.name }, "$id names each value once")
            assertTrue(all.none { it.input is ToolInput.Reading }, "$id gives nothing only read")
        }
        val kinds =
            setOf(Commands.ADD_BOX, SketchCommands.EXTRUDE, SketchCommands.REVOLVE, SketchCommands.SWEEP, Commands.PATTERN, Commands.MIRROR)
        assertTrue(kinds.all { kind -> made.any { it.first == kind } }, "each tool that makes a feature says what it makes")
    }

    @Test
    fun aClientSelectsAFeatureRunsACommandOnItAndReadsWhatItMade() {
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), mcpHost = Host())
        val session = checkNotNull(workspace.front)
        val mcp = workspace.mcp
        val block = session.part.features.first { it.definition.operation != null && session.volumesOf(it.id).isNotEmpty() }.id
        val selected = tool(mcp, 1, "select", """{"picks":[{"type":"feature","id":"${block.value}"}]}""")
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
        val refused = tool(mcp, 5, "select", """{"picks":[{"type":"feature","id":"F999"}]}""")
        assertTrue(refused.getValue("isError").jsonPrimitive.boolean, "nothing of that id")
        assertTrue(FeatureId("F999") != block)
    }
}
