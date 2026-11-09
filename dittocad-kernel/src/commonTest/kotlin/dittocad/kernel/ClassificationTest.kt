package dittocad.kernel

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A Boolean classifies one face of each stretch no cut crosses and spreads that side across the rest; it keeps the same
 * faces as classifying every face by a point of its own. The structural check finds a shell inside out by a ray from one
 * of its faces.
 */
class ClassificationTest {
    private fun outcome(result: Outcome<Body>): String = when (result) {
        is Outcome.Done -> result.value.faces.map { "${it.name} ${it.forward}" }.sorted().joinToString("\n") +
            "\nvolume ${if (result.value.isEmpty) 0.0 else MassProperties.of(result.value).volume}"
        is Outcome.Failed -> "failed: ${result.failure}"
    }

    private fun assertSpreadingChangesNothing(a: Body, b: Body, what: String) = BooleanKind.entries.forEach { kind ->
        val each = outcome(Booleans.classifyingEachFace(kind, a, b))
        assertEquals(each, outcome(Booleans.apply(kind, a, b)), "$what, $kind")
        assertTrue("failed" !in each, "$what, $kind: $each")
    }

    private fun gridBox(random: Random, name: String) = box(
        random.nextInt(1, 4) * 5.0,
        random.nextInt(1, 4) * 5.0,
        random.nextInt(1, 4) * 5.0,
        Vec3(random.nextInt(0, 4) * 5.0, random.nextInt(0, 4) * 5.0, random.nextInt(0, 4) * 5.0),
        name,
    )

    private fun gridCylinder(random: Random, name: String): Body {
        val base = Vec3(random.nextInt(0, 5) * 5.0, random.nextInt(0, 5) * 5.0, random.nextInt(0, 4) * 5.0)
        return cylinder(random.nextInt(1, 4) * 2.5, random.nextInt(1, 4) * 5.0, Frame(base, Vec3.X, Vec3.Y), name)
    }

    /** A square plate [holes] by [holes] square holes, at [at]. */
    private fun perforated(holes: Int, at: Vec3, name: String): Body {
        val square = { corner: Vec2 ->
            val points = listOf(corner, corner + Vec2(5.0, 0.0), corner + Vec2(5.0, 5.0), corner + Vec2(0.0, 5.0))
            ProfileLoop.Path(points.first(), points.drop(1).map(Segment::LineTo) + Segment.LineTo(points.first()))
        }
        val grid = (0 until holes).flatMap { i -> (0 until holes).map { j -> square(Vec2(10.0 * i + 3.0, 10.0 * j + 3.0)) } }
        val side = 10.0 * holes + 1.0
        return Solids.extrude(Profile(Profile.rectangle(side, side).outer, grid), Frame(at, Vec3.X, Vec3.Y), 10.0, name).orThrow()
    }

    private fun inverted(faces: List<Face>): List<Face> =
        faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins) }

    @Test
    fun gridBoxesAndCylindersKeepTheFacesEachFaceAloneWouldKeep() {
        val random = Random(9119)
        repeat(CASES) { case ->
            assertSpreadingChangesNothing(gridBox(random, "a"), gridBox(random, "b"), "boxes $case")
            assertSpreadingChangesNothing(gridBox(random, "a"), gridCylinder(random, "b"), "box and cylinder $case")
            assertSpreadingChangesNothing(gridCylinder(random, "a"), gridCylinder(random, "b"), "cylinders $case")
        }
    }

    @Test
    fun perforatedPlatesKeepTheFacesEachFaceAloneWouldKeep() {
        val first = perforated(4, Vec3.ZERO, "first")
        assertSpreadingChangesNothing(first, perforated(4, Vec3(5.0, 5.0, 5.0), "second"), "offset plates")
        assertSpreadingChangesNothing(first, perforated(3, Vec3(4.0, 4.0, 0.0), "flush"), "plates flush at top and bottom")
    }

    @Test
    fun aVoidAndPartsApartKeepTheFacesEachFaceAloneWouldKeep() {
        val hollow = Booleans.subtract(box(30.0, 30.0, 30.0), box(10.0, 10.0, 10.0, Vec3(10.0, 10.0, 10.0), "void")).orThrow()
        val apart = Body(box(5.0, 5.0, 40.0, Vec3(-2.0, 12.0, -5.0), "post").faces + box(4.0, 4.0, 4.0, Vec3(40.0, 0.0, 0.0), "far").faces)
        assertSpreadingChangesNothing(hollow, apart, "hollow box and two posts")
        assertSpreadingChangesNothing(hollow, box(4.0, 4.0, 4.0, Vec3(13.0, 13.0, 13.0), "inside the void"), "a box in the void")
    }

    @Test
    fun aShellInsideOutIsFoundByARay() {
        val solid = box(10.0, 20.0, 30.0)
        assertEquals(emptyList(), BodyCheck.findings(solid))
        assertEquals(listOf("a shell is inside out"), BodyCheck.findings(Body(inverted(solid.faces))).map { it.message })
        val round = cylinder(5.0, 10.0)
        assertEquals(listOf("a shell is inside out"), BodyCheck.findings(Body(inverted(round.faces))).map { it.message })
    }

    @Test
    fun aVoidFacesInwardAndASolidInsideASolidIsInsideOut() {
        val outer = box(30.0, 30.0, 30.0)
        val inner = box(10.0, 10.0, 10.0, Vec3(10.0, 10.0, 10.0), "inner")
        assertEquals(emptyList(), BodyCheck.findings(Body(outer.faces + inverted(inner.faces))))
        val nested = BodyCheck.findings(Body(outer.faces + inner.faces))
        assertEquals(listOf("a shell is inside out"), nested.map { it.message })
        assertEquals(inner.faces.map { it.name }.toSet(), nested.single().faces.toSet())
    }

    private companion object {
        const val CASES = 40
    }
}
