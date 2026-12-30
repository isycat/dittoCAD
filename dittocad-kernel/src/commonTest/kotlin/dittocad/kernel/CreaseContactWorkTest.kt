package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Corners
import dittocad.kernel.blend.Ending
import dittocad.kernel.blend.Turn
import dittocad.kernel.blend.overShortEdge
import dittocad.kernel.blend.turnsAt
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.forgetLately
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CreaseContactWorkTest {
    private val stock = box(4.0, 4.0, 4.0)
    private val corner = stock.vertices.single { it.position == Vec3.ZERO }
    private val edge = stock.edgesEnding(corner).single { it.midpoint.z > 0.0 }
    private val walls = stock.facesOn(edge)
    private val first = walls.single { it.surface.signedDistance(Vec3.Y) == 0.0 }
    private val second = walls.single { it !== first }
    private val tube = Cylinder(Frame.WORLD.copy(origin = Vec3.X + Vec3.Y), 1.0)

    @Test
    fun aContactParallelToTheFarWallNeedsNoSectionOfThatWallWithTheFloor() {
        for (count in listOf(10, 1_000)) {
            val others = (1..count).flatMap { i -> box(1.0, 1.0, 1.0, Vec3(-2.0 * i, 0.0, 0.0), "idle$i").faces }
            val body = Body(stock.faces + others)
            val turns = body.turnsAt(corner)
            val corners = Corners(emptyMap(), emptyMap(), emptyMap(), "round", Tolerance.DEFAULT, turnsAt = body::turnsAt)
            val contacts = ArrayList<Face>()
            val ending = Ending(edge, first, second, { face ->
                contacts += face
                Line(if (face === first) Vec3.Y else Vec3.X, Vec3.Z)
            }, tube, 1.0)

            forgetLately()
            val meetings = TracingWork.meetings
            assertNull(corners.overShortEdge(corner, ending, turns, turns.map(Turn::face)))
            assertEquals(listOf(second, first, first, second), contacts)
            assertEquals(0L, TracingWork.meetings - meetings)

            val made = Blends.fillet(body, listOf(edge), 1.0, "round").orThrow()
            assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT))
            assertEquals(body.faces.size + 1, made.faces.size)
            assertNear(4.0 * (1.0 - PI / 4.0), body.properties.volume - made.properties.volume)
        }
    }
}
