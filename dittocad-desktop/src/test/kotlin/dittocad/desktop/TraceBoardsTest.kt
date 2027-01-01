package dittocad.desktop

import dittocad.exchange.step.StepImport
import dittocad.kernel.geometry.Cylinder
import dittocad.model.document.BoardLink
import dittocad.model.document.Document
import dittocad.model.document.ImportedFeature
import dittocad.model.document.importingBoard
import dittocad.model.document.refreshingBoard
import dittocad.model.evaluation.Joining
import dittocad.ui.FileRequest
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.Drill
import dittotrace.board.ExtrudedModel
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Group
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.Via
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.project.Project
import dittotrace.project.ProjectError
import dittotrace.project.withNewBoard
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TraceBoardsTest {
    @Test
    fun anIncompleteSaveKeepsTheProjectError() {
        val saved = project("U1").toFile()
        val partial = saved.copyOf(saved.lastIndex)
        assertTrue(Project.isProject(partial))
        val failure = assertFailsWith<IllegalArgumentException> { TraceBoards.read(partial, emptyList()) }
        assertTrue(failure.cause is ProjectError)
        assertEquals(failure.cause?.message, failure.message)
    }

    @Test
    fun aMissingFileKeepsItsLastAssemblyAndTheNextSaveMovesTheSamePart() = runBlocking {
        val path = Files.createTempFile("controller", ".dittotrace")
        val file = path.toString()
        val session = Session(Document(), "Case")
        val files = checkNotNull(Workspace(session, documentFiles = ThumbnailCachingFiles()).files)
        try {
            Files.write(path, project("U1").toFile())
            files.perform(FileRequest.ImportDocument(session, at = file))
            val saved = session.document
            val part = saved.parts.single { it.name == "U1" }
            assertEquals(5.0, Joining.placementOf(saved, part.id).translation.x)
            Files.delete(path)
            files.perform(FileRequest.RefreshImports(session, file))
            assertSame(saved, session.document)
            assertTrue(file in files.unreadable)
            Files.write(path, project("U2", 7_000_000).toFile())
            files.perform(FileRequest.RefreshImports(session, file))
            assertTrue(files.unreadable.isEmpty())
            assertEquals("U2", session.document.part(part.id).name)
            assertEquals(7.0, Joining.placementOf(session.document, part.id).translation.x)
        } finally {
            Files.deleteIfExists(path)
        }
    }

    @Test
    fun aMovedViaKeepsItsWallButAReplacementAtTheSamePointDoesNot() {
        fun wall(x: Int, id: Uuid): String {
            val stack = PadStack(PadShape(size = Point(800_000, 800_000)), Drill(Point(400_000, 400_000)))
            val drilled = board().edited { add(Via(id, Point(x, 4_000_000), stack)) }
            val project = Project.empty("Example").withNewBoard("Main", drilled)
            val source = TraceBoards.read(project.toFile(), emptyList()).single()
            val base = source.document.part(source.anchor).features.single().definition as ImportedFeature
            val solid = StepImport.read(base.step.text()).single()
            assertTrue(solid.findings.isEmpty(), solid.findings.toString())
            return solid.body.faces.single { it.surface is Cylinder }.name.value
        }
        val first = wall(5_000_000, Uuid(1, 6))
        assertEquals(first, wall(7_000_000, Uuid(1, 6)))
        assertNotEquals(first, wall(5_000_000, Uuid(1, 7)))
    }

    @Test
    fun refreshingTwoGroupedViasFollowsTheirWallsWhenTheyExchangePlaces() {
        val file = "Example.dittotrace"
        val stack = PadStack(PadShape(size = Point(800_000, 800_000)), Drill(Point(400_000, 400_000)))
        val left = Via(Uuid(1, 6), Point(5_000_000, 4_000_000), stack)
        val right = Via(Uuid(1, 7), Point(7_000_000, 4_000_000), stack)
        fun source(first: Via, second: Via) = board().edited {
            add(first)
            add(second)
            add(Group(Uuid(1, 8), "Pair", listOf(first.id, second.id)))
        }.let { drilled ->
            val saved = Project.empty("Example").withNewBoard("Main", drilled).toFile()
            TraceBoards.read(saved, emptyList()).single()
        }

        val original = Document().importingBoard(file, "Main", source(left, right)).first
        val anchor = original.parts.single { it.from?.board != null }.id
        fun walls(document: Document): Map<Double, String> {
            val base = document.part(anchor).features.single().definition as ImportedFeature
            val solid = StepImport.read(base.step.text()).single()
            assertTrue(solid.findings.isEmpty(), solid.findings.toString())
            return solid.body.faces.mapNotNull { face ->
                val wall = face.surface as? Cylinder ?: return@mapNotNull null
                wall.frame.origin.x to face.name.value
            }.toMap()
        }

        val before = walls(original)
        assertEquals(setOf(5.0, 7.0), before.keys)
        assertNotEquals(before.getValue(5.0), before.getValue(7.0))
        val swapped = source(left.copy(at = right.at), right.copy(at = left.at))
        val (updated, removed) = original.refreshingBoard(file, swapped)
        assertTrue(removed.isEmpty())
        assertEquals(mapOf(5.0 to before.getValue(7.0), 7.0 to before.getValue(5.0)), walls(updated))
    }

    @Test
    fun anOutlineWithMeasuredHeightSuppliesTheMissingBody() {
        val design = Project.empty("Example").withNewBoard("Main", board("U1", hasModel = false))
        val source = TraceBoards.read(design.toFile(), emptyList()).single()
        val component = source.document.part(source.components.keys.single())
        assertEquals("U1", component.name)
        assertTrue(component.features.isNotEmpty())
    }

    @Test
    fun aSavedDesignCarriesTheSameComponentThroughRenumberingAndRemoval() {
        val file = "Example.dittotrace"
        val first = TraceBoards.read(project("U1").toFile(), emptyList()).single()
        val document = Document().importingBoard(file, "Main", first).first
        val part = document.parts.single { it.name == "U1" }
        val selection = listOf(BoardLink(first.board))
        val moved = TraceBoards.read(project("U2", 7_000_000).toFile(), selection).single()
        val (updated, removed) = document.refreshingBoard(file, moved)
        assertTrue(removed.isEmpty())
        assertEquals("U2", updated.part(part.id).name)
        assertEquals(5.0, Joining.placementOf(document, part.id).translation.x)
        assertEquals(7.0, Joining.placementOf(updated, part.id).translation.x)
        assertNotEquals(part.features, updated.part(part.id).features)
        val bare = TraceBoards.read(project().toFile(), selection).single()
        val (last, gone) = updated.refreshingBoard(file, bare)
        assertEquals(listOf(part.id), gone)
        assertEquals("Main", last.parts.single { it.from?.board != null }.name)
    }

    @Test
    fun anExplicitBoardSurvivesAnotherBoardJoiningTheFile() {
        val original = project("U1")
        val key = BoardLink(original.head.boards.single().file)
        val bytes = original.withNewBoard("Other", board()).toFile()
        assertFailsWith<IllegalArgumentException> { TraceBoards.read(bytes, emptyList()) }
        val main = TraceBoards.read(bytes, listOf(key)).single()
        assertEquals(key.board, main.board)
        assertEquals("U1", main.document.part(main.components.keys.single()).name)
        assertFailsWith<IllegalArgumentException> { TraceBoards.read(bytes, listOf(BoardLink("missing"))) }
    }

    private fun project(reference: String? = null, x: Int = 5_000_000) = Project.empty("Example").withNewBoard("Main", board(reference, x))

    private fun board(reference: String? = null, x: Int = 5_000_000, hasModel: Boolean = true) = Board().edited {
        add(rectangle(Uuid(1, 1), Point(20_000_000, 10_000_000), Layer.EDGE_CUTS))
        if (reference != null) {
            val text = StyledText(reference, TextFormat(Point(500_000, 500_000)))
            val label = BoardText(Uuid(1, 3), text, Point.ZERO, Layer.FRONT_SILK)
            val drawing = rectangle(Uuid(1, 4), Point(1_000_000, 2_000_000), Layer.FRONT_FABRICATION)
            add(
                Footprint(
                    Uuid(1, 2),
                    LibraryId("test", "case"),
                    Layer.FRONT_COPPER,
                    transform = Transform(offset = Point(x, 4_000_000)),
                    fields = listOf(FootprintField(FootprintField.REFERENCE, label)),
                    drawings = listOf(drawing),
                    height = 1_000_000,
                    models = if (hasModel) listOf(ExtrudedModel(Uuid(1, 5), 1_000_000)) else emptyList(),
                ),
            )
        }
    }

    private fun rectangle(id: Uuid, end: Point, layer: Layer) = BoardShape(id, Graphic(Figure.Rectangle(Point.ZERO, end)), layer)
}
