package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How many pockets are cut into the plate's top. */
private const val POCKETS = 24

/** The most faces a fillet on one edge of the plate, or taking it off again, changes: its own and those beside it. */
private const val CHANGED = 8

/**
 * An operation is checked where it changed its solid: a face it left as it was, the very face of what it started from,
 * has nothing new to find, and a shell holding such a face faces the way the one it came from did. A fillet put on one
 * edge of a plate of many pockets, and taken off again, as each blend a file's solid is tried with is, checks the few
 * faces it made and trimmed, never the plate's other faces. The work is counted, whatever else the machine does.
 */
class ChangedFacesCheckedTest {
    /**
     * A 200 by 40 by 10 plate with [POCKETS] pockets cut 5 deep into its top, 6 faces and 5 a pocket, its faces made
     * anew as a file's are read: none of them checked yet.
     */
    private fun pocketed(): Body = (0 until POCKETS).fold(box(200.0, 40.0, 10.0, name = "plate")) { plate, at ->
        Booleans.subtract(plate, box(4.0, 4.0, 6.0, Vec3(8.0 * at + 4.0, 18.0, 5.0), "pocket$at")).orThrow()
    }.let { cut -> Body(cut.faces.map { Face(it.surface, it.forward, it.loops, it.name) }) }

    private fun <T> counted(run: () -> T): Triple<T, Long, Long> {
        val (faces, shells) = CheckWork.faces to CheckWork.shells
        val made = run()
        return Triple(made, CheckWork.faces - faces, CheckWork.shells - shells)
    }

    @Test
    fun aFilletOnOneEdgeChecksOnlyTheFacesItChanged() {
        val plate = pocketed()
        assertEquals(6 + 5 * POCKETS, plate.faces.size, "the plate's faces")
        val edge = Blends.edgesBetween(plate, FaceName("plate.side0"), FaceName("plate.side1"))
        val (rounded, faces, shells) = counted { Blends.fillet(plate, edge, 2.0, "round").orThrow() }
        assertTrue(faces <= CHANGED, "faces checked putting the fillet on: $faces of ${rounded.faces.size}")
        assertEquals(0L, shells, "the plate's one shell faces out as it did")
        val (sharp, removing, turned) = counted {
            Rounds.remove(rounded, rounded.faces.map { it.name }.filter { it.value.startsWith("round") }.toSet()).orThrow()
        }
        assertEquals(plate.faces.size, sharp.faces.size, "sharp again")
        assertTrue(removing <= CHANGED, "faces checked taking it off: $removing of ${sharp.faces.size}")
        assertEquals(0L, turned, "the shell faces out as it did")
    }

    /**
     * Whether an edge of the result passes through a face of it is asked only of pairs that hold a face the fillet made
     * or trimmed, or an edge beside one, and only those are boxed against each other: the pockets' walls and floors,
     * kept as they were, are never paired with each other again. A whole check of the same result pairs them all.
     */
    @Test
    fun aFilletOnOneEdgeSeeksPiercingsOnlyNearWhatItChanged() {
        val plate = pocketed()
        BodyCheck.findings(plate, Tolerance.DEFAULT)
        val edge = Blends.edgesBetween(plate, FaceName("plate.side0"), FaceName("plate.side1"))
        val before = CheckWork.piercingPairs
        val rounded = Blends.fillet(plate, edge, 2.0, "round").orThrow()
        val near = CheckWork.piercingPairs - before
        val copy = Body(rounded.faces.map { Face(it.surface, it.forward, it.loops, it.name) })
        val start = CheckWork.piercingPairs
        assertTrue(BodyCheck.findings(copy, Tolerance.DEFAULT).isEmpty(), "the rounded plate is sound")
        val whole = CheckWork.piercingPairs - start
        assertTrue(near * 2 <= whole, "edge and face pairs weighed for the fillet: $near, by a whole check: $whole")
    }

    @Test
    fun whatAnOperationBreaksOnAFaceItChangedIsStillFound() {
        val plate = pocketed()
        // The plate's top turned the other way round is a face the result has that the plate had not.
        val top = plate.faces.single { it.bounds.min.z > 9.99 }
        val turned = Body(plate.faces.map { if (it === top) Face(it.surface, !it.forward, it.loops, it.name) else it })
        assertTrue(BodyCheck.findingsSince(turned, listOf(plate), Tolerance.DEFAULT).isNotEmpty(), "the turned top is found")
    }
}
