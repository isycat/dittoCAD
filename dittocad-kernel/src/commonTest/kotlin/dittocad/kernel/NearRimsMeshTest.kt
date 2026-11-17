package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val CHORD = 0.02

/** Well under the chord tolerance, as a pocket's rim came 0.017 to 0.019 mm from the rim beside it on Wabeco's solids. */
private const val GAP = 0.012

/**
 * A face whose loops come nearer each other than its chords stray meshes: each loop is drawn finer there, so the loops
 * laid flat do not cross. A pocket dragged over Wabeco's parts came 0.017 mm inside a screw head's rim and 0.019 mm
 * beside the flat cut into a cone, and their faces could not be meshed: "the boundary crosses itself where the face is
 * laid flat to be meshed".
 */
class NearRimsMeshTest {
    @Test
    fun aPocketJustInsideARimMeshes() {
        val head = Booleans.subtract(Solids.cylinder(3.5, 1.0, "head").orThrow(), Solids.cylinder(1.75, 1.0, "bore").orThrow()).orThrow()
        // Round the rim, so some pocket lies where a chord of it strays the most.
        (0 until PLACES).forEach { place ->
            val turn = (place + 0.5) * PI / (PLACES * RIM_PIECES)
            val centre = Vec3(cos(turn), sin(turn), 0.0) * (3.5 - 0.2 - GAP) + Vec3(0.0, 0.0, 0.5)
            assertMeshes(
                Booleans.subtract(head, Solids.cylinder(0.2, 1.0, "pocket", Frame(centre, Vec3.X, Vec3.Y)).orThrow()).orThrow(),
                "head",
            )
        }
    }

    @Test
    fun aPocketBesideAFlatCutIntoAConeMeshes() {
        // A cone from radius 5 at the foot to 3 four up, about z, its side cut flat where y passes 2.5.
        val frustum = Solids.revolve(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(5.0, 0.0), Vec2(3.0, 4.0), Vec2(0.0, 4.0))),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "cone",
        ).orThrow()
        val flat = Booleans.subtract(
            frustum,
            Solids.box(Vec3(20.0, 10.0, 10.0), "cut", Frame(Vec3(-10.0, 2.5, -1.0), Vec3.X, Vec3.Y)).orThrow(),
        )
            .orThrow()
        // Round pockets into the cone's side, across it, each rim GAP short of the flat at its height, at heights along the flat.
        val radius = 0.5
        (0 until PLACES).forEach { place ->
            val height = 1.0 + 2.0 * place / PLACES
            val reach = sqrt((5.0 - 0.5 * height).let { it * it } - radius * radius)
            val highest = { angle: Double -> reach * sin(angle) + radius * cos(angle) }
            val angle = (0 until BISECTIONS).fold(0.0 to PI / 2) { (low, high), _ ->
                val middle = (low + high) / 2
                if (highest(middle) < 2.5 - GAP) middle to high else low to middle
            }.first
            val along = Vec3(cos(angle), sin(angle), 0.0)
            val pocket = Solids.cylinder(
                radius,
                3.0,
                "pocket",
                Frame(
                    along * (reach - 1.5) + Vec3(0.0, 0.0, height),
                    Vec3.Z,
                    along cross Vec3.Z,
                ),
            )
                .orThrow()
            assertMeshes(Booleans.subtract(flat, pocket).orThrow(), "cone")
        }
    }

    private fun assertMeshes(made: Body, rim: String, pocket: String = "pocket") {
        val face = made.faces.first { face -> face.name.value.startsWith(rim) && face.edges.any { edge -> edge.from(pocket, made) } }
        val (rims, others) = face.edges.partition { it.from(pocket, made) }
        val gap = rims.minOf { near -> others.minOf { other -> sampled(near).minOf(other::distanceTo) } }
        assertTrue(gap < CHORD, "the pocket's rim lies $gap from the face's other edges, nearer than the chords stray")
        val mesh = Tessellator(CHORD).mesh(made)
        assertTrue(mesh is Outcome.Done, "meshed: ${(mesh as? Outcome.Failed)?.failure?.message}")
    }

    /** Whether [this] edge bounds a face of [made] named after [pocket]. */
    private fun Edge.from(pocket: String, made: Body): Boolean =
        made.faces.any { face -> face.name.value.startsWith(pocket) && this in face.edges }

    private fun sampled(edge: Edge): List<Vec3> = List(SAMPLES + 1) {
        edge.curve.point(edge.start + (edge.end - edge.start) * it / SAMPLES)
    }

    private companion object {
        const val SAMPLES = 400
        const val PLACES = 24
        const val BISECTIONS = 60

        // The pieces a half of the head's rim is drawn in at the chord tolerance: 15.
        const val RIM_PIECES = 15
    }
}
