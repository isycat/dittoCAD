package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A face tried a kilometre out or in, as the search for how far it goes tries it first, is moved or refused: it is
 * never thrown out of, and the machine is not run out of memory (regression case 388). A hole's wall tried a kilometre
 * wider cast rays a kilometre long through its countersink, each sought along at eight places to the millimetre.
 */
class FarMoveTest {
    private val top = FaceName("box.top")

    private fun parts(): List<Pair<String, Body>> {
        val block = box(30.0, 20.0, 10.0)
        val rim = Blends.edgesBetween(block, top, FaceName("box.side0"))
        val drilled = Booleans.subtract(block, cylinder(3.0, 30.0, Frame.WORLD.copy(origin = Vec3(12.0, 10.0, -5.0)), "h")).orThrow()
        val sunk = Blends.chamfer(drilled, Blends.edgesBetween(drilled, top, FaceName("h.side0")), 2.0, "s").orThrow()
        val lipped = Blends.fillet(
            sunk,
            Blends.edgesBetween(
                sunk,
                top,
                sunk.faces.single {
                    it.name.value.startsWith("s")
                }.name,
            ),
            0.8,
            "f",
        ).orThrow()
        return listOf(
            "a block" to block,
            "chamfered" to Blends.chamfer(block, rim, 2.0, "c").orThrow(),
            "rounded" to Blends.fillet(block, rim, 2.0, "f").orThrow(),
            "countersunk" to sunk,
            "countersunk and rounded" to lipped,
        )
    }

    @Test
    fun aFaceTriedAKilometreOutOrInIsMovedOrRefused() {
        val wrong = parts().flatMap { (part, body) ->
            body.faces.flatMap { face ->
                listOf(FAR, -FAR).mapNotNull { by ->
                    val moved = Shells.moveFace(body, face.name, by) as? Outcome.Done
                    moved?.let {
                        BodyCheck.findings(it.value)
                    }?.takeIf { it.isNotEmpty() }?.let { "$part, ${face.name} by $by: ${it.first().message}" }
                }
            }
        }
        assertEquals(emptyList(), wrong, "moved into a body that fails its check")
    }

    @Test
    fun theRangeOfEveryFaceIsFound() = parts().forEach { (part, body) ->
        body.faces.forEach { face ->
            val range = Shells.moveRange(body, face.name)
            assertTrue(range.start <= 0.0 && range.endInclusive >= 0.0, "$part, ${face.name}: $range")
        }
    }

    /**
     * A move the kernel stops on a fault of its own in, as on a face that nothing bounds, is refused as that, and the
     * refusal keeps where the fault was for whoever reports it.
     */
    @Test
    fun aMoveStoppedOnAFaultIsRefusedAndKeepsWhereTheFaultWas() {
        val block = box(30.0, 20.0, 10.0)
        val bare = Face(block.faces.first().surface, forward = true, loops = emptyList(), name = FaceName("bare"))
        val refused = (Shells.moveFace(Body(block.faces + bare), bare.name, 1.0) as Outcome.Failed).failure
        assertTrue(refused.message.startsWith(FaceMoves.FAULT), refused.message)
        assertEquals(listOf(bare.name), refused.faces)
        assertTrue(!refused.trace.isNullOrBlank(), "where the fault was")
    }

    /**
     * How far a face goes is asked through the same fault and answered: the face goes no way, and whoever asked is not
     * stopped (regression case 397).
     */
    @Test
    fun howFarAFaceGoesIsAnsweredThroughAFault() {
        val block = box(30.0, 20.0, 10.0)
        val bare = Face(block.faces.first().surface, forward = true, loops = emptyList(), name = FaceName("bare"))
        val body = Body(block.faces + bare)
        listOf(Shells.moveHorizon(body, bare.name), Shells.moveRange(body, bare.name)).forEach { range ->
            assertTrue(range != null && range.start == 0.0 && range.endInclusive == 0.0, "$range")
        }
    }

    private companion object {
        const val FAR = 1e6
    }
}
