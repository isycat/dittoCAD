package dittocad.ui

import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The elements panel's rows of the parts not being edited are those listed before only while nothing they show changed:
 * an assembly folded, another part opened, or a part renamed lists them anew.
 */
class RowsListedAgainTest {
    @Test
    fun rowsListedAsBeforeFollowFoldsOpeningsAndNames() {
        val parts = (1..4).map { i ->
            Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm")).first
                .copy(id = PartId("P$i"), name = "Part $i", assembly = AssemblyId("A${(i + 1) / 2}"))
        }
        val assemblies = (1..2).map { Assembly(AssemblyId("A$it"), "Assembly $it", null, place = it) }
        val engineRuns = Executors.newSingleThreadExecutor()
        val handed = ConcurrentLinkedQueue<() -> Unit>()
        val engines = EngineThread(deliver = { handed.add(it) }, engine = engineRuns)
        val session = Session(
            Document(parts = parts, nextPart = 5, assemblies = assemblies, nextAssembly = 3),
            "blocks",
            null,
            engines,
        )
        val settle = { while (session.evaluating || handed.isNotEmpty()) handed.poll()?.invoke() ?: Thread.sleep(1) }
        settle()
        session.view.enterPart(PartId("P1"))
        settle()
        val folds = TreeFolds()
        val listed = { session.listRows(folds.opened, folds.folded, folds.openedIn) }
        val partsListed = { listed().filterIsInstance<ListRow.OfPart>().map { it.name } }
        assertEquals(listOf("Part 1", "Part 2", "Part 3", "Part 4"), partsListed())
        assertEquals(listed(), listed(), "listed again as it was")

        folds.folded["assembly:A2"] = true
        assertEquals(listOf("Part 1", "Part 2"), partsListed(), "an assembly folded")
        folds.folded.remove("assembly:A2")

        folds.openedIn["part:P3"] = true
        val opened = listed()
        assertTrue(opened.any { it is ListRow.InPart && it.part == PartId("P3") }, "another part opened lists its rows")
        folds.openedIn.remove("part:P3")
        assertTrue(listed().none { it is ListRow.InPart }, "and folded again lists none")

        session.renamePart(PartId("P4"), "Lid")
        settle()
        assertEquals(listOf("Part 1", "Part 2", "Part 3", "Lid"), partsListed(), "a part renamed")
        engines.close()
    }
}
