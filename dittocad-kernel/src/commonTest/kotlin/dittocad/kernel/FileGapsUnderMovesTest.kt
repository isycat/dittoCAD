package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A solid whose faces miss each other by a hair, as a file's do, is found sound where an edit meets that hair and no more. */
class FileGapsUnderMovesTest {
    /** [body] with the surface of each face [from] takes the one it gives, its edges left where they are. */
    private fun shifted(body: Body, from: (Surface) -> Surface?): Body = Body(
        body.faces.map { face -> from(face.surface)?.let { Face(it, face.forward, face.loops, face.name, face.origins) } ?: face },
        body.motion,
    )

    /** A block with a sunk bore in it, its cone [low] below where its rim has it, cut at a slant through that rim. */
    private fun cutThroughARim(low: Double): Body {
        val bore = ProfileLoop.Path(
            Vec2(0.0, -1.0),
            listOf(Vec2(2.0, -1.0), Vec2(2.0, 5.0), Vec2(8.0, 11.0), Vec2(0.0, 11.0), Vec2(0.0, -1.0)).map { Segment.LineTo(it) },
        )
        val upright = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val sunk = Solids.revolve(Profile(bore), upright, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "sunk").orThrow()
        val block = Booleans.subtract(box(20.0, 20.0, 10.0, Vec3(-10.0, -10.0, 0.0)), sunk).orThrow()
        val filed = shifted(block) { (it as? Cone)?.copy(frame = it.frame.copy(origin = it.frame.origin - Vec3.Z * low)) }
        val off = Solids.cylinder(40.0, 20.0, "off", Frame(Vec3(0.0, 0.0, 5.0), Vec3(1.0, 0.0, 0.14).normalized(), Vec3.Y)).orThrow()
        return Booleans.subtract(filed, off).orThrow()
    }

    private fun Body.alongTheCone(): Edge = edges.single { edge ->
        facesOn(edge).map { it.surface::class }.toSet() ==
            setOf(Cone::class, Plane::class)
    }

    @Test
    fun aCornerWithinTheToleranceOfBothFacesIsOnTheEdgeTheyCrossInAtASlant() {
        // The corners stay where the bore and the cut have them, and the cone's edge runs where the cone lies.
        val exact = cutThroughARim(0.0)
        val low = cutThroughARim(OFF_CONE)
        val (was, now) = exact.alongTheCone() to low.alongTheCone()
        val along = Edge(now.curve, now.start, now.end, was.startVertex, was.endVertex)
        val cone = low.faces.single { it.surface is Cone }.surface
        val made = Body(
            exact.faces.map { face ->
                val loops = face.loops.map { loop -> Loop(loop.coedges.map { if (it.edge === was) Coedge(along, it.forward) else it }) }
                Face(if (face.surface is Cone) cone else face.surface, face.forward, loops, face.name, face.origins)
            },
            exact.motion,
        )
        assertTrue(along.endGap > Tolerance.DEFAULT.linear, "the edge's end lies further off its corner than the tolerance")
        assertEquals(emptyList(), BodyCheck.findings(made, Tolerance.DEFAULT))
    }

    private companion object {
        // Straight off its cone the rim lies the cosine of 45 degrees of this: within the tolerance.
        const val OFF_CONE = 1.4e-7

        // Twice the tolerance, as walls of a file run on into each other.
        const val SEAM_GAP = 2e-7
    }

    @Test
    fun aFilletAcrossTheSeamOfWallsThatMissEachOtherIsSound() {
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(20.0, 0.0)),
                Segment.ArcTo(Vec2(25.0, 5.0), Vec2(20.0, 5.0), true),
                Segment.LineTo(Vec2(25.0, 20.0)),
                Segment.LineTo(Vec2(0.0, 20.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val block = Solids.extrude(Profile(outline), Frame.WORLD, 10.0, "block").orThrow()
        val filed = shifted(block) { (it as? Cylinder)?.copy(radius = it.radius + SEAM_GAP) }
        val top = filed.faces.first { it.name.value == "block.top" }
        val rounded = Blends.fillet(filed, top.edges, 1.0, "round", Tolerance.DEFAULT).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(rounded, listOf(filed), Tolerance.DEFAULT))
    }
}
