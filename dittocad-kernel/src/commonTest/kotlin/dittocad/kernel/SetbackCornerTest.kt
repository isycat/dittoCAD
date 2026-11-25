package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.SetbackPatch
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.transformed
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Set-back corners, where balls of different radii meet: a patch bounded by the blends' circles and curves on the faces. */
class SetbackCornerTest {
    private fun block() = box(40.0, 30.0, 20.0, name = "box")

    private fun edge(body: Body, a: String, b: String) = Blends.edgesBetween(body, FaceName(a), FaceName(b))

    private fun meshVolume(body: Body, tessellator: Tessellator = Tessellator()): Double =
        tessellator.mesh(body).orThrow().faces.sumOf { face ->
            (face.triangles.indices step 3).sumOf { t ->
                val (p, q, w) = (0..2).map { face.positions[face.triangles[t + it]] }
                (p dot (q cross w)) / 6
            }
        }

    /** Every edge of [patch] meets the face beyond it without a crease. */
    private fun assertSmooth(body: Body, patch: Face) {
        for (edge in patch.edges) {
            val neighbour = body.faces.single { it !== patch && edge in it.edges }
            for (t in (1..9).map { edge.start + (edge.end - edge.start) * it / 10 }) {
                val p = edge.curve.point(t)
                assertTrue(
                    (patch.normalAt(p) - neighbour.normalAt(p)).length < 1e-7,
                    "the corner meets ${neighbour.name} at an angle at $p",
                )
            }
        }
    }

    /** The patch's normal turns no more than a right angle from its middle's anywhere inside: it does not fold over. */
    private fun assertUnfolded(patch: SetbackPatch) {
        val middle = patch.normal(Vec2(0.0, 0.0))
        for (ring in listOf(0.2, 0.5, 0.8, 0.95)) {
            for (k in 0 until 36) {
                val uv = Vec2(cos(k * 0.1745), sin(k * 0.1745)) * (ring * 0.85)
                assertTrue((patch.normal(uv) dot middle) > 0.0, "the patch folds at $uv")
            }
        }
    }

    /**
     * Three of a box's edges at a corner filleted with radii running from 2 to 4 along them: where they meet, their balls
     * differ, so the corner is set back. The solid is valid, the patch meets each cone and face without a crease and
     * does not fold, and its mesh agrees with its exact volume, the closer the finer it is drawn.
     */
    @Test
    fun threeFilletsOfVaryingRadiusAtACornerMeetInASetBackPatch() {
        val body = block()
        val three = edge(body, "box.top", "box.side0") + edge(body, "box.top", "box.side1") + edge(body, "box.side0", "box.side1")
        val result = Blends.filletVarying(body, three, 2.0, 4.0, "f").orThrow()
        val volume = checkedProperties(result).volume
        val patch = result.faces.single { it.surface is SetbackPatch }
        assertSmooth(result, patch)
        assertUnfolded(patch.surface as SetbackPatch)
        val coarse = abs(meshVolume(result) / volume - 1)
        val fine = abs(meshVolume(result, Tessellator(chordTolerance = 0.001)) / volume - 1)
        assertTrue(coarse < 2e-3, "mesh volume off by $coarse")
        assertTrue(fine < coarse / 4, "a finer mesh comes no closer: $coarse, then $fine")
        assertEquals(10, result.faces.size, "the box's six faces, three cones and the corner")
    }

    /** The same in a pocket's corner, where the three fillets are concave and the patch adds material rather than taking it. */
    @Test
    fun threeConcaveFilletsOfVaryingRadiusInAPocketsCornerMeetInASetBackPatch() {
        val pocketed = Booleans.subtract(block(), box(20.0, 12.0, 12.0, Vec3(10.0, 9.0, 10.0), "pocket")).orThrow()
        val three = edge(pocketed, "pocket.bottom", "pocket.side0") + edge(pocketed, "pocket.bottom", "pocket.side1") +
            edge(pocketed, "pocket.side0", "pocket.side1")
        assertEquals(3, three.size)
        val result = Blends.filletVarying(pocketed, three, 1.0, 2.0, "f").orThrow()
        val volume = checkedProperties(result).volume
        assertTrue(volume > checkedProperties(pocketed).volume, "concave fillets add material")
        val patch = result.faces.single { it.surface is SetbackPatch }
        assertSmooth(result, patch)
        assertUnfolded(patch.surface as SetbackPatch)
        val coarse = abs(meshVolume(result) / volume - 1)
        val fine = abs(meshVolume(result, Tessellator(chordTolerance = 0.001)) / volume - 1)
        assertTrue(coarse < 2e-3 && fine < coarse / 4, "mesh volume off by $coarse, then $fine")
    }

    /** [three]'s fillets, of [radii] in turn, at the corner they meet at: set back, valid, smooth, unfolded, and meshed close to the exact volume. */
    private fun assertSetBack(body: Body, three: List<Edge>, radii: List<Double>) {
        val result = Blends.filletEach(body, three.zip(radii).toMap(), "f").orThrow()
        val volume = checkedProperties(result).volume
        val patch = result.faces.single { it.surface is SetbackPatch }
        assertSmooth(result, patch)
        assertUnfolded(patch.surface as SetbackPatch)
        val coarse = abs(meshVolume(result) / volume - 1)
        val fine = abs(meshVolume(result, Tessellator(chordTolerance = 0.001)) / volume - 1)
        assertTrue(coarse < 2e-3 && fine < coarse / 4, "$radii: mesh volume off by $coarse, then $fine")
        assertEquals(body.faces.size + 4, result.faces.size, "$radii: the faces, three fillets and the corner")
    }

    /**
     * Three of a box's edges at a corner filleted with different radii, each its own throughout: the balls differ where
     * they meet, so the corner is set back, for any mix of radii, two alike or all three different.
     */
    @Test
    fun threeFilletsOfDifferentRadiiAtACornerMeetInASetBackPatch() {
        val body = block()
        val three = edge(body, "box.top", "box.side0") + edge(body, "box.top", "box.side1") + edge(body, "box.side0", "box.side1")
        for (radii in listOf(
            listOf(2.0, 3.0, 4.0),
            listOf(4.0, 2.0, 3.0),
            listOf(3.0, 4.0, 2.0),
            listOf(2.0, 2.0, 3.0),
            listOf(1.0, 3.0, 3.0),
        )) {
            assertSetBack(body, three, radii)
        }
    }

    /** The same in a pocket's corner, the three fillets concave. */
    @Test
    fun threeConcaveFilletsOfDifferentRadiiInAPocketsCornerMeetInASetBackPatch() {
        val pocketed = Booleans.subtract(block(), box(20.0, 12.0, 12.0, Vec3(10.0, 9.0, 10.0), "pocket")).orThrow()
        val three = edge(pocketed, "pocket.bottom", "pocket.side0") + edge(pocketed, "pocket.bottom", "pocket.side1") +
            edge(pocketed, "pocket.side0", "pocket.side1")
        for (radii in listOf(listOf(1.0, 1.5, 2.0), listOf(2.0, 1.0, 1.0))) {
            val result = Blends.filletEach(pocketed, three.zip(radii).toMap(), "f").orThrow()
            assertTrue(checkedProperties(result).volume > checkedProperties(pocketed).volume, "concave fillets add material")
            assertSetBack(pocketed, three, radii)
        }
    }

    /**
     * Every edge of a box, and of a box whose end is cut on a slant so its corners there are not square, filleted with
     * radii taken in turn from a list: at each corner whose three radii differ the corner is set back, smooth and
     * unfolded, and at each whose three are one it is a ball; the solid is valid and its mesh comes to its exact volume.
     */
    @Test
    fun everyEdgeFilletedWithRadiiInTurnSetsBackEachCornerWhoseRadiiDiffer() {
        val slant = box(100.0, 100.0, 200.0, Vec3(28.0, -10.0, -100.0), "cut")
            .transformed(Transform.rotation(Vec3.Y, -0.4, Vec3(28.0, 0.0, 20.0)))
        val slanted = Booleans.subtract(block(), slant).orThrow()
        for (body in listOf(block(), slanted)) {
            for (sizes in listOf(listOf(1.0, 2.0, 3.0), listOf(2.0, 1.5), listOf(1.0, 1.0, 2.0, 3.0, 1.5))) {
                val radii = body.edges.withIndex().associate { (index, edge) -> edge to sizes[index % sizes.size] }
                val result = Blends.filletEach(body, radii, "f").orThrow()
                val volume = checkedProperties(result).volume
                val corners = body.edges.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
                val mixed = corners.count { vertex ->
                    body.edges.filter { it.startVertex === vertex || it.endVertex === vertex }.map(radii::getValue).distinct().size > 1
                }
                val patches = result.faces.filter { it.surface is SetbackPatch }
                assertEquals(mixed, patches.size, "$sizes: a set-back patch at each corner whose radii differ")
                patches.forEach { assertSmooth(result, it) }
                patches.forEach { assertUnfolded(it.surface as SetbackPatch) }
                val coarse = abs(meshVolume(result) / volume - 1)
                val fine = abs(meshVolume(result, Tessellator(chordTolerance = 0.001)) / volume - 1)
                assertTrue(coarse < 2e-3 && fine < coarse / 4, "$sizes: mesh volume off by $coarse, then $fine")
            }
        }
    }
}
