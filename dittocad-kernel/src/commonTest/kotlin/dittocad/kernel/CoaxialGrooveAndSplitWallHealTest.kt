package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BlendBridges
import dittocad.kernel.construct.Heals
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.Unrounding
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Covers three resurfacing and fillet-removal cases:
 * 1. Deleting a concave cylindrical land between two coaxial cones meeting tangent side cylinders.
 * 2. Removing a fillet whose side wall was parted into two coplanar pieces by a staying boss.
 * 3. Guarding [BlendBridges] against degenerate near-collinear arc sections.
 */
class CoaxialGrooveAndSplitWallHealTest {
    @Test
    fun concaveCylinderBetweenCoaxialConesClosesToSharpCircle() {
        val rimWithLand = revolvedRim(withLand = true)
        val rimSharp = revolvedRim(withLand = false)

        val land = rimWithLand.faces.single { face ->
            val cyl = face.surface as? Cylinder ?: return@single false
            abs(cyl.radius - 14.0) < 1e-6 && face.bounds.minZ > 4.0 && face.bounds.maxZ < 8.0
        }
        val healed = Heals.deleteFaces(rimWithLand, setOf(land.name)).orThrow()

        val findings = BodyCheck.findingsSince(healed, listOf(rimWithLand), Tolerance.DEFAULT.over(rimWithLand)).map { it.message }
        assertEquals(emptyList(), findings)
        assertTrue(healed.faces.none { it.name == land.name }, "the cylindrical land is gone")
        assertEquals(2, healed.faces.count { it.surface is Cone }, "both coaxial cones remain")
        assertNear(rimSharp.properties.volume, checkedProperties(healed).volume, 1e-4, "matches rim without land")
        assertTrue(healed.properties.volume > rimWithLand.properties.volume, "closing the concave groove adds material")
    }

    @Test
    fun filletOverSplitCoplanarWallComesOffAndMergesWall() {
        val plate = box(40.0, 30.0, 10.0, name = "plate")
        val wall = box(40.0, 12.0, 12.0, Vec3(0.0, 18.0, 10.0), "wall")
        val step = Booleans.union(plate, wall).orThrow()
        val cornerEdge = step.edges.single { abs(it.midpoint.y - 18.0) < 1e-6 && abs(it.midpoint.z - 10.0) < 1e-6 }
        val rounded = Blends.fillet(step, listOf(cornerEdge), 2.0, "cove").orThrow()
        val boss = box(8.0, 17.0, 16.0, Vec3(16.0, 0.0, 10.0), "boss")
        val split = Booleans.union(rounded, boss).orThrow()
        val expected = Booleans.union(step, boss).orThrow()

        val floorPieces = split.faces.filter { face ->
            val plane = face.surface as? Plane ?: return@filter false
            abs(plane.frame.z.z) > 1.0 - 1e-6 && abs(face.bounds.minZ - 10.0) < 1e-6 && abs(face.bounds.maxZ - 10.0) < 1e-6
        }
        assertEquals(2, floorPieces.size, "the staying boss parts the floor into two coplanar pieces")

        val round = split.faces.single { it.surface is Cylinder && it.name.value.startsWith("cove") }
        val healed = Rounds.remove(split, setOf(round.name)).orThrow()

        assertEquals(emptyList(), BodyCheck.findingsSince(healed, listOf(split), Tolerance.DEFAULT.over(split)).map { it.message })
        assertTrue(healed.faces.none { it.name == round.name }, "the fillet is gone")
        assertNear(expected.properties.volume, checkedProperties(healed).volume, 1e-5, "matches unfilleted step with boss")
    }

    @Test
    fun degenerateNearCollinearBridgeSectionDoesNotThrow() {
        val radius = 1e8
        val span = 1e-3 / radius
        val curve = Circle(Frame.WORLD, radius)
        val v0 = Vertex(curve.point(0.0))
        val v1 = Vertex(curve.point(span))
        val edge = Edge(curve, 0.0, span, v0, v1)
        val face = Face(
            Plane(Frame.WORLD),
            forward = true,
            loops = listOf(Loop(listOf(Coedge(edge, true), Coedge(edge, false)))),
            name = FaceName("flat"),
        )
        val body = Body(listOf(face))
        val bridges = BlendBridges(body, { it.surface }, Unrounding(emptySet(), emptySet()), Tolerance.DEFAULT)
        assertEquals(emptyList(), bridges.of(body.vertices))
    }

    private fun revolvedRim(withLand: Boolean): Body {
        val profile = if (withLand) {
            Profile.polygon(
                listOf(
                    Vec2(20.0, 0.0),
                    Vec2(20.0, 12.0),
                    Vec2(16.0, 12.0),
                    Vec2(14.0, 7.0),
                    Vec2(14.0, 5.0),
                    Vec2(16.0, 0.0),
                ),
            )
        } else {
            // The two coaxial cones extended to their intersection circle at r = 13.6, z = 6.0.
            Profile.polygon(
                listOf(
                    Vec2(20.0, 0.0),
                    Vec2(20.0, 12.0),
                    Vec2(16.0, 12.0),
                    Vec2(13.6, 6.0),
                    Vec2(16.0, 0.0),
                ),
            )
        }
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), PI / 2.0, "rim").orThrow()
    }
}
