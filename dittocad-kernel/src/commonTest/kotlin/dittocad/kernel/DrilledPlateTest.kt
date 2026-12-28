package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DrilledPlate
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.locate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DrilledPlateTest {
    private val width = 24.0
    private val height = 16.0
    private val depth = 4.0
    private val radius = 1.5
    private val pitch = 2.0
    private val wall = 0.5
    private val reach = 2.0
    private val spacing = 5.0
    private val fit = Tolerance.DEFAULT

    private fun slot(): ProfileLoop {
        val left = Vec2(width / 2, height / 2)
        val right = left + Vec2(spacing, 0.0)
        val out = Vec2(0.0, reach)
        return ProfileLoop.Path(
            left - out,
            listOf(
                Segment.LineTo(right - out),
                Segment.ArcTo(right + out, right, true),
                Segment.LineTo(left + out),
                Segment.ArcTo(left - out, left, true),
            ),
        )
    }

    private fun holes(): ProfileLoop {
        val first = Vec2(depth, height / 2)
        val second = first + Vec2(pitch, 0.0)
        val mid = (first + second) * 0.5
        val out = Vec2(0.0, sqrt(radius * radius - pitch * pitch / 4))
        return ProfileLoop.Path(
            mid - out,
            listOf(Segment.ArcTo(mid + out, second, true), Segment.ArcTo(mid - out, first, true)),
        )
    }

    private fun pocket(): Body {
        val span = width / 2 + spacing + reach + 2.5 * wall
        val stock = Profile(Profile.rectangle(span, height).outer, listOf(holes()))
        val blank = Solids.extrude(stock, Frame.WORLD, depth, "plate").orThrow()
        val floor = depth / 4
        val base = Frame.WORLD.copy(origin = Vec3.Z * floor)
        val cutter = Solids.extrude(Profile(slot()), base, depth, "channel").orThrow()
        val milled = Booleans.subtract(blank, cutter).orThrow()
        fun rounded(body: Body, z: Double, size: Double, name: String): Body {
            val edge = body.edges.first {
                val arc = it.curve as? Circle
                arc != null && abs(arc.radius - reach) <= fit.linear && abs(it.midpoint.z - z) <= fit.linear
            }
            return Blends.fillet(body, listOf(edge), size, name, chain = true).orThrow()
        }
        return rounded(rounded(milled, floor, wall, "floor"), depth, wall / 2, "lip")
    }

    private fun plate(): Body {
        val profile = Profile(Profile.rectangle(width, height).outer, listOf(holes(), slot()))
        val stock = Solids.extrude(profile, Frame.WORLD, depth, "plate").orThrow()
        val edge = stock.edges.first {
            val arc = it.curve as? Circle
            arc != null && abs(arc.radius - reach) <= fit.linear && abs(it.midpoint.z - depth) <= fit.linear
        }
        return Blends.chamfer(stock, listOf(edge), wall, "rim", chain = true).orThrow()
    }

    private fun opening(plate: Body) = setOf(plate.faces.first { it.surface is Cone }.name)

    private fun expected(): Double {
        val r = radius + wall
        val half = pitch / 2
        val strip = 2 * (r * r * asin(half / r) + half * sqrt(r * r - half * half))
        val bores = PI * r * r + strip
        val end = reach + wall
        val slot = PI * end * end + 2 * spacing * end
        val area = (width - 2 * wall) * (height - 2 * wall) - bores - slot
        val b = wall * (sqrt(2.0) - 1.0)
        val bevel = b * b * (spacing + PI / 2 * (end + b / 3))
        return area * (depth - 2 * wall) - bevel
    }

    @Test
    fun thePickedBevelLeavesASharpCornerInsideTheDrilledPlate() {
        val plate = plate()
        val picked = opening(plate)
        val made = Shells.shell(plate, wall, picked, "shell", fit).orThrow()
        assertEquals(2, made.shells.size)
        assertNotNull(made.faceCalled(picked.single()))
        assertNear(expected(), checkedProperties(plate).volume - checkedProperties(made).volume)
    }

    @Test
    fun openingASlotLeavesTheFullWallOppositeIt() {
        val plate = pocket()
        val end = width / 2 + spacing
        val pick = plate.faces.single {
            val side = it.surface
            side is Cylinder && abs(side.radius - reach) <= fit.linear && abs(side.frame.origin.x - end) <= fit.linear
        }
        val slot = setOf(pick.name)
        val made = Shells.shell(plate, wall, slot, "shell", fit).orThrow()
        checkedProperties(made)
        val outside = Vec3(plate.bounds.max.x, height / 2, depth / 2)
        assertEquals(Containment.INSIDE, made.locate(outside - Vec3.X * (wall / 2), fit))
        assertEquals(Containment.BOUNDARY, made.locate(outside - Vec3.X * wall, fit))
        assertEquals(Containment.OUTSIDE, made.locate(Vec3(end + reach, height / 2, depth / 2), fit))
        val volume = MassProperties.of(plate).volume - MassProperties.of(made).volume
        assertEquals(visits(plate, 10, slot, volume), visits(plate, 1000, slot, volume))
    }

    private fun visits(plate: Body, count: Int, pick: Set<FaceName> = opening(plate), removed: Double = expected()): Int {
        val remote = List(count) { i ->
            val corner = Vec3(width * (i + 2), 0.0, 0.0)
            Solids.box(Vec3(wall, wall, wall), "remote$i", Frame.WORLD.copy(origin = corner)).orThrow()
        }
        val assembly = Body(plate.faces + remote.flatMap { it.faces })
        var seen = 0
        val engine = DrilledPlate(assembly, wall, fit) { face ->
            seen++
            assembly.facesBeside(face)
        }
        val made = assertNotNull(engine.hollow(pick, "shell"))
        assertTrue(remote.all { box -> box.faces.all { f -> f === made.faceCalled(f.name) } })
        assertEquals(removed, MassProperties.of(assembly).volume - MassProperties.of(made).volume, fit.linear)
        return seen
    }

    @Test
    fun lookingForDrillRowsStaysOnTheChosenPlate() {
        val plate = plate()
        val small = visits(plate, 10)
        assertTrue(small > 0)
        assertEquals(small, visits(plate, 1000))
    }
}
