package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTreeWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.Shelled
import dittocad.kernel.topology.TrieWork
import dittocad.kernel.topology.box
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A blend of a few edges costs what is near them: the faces read of the solid, the lookups carried, the faces its check
 * asks and the boxes put in trees are the same in a solid of a hundred faces and of ten thousand, both where the faces
 * lie in many shells and where they lie in one. What the result carries (its shells, its trees of boxes, what its check
 * finds) is what making it anew from its faces gives.
 */
class BlendScaleWorkTest {
    private fun boxes(count: Int): Body = Body(
        (0 until count).flatMap { index ->
            val at = Frame(Vec3((index % ROW) * SPACING, (index / ROW) * SPACING, 0.0), Vec3.X, Vec3.Y)
            Solids.box(Vec3(SIDE, SIDE, SIDE), "b$index", at).orThrow().faces
        },
    )

    // A shaft of [steps] rings, each a narrow and a wide one: one shell of four faces a step and its two ends.
    private fun shaft(steps: Int): Body {
        val rings = (0 until steps).flatMap { step ->
            val (low, high) = (2 * step).toDouble() to (2 * step + 1).toDouble()
            listOf(Vec2(NARROW, low), Vec2(NARROW, high), Vec2(WIDE, high), Vec2(WIDE, high + 1))
        }
        val points = listOf(Vec2(0.0, 0.0)) + rings + Vec2(0.0, 2.0 * steps)
        return Solids.revolve(Profile.polygon(points), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "s").orThrow()
    }

    private fun Body.between(a: String, b: String): List<Edge> = Blends.edgesBetween(this, FaceName(a), FaceName(b))

    /** The work of blending [edges] of [body] again, after a first blend made what the solid keeps for its next. */
    private fun work(body: Body, edges: List<Edge>): List<Long> {
        Blends.fillet(body, edges, RADIUS, "f").orThrow()
        val before = counted()
        val made = Blends.fillet(body, edges, RADIUS, "f").orThrow()
        assertTrue(made.faces.size > body.faces.size - edges.size, "the blend was made")
        return counted().zip(before) { now, was -> now - was }
    }

    private fun counted(): List<Long> = listOf(FaceReads.faces, TrieWork.entries, CheckWork.faces, BoxTreeWork.boxes)

    @Test
    fun aBlendAmongManyShellsCostsWhatIsNearIt() {
        val (few, many) = listOf(FEW_BOXES, MANY_BOXES).map { count ->
            // The blended box is one carried itself, as each step of a drag blends a body a blend made.
            val plain = boxes(count)
            val body = Blends.fillet(plain, plain.between("b${count - 1}.top", "b${count - 1}.side0"), RADIUS, "w").orThrow()
            val again = work(body, body.between("b0.bottom", "b0.side2") + body.between("b0.bottom", "b0.side3"))
            // Blends one after another, each of the body the one before made, none of them blended twice.
            val next = Blends.fillet(body, body.between("b1.top", "b1.side2"), RADIUS, "n").orThrow()
            val before = counted()
            Blends.fillet(next, next.between("b2.top", "b2.side2"), RADIUS, "m").orThrow()
            again + counted().zip(before) { now, was -> now - was }
        }
        assertTrue(few[1] > 0, "the lookups were carried")
        assertEquals(few, many, "faces read, entries carried, faces checked, boxes put in trees among $FEW_BOXES and $MANY_BOXES boxes")
    }

    @Test
    fun aBlendOfOneShellCostsWhatIsNearIt() {
        val (few, many) = listOf(FEW_STEPS, MANY_STEPS).map { steps ->
            val body = shaft(steps)
            assertEquals(1, body.shells.size, "the shaft is one shell")
            work(body, body.between("s.side2", "s.side3"))
        }
        assertEquals(
            few,
            many,
            "faces read, entries carried, faces checked, boxes put in trees on shafts of $FEW_STEPS and $MANY_STEPS steps",
        )
    }

    @Test
    fun aBlendThatMakesAShellAnewAsksWhichWayThatShellAloneFaces() {
        val (few, many) = listOf(FEW_BOXES, MANY_BOXES).map { count ->
            val plain = boxes(count)
            val body = Blends.fillet(plain, plain.between("b${count - 1}.top", "b${count - 1}.side0"), RADIUS, "w").orThrow()
            // Every face of the box blended all round its corner is made anew: its shell holds no face it had.
            val corner = body.between("b1.top", "b1.side0") + body.between("b1.top", "b1.side1") +
                body.between("b1.side0", "b1.side1")
            val shells = CheckWork.shells
            work(body, corner) + (CheckWork.shells - shells)
        }
        assertEquals(2L, few.last(), "the shell made anew is asked which way it faces, once for each blend")
        assertEquals(
            few,
            many,
            "faces read, entries carried, faces checked, boxes put in trees and shells asked among $FEW_BOXES and $MANY_BOXES boxes",
        )
    }

    @Test
    fun whatABlendCarriesIsWhatMakingItAnewGives() {
        val body = boxes(EVEN_BOXES)
        val corner = Blends.fillet(
            body,
            body.between("b1.top", "b1.side0") + body.between("b1.top", "b1.side1") + body.between("b1.side0", "b1.side1"),
            RADIUS,
            "g",
        )
            .orThrow()
        val again = Blends.fillet(
            corner,
            corner.between("b2.top", "b2.side3") + corner.between("b2.bottom", "b2.side3"),
            RADIUS,
            "h",
        ).orThrow()
        val rings = shaft(FEW_STEPS).let { shaft -> Blends.fillet(shaft, shaft.between("s.side2", "s.side3"), RADIUS, "r").orThrow() }
        listOf(Triple("corner", corner, body), Triple("again", again, corner), Triple("rings", rings, null)).forEach { (case, made, from) ->
            assertTrue(made.shelledHeld.isInitialized(), "the shells were carried: $case")
            // A box blended all round its corner is a shell made whole anew, with no face it had: which way it faces is asked.
            assertEquals(case != "corner", made.shelledHeld.value.carried, "each shell holds a face kept: $case")
            val anew = Body(made.faces)
            val carried = made.shelledHeld.value
            val found = Shelled.of(anew)
            assertEquals(found.count, carried.count, "shells: $case")
            assertEquals(found.troubled, carried.troubled, "shells whose count is wrong")
            val pairs = made.faces.map { carried.shellOf(it) to found.shellOf(it) }.distinct()
            assertEquals(found.count, pairs.size, "each shell carried is one found")
            made.faces.forEach { face ->
                val near = face.box.let { Aabb(it.min, it.max) }
                assertEquals(anew.facesMeeting(near, MARGIN), made.facesMeeting(near, MARGIN), "faces meeting ${face.name}")
                assertEquals(anew.edgesMeeting(near, MARGIN), made.edgesMeeting(near, MARGIN), "edges meeting ${face.name}")
            }
            from?.let {
                assertEquals(
                    BodyCheck.newFindings(anew, listOf(it), Tolerance.DEFAULT),
                    BodyCheck.newFindings(made, listOf(it), Tolerance.DEFAULT),
                    "what the check finds",
                )
            }
        }
    }

    private companion object {
        const val ROW = 40
        const val SPACING = 20.0
        const val SIDE = 10.0
        const val RADIUS = 0.25
        const val NARROW = 10.0
        const val WIDE = 12.0
        const val MARGIN = 1e-6
        const val EVEN_BOXES = 6
        const val FEW_BOXES = 17
        const val MANY_BOXES = 1700
        const val FEW_STEPS = 25
        const val MANY_STEPS = 2500
    }
}
