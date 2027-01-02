package dittocad.model

import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.AssemblyId
import dittocad.model.document.BoardIndex
import dittocad.model.document.BoardLink
import dittocad.model.document.BoardSource
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.DocumentLink
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Joint
import dittocad.model.document.JointKind
import dittocad.model.document.Part
import dittocad.model.document.PartFace
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SavedGroup
import dittocad.model.document.boardChange
import dittocad.model.document.importChanged
import dittocad.model.document.importingBoard
import dittocad.model.document.importingPart
import dittocad.model.document.joining
import dittocad.model.document.linkedBoards
import dittocad.model.document.makingImportsLocal
import dittocad.model.document.placing
import dittocad.model.document.refreshingBoard
import dittocad.model.document.refreshingImports
import dittocad.model.document.relinkingImports
import dittocad.model.document.sameBoardGroups
import dittocad.model.document.switchingBoard
import dittocad.model.document.withJoints
import dittocad.model.document.withSavedGroups
import dittocad.model.evaluation.EditedList
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.Pull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BoardImportTest {
    private val file = "controller.dittotrace"
    private val base = PartId("P1")
    private val first = PartId("P2")
    private val second = PartId("P3")

    private fun at(x: Double) = Transform.translation(Vec3(x, 0.0, 0.0))

    private fun board(keys: List<String>, x: Double = 5.0, variant: String? = null, width: String = "2 mm"): BoardSource {
        val members = keys.indices.map { Part(PartId("P${it + 2}"), "Terminal") }
        val outline = ExtrudeFeature(ProfileDefinition.Rectangle(width, "4 mm"), "1 mm")
        val plate = Part(base, "Board").adding("Outline", outline).first
        val document = Document(parts = listOf(plate) + members, nextPart = members.size + 2).placing(
            listOf(Joining.placeOf(base, at(1.0))) + members.mapIndexed { i, part -> Joining.placeOf(part.id, at(x + i)) },
        )
        return BoardSource("control", variant, document, base, members.map { it.id }.zip(keys).toMap())
    }

    private fun Document.member(assembly: AssemblyId, key: String?): PartId =
        parts.single { it.assembly == assembly && it.from?.board?.component == key }.id

    private fun Document.turning(assembly: AssemblyId): Document {
        val turn = Transform(Vec3.Y, -Vec3.X, Vec3.Z, Vec3(10.0, 30.0, 0.0))
        return placing(parts.filter { it.assembly == assembly }.map { Joining.placeOf(it.id, turn after Joining.placementOf(this, it.id)) })
    }

    @Test
    fun aMovedAssemblyKeepsItsOwnIdsAndItsPlacementWhenTheSourceChanges() {
        val (imported, assembly) = Document().importingBoard(file, "Controller", board(listOf("left", "right")))
        val anchor = imported.member(assembly, null)
        val left = imported.member(assembly, "left")
        val right = imported.member(assembly, "right")
        val joint = Joint("Plug", PartFace.origin(left), PartFace.origin(base), JointKind.FIXED)
        val moved = imported.turning(assembly).joining(listOf(joint))
        assertNull(imported.boardChange(moved))
        val saved = DocumentFormat.decode(DocumentFormat.encode(moved))
        val next = board(listOf("new", "left"), x = 6.0, width = "8 mm")
        val (updated, removed) = saved.refreshingBoard(file, next)
        assertEquals(listOf(right), removed)
        assertNull(updated.partsById[right])
        assertEquals(anchor, updated.member(assembly, null))
        assertEquals(left, updated.member(assembly, "left"))
        assertEquals(listOf(joint), updated.joints)
        assertEquals(second, updated.part(left).from?.part)
        val inserted = updated.member(assembly, "new")
        assertNotEquals(right, inserted)
        assertEquals(Joining.placementOf(moved, anchor), Joining.placementOf(updated, anchor))
        assertEquals(Vec3(10.0, 23.0, 0.0), Joining.placementOf(updated, left).translation)
        assertEquals(Vec3(10.0, 24.0, 0.0), Joining.placementOf(updated, inserted).translation)
        val bounds = Evaluator().evaluate(updated.part(anchor), updated.parameters).bodies.values.single().bounds
        assertEquals(8.0, (bounds.max - bounds.min).x, 1e-9)
        assertSame(updated, updated.refreshingBoard(file, next).first)
    }

    @Test
    fun theBoardStaysLinkedWhenBareAndTheMissingJointIsReportedInsteadOfReassigned() {
        val (imported, assembly) = Document().importingBoard(file, "Controller", board(listOf("power")))
        val id = imported.member(assembly, "power")
        val plug = Joint("Plug", PartFace.origin(base), PartFace.origin(id), JointKind.FIXED)
        val (bare, gone) = imported.joining(listOf(plug)).refreshingBoard(file, board(emptyList()))
        assertEquals(listOf(id), gone)
        assertEquals(listOf(plug), bare.joints)
        val (replaced, missing) = bare.refreshingBoard(file, board(listOf("power")))
        assertTrue(missing.isEmpty())
        assertNotEquals(id, replaced.member(assembly, "power"))
        val placed = Joining.placed(replaced, { emptyList() }, emptyMap())
        assertEquals(setOf(0), placed.problems.keys)
        assertEquals(listOf(plug), DocumentFormat.decode(DocumentFormat.encode(replaced)).joints)
    }

    @Test
    fun aSymbolMovedBetweenSheetsKeepsItsJointAndStoresItsCurrentPath() {
        val old = "sheet/top/power/jack"
        val new = "sheet/io/jack"
        val (imported, assembly) = Document().importingBoard(file, "Controller", board(listOf(old, "footprint/jack")))
        val id = imported.member(assembly, old)
        val plug = Joint("Plug", PartFace.origin(id), PartFace.origin(base), JointKind.FIXED)
        val (moved, gone) = imported.joining(listOf(plug)).refreshingBoard(file, board(listOf("footprint/jack", new)))
        assertTrue(gone.isEmpty())
        assertEquals(id, moved.member(assembly, new))
        assertEquals(new, moved.part(id).from?.board?.component)
        assertEquals(listOf(plug), moved.joints)
        val saved = DocumentFormat.decode(DocumentFormat.encode(moved))
        val (repeated, missing) = saved.refreshingBoard(file, board(listOf(old, new)))
        assertEquals(listOf(imported.member(assembly, "footprint/jack")), missing)
        assertEquals(id, repeated.member(assembly, new))
        assertNotEquals(id, repeated.member(assembly, old))
    }

    @Test
    fun addingAndRemovingRepeatedSheetsKeepsOnlyTheExactMatches() {
        val firstPath = "sheet/first/led"
        val secondPath = "sheet/second/led"
        val thirdPath = "sheet/third/led"
        val (imported, assembly) = Document().importingBoard(file, "Controller", board(listOf(firstPath)))
        val id = imported.member(assembly, firstPath)
        val (two, none) = imported.refreshingBoard(file, board(listOf(secondPath, firstPath)))
        assertTrue(none.isEmpty())
        assertEquals(id, two.member(assembly, firstPath))
        val other = two.member(assembly, secondPath)
        assertNotEquals(id, other)
        val (changed, gone) = two.refreshingBoard(file, board(listOf(secondPath, thirdPath)))
        assertEquals(listOf(id), gone)
        assertEquals(other, changed.member(assembly, secondPath))
        assertNotEquals(id, changed.member(assembly, thirdPath))
        val (one, removed) = changed.refreshingBoard(file, board(listOf(secondPath)))
        assertEquals(listOf(changed.member(assembly, thirdPath)), removed)
        assertEquals(other, one.member(assembly, secondPath))
    }

    @Test
    fun aSymbolRepeatedInEitherSnapshotCannotIdentifyTheMovedComponent() {
        val single = board(listOf("sheet/led"))
        val pair = board(listOf("sheet/a/led", "sheet/b/led"))
        val (start, assembly) = Document().importingBoard(file, "Controller", single)
        val (two, gone) = start.refreshingBoard(file, pair)
        assertEquals(listOf(start.member(assembly, "sheet/led")), gone)
        val ids = pair.components.values.map { two.member(assembly, it) }.toSet()
        val (one, removed) = two.refreshingBoard(file, single)
        assertEquals(ids, removed.toSet())
        assertTrue(one.member(assembly, "sheet/led") !in ids)
    }

    @Test
    fun eachPlacementFollowsOnlyItsOwnProjectAndVariant() {
        val source = board(emptyList())
        val (one, a) = Document().importingBoard(file, "A", source)
        val (two, b) = one.importingBoard(file, "B", source)
        val (three, c) = two.importingBoard(file, "C", board(emptyList(), variant = "small"))
        val (four, d) = three.importingBoard("elsewhere", "D", source)
        val moved = four.turning(b).relinkingImports(file, "moved")
        assertEquals(listOf(BoardLink("control"), BoardLink("control", "small")), moved.linkedBoards("moved"))
        val next = board(listOf("power"))
        assertSame(moved, moved.refreshingBoard(file, next).first)
        val (updated, gone) = moved.refreshingBoard("moved", next)
        assertTrue(gone.isEmpty())
        assertEquals(Vec3(5.0, 0.0, 0.0), Joining.placementOf(updated, updated.member(a, "power")).translation)
        assertEquals(Vec3(10.0, 25.0, 0.0), Joining.placementOf(updated, updated.member(b, "power")).translation)
        assertEquals(moved.part(moved.member(c, null)), updated.part(updated.member(c, null)))
        assertEquals(moved.part(moved.member(d, null)), updated.part(updated.member(d, null)))
        assertEquals(2, updated.parts.count { it.from?.board?.component == "power" })
    }

    @Test
    fun switchingOnePlacementKeepsItsFrameAndItsSurvivingComponents() {
        val source = board(listOf("left", "right"))
        val next = board(listOf("power", "left"), x = 6.0)
        val other = BoardSource("other", null, next.document, next.anchor, next.components)
        val (one, a) = Document().importingBoard(file, "A", source)
        val (two, b) = one.importingBoard(file, "B", source)
        val (three, c) = two.importingBoard(file, "C", other)
        val anchor = three.member(b, null)
        val left = three.member(b, "left")
        val right = three.member(b, "right")
        val plug = Joint("Plug", PartFace.origin(base), PartFace.origin(right), JointKind.FIXED)
        val moved = three.turning(b).joining(listOf(plug))
        val switched = moved.switchingBoard(b, other)
        assertEquals(anchor, switched.member(b, null))
        assertEquals(Joining.placementOf(moved, anchor), Joining.placementOf(switched, anchor))
        assertEquals(left, switched.member(b, "left"))
        assertEquals(Vec3(10.0, 23.0, 0.0), Joining.placementOf(switched, left).translation)
        assertNull(switched.partsById[right])
        assertNotEquals(right, switched.member(b, "power"))
        assertEquals(listOf(plug), switched.joints)
        assertEquals(setOf(0), Joining.placed(switched, { emptyList() }, emptyMap()).problems.keys)
        assertSame(moved.part(moved.member(a, "right")), switched.part(switched.member(a, "right")))
        assertSame(moved.part(moved.member(c, "left")), switched.part(switched.member(c, "left")))
        val saved = DocumentFormat.decode(DocumentFormat.encode(switched))
        assertEquals(saved.boardIndex.placements, switched.boardIndex.placements)
        assertEquals(saved.boardIndex.members, switched.boardIndex.members)
        val both = switched.switchingBoard(a, other)
        assertEquals(listOf(BoardLink("other")), both.linkedBoards(file))
        assertSame(both, both.refreshingBoard(file, source).first)
        val bare = board(emptyList())
        val (refreshed, gone) = both.refreshingBoard(file, BoardSource("other", null, bare.document, bare.anchor, bare.components))
        assertEquals(6, gone.size)
        assertEquals(setOf(a, b, c), refreshed.boardIndex.members.keys)
    }

    @Test
    fun switchingOneBoardReadsNoOtherPlacementsOfThatBoard() {
        fun reads(size: Int): Pair<Int, Int> {
            val old = BoardLink("control")
            val parts = List(size + 1) { index ->
                val link = DocumentLink(file, base, "Board", board = old)
                Part(PartId("P$index"), assembly = AssemblyId("A$index"), from = link)
            }
            val document = Document(parts = EditedList.of(parts), nextPart = size + 1)
            val indexed = CountedMap(parts.associateBy { it.id })
            document.partsCarried = indexed
            assertEquals(size + 1, document.partPlaces.size)
            val index = BoardIndex.of(parts)
            val placements = CountedMap(index.placements.getValue(file).getValue(old))
            document.boardsCarried = BoardIndex(mapOf(file to mapOf(old to placements)), index.members)
            val source = board(emptyList())
            val other = BoardSource("other", null, source.document, source.anchor, source.components)
            val switched = document.switchingBoard(AssemblyId("A0"), other)
            val boards = switched.boardIndex.placements.getValue(file)
            assertEquals(size, boards.getValue(old).size)
            assertEquals(setOf(AssemblyId("A0")), boards.getValue(BoardLink("other")).keys)
            return placements.reads to indexed.reads
        }
        val small = reads(10)
        assertTrue(small.first > 0 && small.second > 0)
        assertEquals(small, reads(1_000))
    }

    @Test
    fun aComponentCannotBeMovedRemovedOrMadeIndependentOnItsOwn() {
        val (linked, assembly) = Document().importingBoard(file, "Controller", board(listOf("terminal")))
        val component = linked.member(assembly, "terminal")
        assertNotNull(linked.boardChange(Joining.placing(linked, mapOf(component to at(0.0)))))
        assertNotNull(linked.boardChange(linked.removingPart(component)))
        assertNotNull(linked.boardChange(linked.updatingPart(component) { it.copy(from = null) }))
        assertNotNull(linked.boardChange(linked.addingPart("Unrelated", assembly).first))
        val part = linked.part(component)
        assertNotNull(part.importChanged(part.copy(name = "Renamed")))
        val local = linked.makingImportsLocal(listOf(component))
        assertNull(linked.boardChange(local))
        assertTrue(local.linkedBoards(file).isEmpty())
        assertEquals(linked.places, local.places)
        assertNull(local.boardChange(local.removingPart(component)))
    }

    @Test
    fun joiningTwoTerminalsToOtherPartsPlacesOneRigidBoard() {
        val source = board(listOf("left", "right"))
        val (imported, assembly) = Document().addingPart("Cable").first.importingBoard(file, "Controller", source)
        val anchor = imported.member(assembly, null)
        val left = imported.member(assembly, "left")
        val right = imported.member(assembly, "right")
        val socket = Joint("Socket", PartFace.origin(base), PartFace.origin(left), JointKind.FIXED)
        val cable = Joint("Cable", PartFace.origin(right), PartFace.origin(first), JointKind.FIXED)
        val connected = imported.turning(assembly).joining(listOf(socket, cable))
        val solved = Joining.placed(connected, { emptyList() }, emptyMap())
        assertTrue(solved.problems.isEmpty())
        assertEquals(wholePlaced(connected) { emptyList() }, solved)
        val placed = Joining.placing(connected, solved.placements)
        assertNull(connected.boardChange(placed))
        assertEquals(listOf(socket, cable), placed.joints)
        assertEquals(Vec3.ZERO, Joining.placementOf(placed, left).translation)
        assertEquals(-4.0, Joining.placementOf(placed, anchor).translation.x)
        assertEquals(1.0, Joining.placementOf(placed, right).translation.x)
        assertEquals(1.0, Joining.placementOf(placed, first).translation.x)
        val detached = connected.makingImportsLocal(listOf(anchor))
        assertFalse(detached.sameBoardGroups(connected))
        val free = Joining.placed(detached, { emptyList() }, emptyMap())
        assertEquals(Joining.placementOf(connected, anchor), free.placements[anchor])
    }

    @Test
    fun twoIncompatibleSocketsReportTheUsersJointsAndLeaveTheBoardIntact() {
        val (linked, assembly) = Document().importingBoard(file, "Controller", board(listOf("left", "right")))
        val sockets = listOf("left", "right").map { key ->
            Joint(key, PartFace.origin(base), PartFace.origin(linked.member(assembly, key)), JointKind.FIXED)
        }
        val connected = linked.joining(sockets)
        val result = Joining.placed(connected, { emptyList() }, emptyMap())
        assertEquals(setOf(0, 1), result.problems.keys)
        assertEquals(connected.placedAs(emptyMap()), result.placements)
        assertTrue(result.reached.isEmpty())
    }

    @Test
    fun pullingATerminalCarriesItsBoardAndRespectsAJointOnTheOtherTerminal() {
        val (linked, assembly) = Document().importingBoard(file, "Controller", board(listOf("left", "right")))
        val anchor = linked.member(assembly, null)
        val left = linked.member(assembly, "left")
        val right = linked.member(assembly, "right")
        val pull = Pull(right, Vec3.ZERO, Vec3(11.0, 0.0, 0.0))
        val moved = assertNotNull(Joining.dragged(linked, { emptyList() }, emptyMap(), pull))
        assertEquals(setOf(anchor, left, right), moved.keys)
        assertEquals(6.0, moved.getValue(anchor).translation.x)
        assertEquals(10.0, moved.getValue(left).translation.x)
        assertEquals(11.0, moved.getValue(right).translation.x)
        assertNull(linked.boardChange(Joining.placing(linked, moved)))
        val joint = Joint("Socket", PartFace.origin(base), PartFace.origin(left), JointKind.FIXED)
        val connected = linked.joining(listOf(joint))
        val placed = Joining.placing(connected, Joining.placed(connected, { emptyList() }, emptyMap()).placements)
        val held = assertNotNull(Joining.dragged(placed, { emptyList() }, emptyMap(), pull))
        assertEquals(WholeDragging.dragged(placed, { emptyList() }, emptyMap(), pull), placed.placedAs(held))
        assertEquals(1.0, held.getValue(right).translation.x)
        assertNull(placed.boardChange(Joining.placing(placed, held)))
    }

    @Test
    fun aBallJointAtATerminalAllowsTheBoardToTurnAroundThatTerminal() {
        val (linked, assembly) = Document().importingBoard(file, "Controller", board(listOf("left", "right")))
        val anchor = linked.member(assembly, null)
        val left = linked.member(assembly, "left")
        val right = linked.member(assembly, "right")
        val socket = Joint("Socket", PartFace.origin(base), PartFace.origin(left), JointKind.BALL)
        val connected = Joining.placing(linked, mapOf(base to at(5.0))).joining(listOf(socket))
        val pull = Pull(anchor, Vec3.ZERO, Vec3(5.0, 4.0, 0.0))
        val turned = assertNotNull(Joining.dragged(connected, { emptyList() }, emptyMap(), pull))
        val pivot = turned.getValue(left).translation
        assertTrue(pivot.distanceTo(Vec3(5.0, 0.0, 0.0)) <= Joining.TOLERANCE)
        assertTrue(turned.getValue(anchor).translation.y > 0.0)
        assertEquals(1.0, turned.getValue(right).translation.distanceTo(pivot), Joining.TOLERANCE)
        assertNull(connected.boardChange(Joining.placing(connected, turned)))
    }

    @Test
    fun attachingAndMovingASocketOnlyPlacesItsBoardAndItself() {
        fun reads(size: Int): Int {
            val others = List(size) { Part(PartId("P${it + 1}")) }
            val source = board(listOf("left", "right"))
            val (document, assembly) = Document(parts = others, nextPart = size + 1).importingBoard(file, "Controller", source)
            val anchor = document.member(assembly, null)
            val left = document.member(assembly, "left")
            val right = document.member(assembly, "right")
            val parts = Counted(document.parts)
            val linked = document.copy(parts = parts)
            assertEquals(size + 3, linked.partsById.size)
            assertEquals(size + 3, linked.partPlaces.size)
            assertEquals(listOf(BoardLink("control")), linked.linkedBoards(file))
            parts.reads = 0
            val socket = Joint("Socket", PartFace.origin(base), PartFace.origin(left), JointKind.FIXED)
            val attached = linked.withJoints(listOf(socket))
            val solved = Joining.placed(attached, { emptyList() }, emptyMap())
            assertEquals(setOf(base, anchor, left, right), solved.reached)
            assertEquals(4, solved.partsPlaced)
            val moved = Joining.placing(attached, mapOf(base to at(7.0)))
            val again = assertNotNull(Joining.placedAgain(moved, { emptyList() }, emptyMap(), solved, setOf(base)))
            assertEquals(4, again.partsPlaced)
            assertEquals(3.0, again.placements.getValue(anchor).translation.x)
            assertEquals(8.0, again.placements.getValue(right).translation.x)
            val work = parts.reads
            assertEquals(wholePlaced(moved) { emptyList() }, again)
            return work
        }
        assertEquals(0, reads(10))
        assertEquals(0, reads(1_000))
    }

    @Test
    fun ordinaryImportsFromFormat158StayOrdinaryAndCannotRefreshBoardParts() {
        val source = board(listOf("left"))
        val (plain, id) = assertNotNull(Document().importingPart(file, source.document, first))
        val read = DocumentFormat.decode(DocumentFormat.encode(plain.copy(version = 158)))
        assertEquals(plain, read)
        assertNull(read.part(id).from?.board)
        val (mixed, assembly) = read.importingBoard(file, "Controller", source)
        val changed = source.document.updatingPart(first) { it.copy(name = "New name") }
        val refreshed = mixed.refreshingImports(file, changed).first
        assertEquals("New name", refreshed.part(id).from?.name)
        assertEquals("Terminal", refreshed.part(refreshed.member(assembly, "left")).from?.name)
    }

    @Test
    fun duplicateAndMissingComponentKeysAreRefusedBeforeInsertion() {
        assertFailsWith<IllegalArgumentException> { board(listOf("same", "same")) }
        val source = board(listOf("left"))
        assertFailsWith<IllegalArgumentException> { BoardSource("board", null, source.document, base, emptyMap()) }
    }

    @Test
    fun theLastMemberStopsTheWatchAndRelocatingAFileDoesNotChangeOtherWatches() {
        val source = board(listOf("left", "right"))
        val first = Document().importingBoard(file, "Controller", source).first
        assertEquals(listOf(file), first.importedFiles)
        val (both, other) = first.importingBoard("other.dittotrace", "Other", source)
        assertEquals(listOf(file, "other.dittotrace"), both.importedFiles)
        val moved = both.relinkingImports(file, "found.dittotrace")
        assertEquals(setOf("found.dittotrace", "other.dittotrace"), moved.importedFiles.toSet())
        val only = moved.makingImportsLocal(listOf(moved.member(other, "left")))
        assertEquals(listOf("found.dittotrace"), only.importedFiles)
        val bare = only.refreshingBoard("found.dittotrace", board(emptyList())).first
        assertEquals(1, bare.parts.count { it.from != null })
        assertEquals(listOf("found.dittotrace"), bare.importedFiles)
        assertTrue(bare.removingPart(bare.parts.single { it.from != null }.id).importedFiles.isEmpty())
        assertEquals(listOf(file), first.importedFiles)
    }

    @Test
    fun findingVariantsReadsOnlyTheRequestedFile() {
        fun reads(size: Int): Int {
            val parts = List(size + 1) { index ->
                val link = DocumentLink(if (index == 0) file else "other$index", base, "Board", board = BoardLink("control"))
                Part(PartId("P$index"), assembly = AssemblyId("A$index"), from = link)
            }
            val document = Document(parts = parts)
            val index = BoardIndex.of(parts)
            val files = CountedMap(index.placements)
            document.boardsCarried = BoardIndex(files, index.members)
            assertEquals(listOf(BoardLink("control")), document.linkedBoards(file))
            assertTrue(document.linkedBoards("absent").isEmpty())
            return files.reads
        }
        assertEquals(2, reads(10))
        assertEquals(2, reads(1_000))
    }

    private class CountedMap<K, V>(private val valuesByKey: Map<K, V>) : AbstractMap<K, V>() {
        var reads = 0

        override val size: Int get() = valuesByKey.size

        override val entries: Set<Map.Entry<K, V>> get() = valuesByKey.entries.also { reads += it.size }

        override fun containsKey(key: K): Boolean = (key in valuesByKey).also { reads++ }

        override fun get(key: K): V? = valuesByKey[key].also { reads++ }
    }

    @Test
    fun movingAComponentInTheSourceReadsNoUnrelatedParts() {
        fun reads(size: Int): Int {
            val others = List(size) { Part(PartId("P${it + 1}")) }
            val (document, assembly) = Document(parts = others, nextPart = size + 1).importingBoard(file, "Controller", board(listOf("a")))
            val id = document.member(assembly, "a")
            val parts = Counted(document.parts)
            val linked = document.copy(parts = parts)
            assertEquals(size + 2, linked.partsById.size)
            assertEquals(size + 2, linked.partPlaces.size)
            assertEquals(listOf(BoardLink("control")), linked.linkedBoards(file))
            assertEquals(listOf(file), linked.importedFiles)
            parts.reads = 0
            val refreshed = linked.refreshingBoard(file, board(listOf("a"), x = 7.0)).first
            assertEquals(7.0, Joining.placementOf(refreshed, id).translation.x)
            assertNotNull(linked.boardChange(refreshed))
            assertEquals(listOf(BoardLink("control")), refreshed.linkedBoards(file))
            assertSame(linked.importedFiles, refreshed.importedFiles)
            val saved = refreshed.withSavedGroups(listOf(SavedGroup(id, 1)))
            assertSame(refreshed.importedFiles, saved.importedFiles)
            assertSame(refreshed.partPlaces, saved.partPlaces)
            assertEquals(listOf(file), refreshed.refreshingImports("absent.step", Document()).first.importedFiles)
            return parts.reads
        }
        assertEquals(0, reads(10))
        assertEquals(0, reads(1_000))
    }

    private class Counted(private val parts: List<Part>) : AbstractList<Part>() {
        var reads = 0

        override val size: Int get() = parts.size

        override fun get(index: Int): Part = parts[index].also { reads++ }
    }
}
