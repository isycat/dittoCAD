package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.scaled
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Bodies grown or shrunk about a point, the same every way: every length times the factor, every face kept by name. */
class ScaledBodyTest {
    private val about = Vec3(5.0, -2.0, 3.0)

    @Test
    fun aBoxWithAHoleGrowsTwiceAboutAPointAndKeepsItsFaces() {
        val plate = Booleans.subtract(box(40.0, 30.0, 10.0), cylinder(5.0, 10.0, Frame(Vec3(20.0, 15.0, 0.0), Vec3.X, Vec3.Y))).orThrow()
        val before = checkedProperties(plate)
        val grown = assertNotNull(plate.scaled(2.0, about))
        val after = checkedProperties(grown)
        assertNear(before.volume * 8, after.volume, 1e-9, "volume")
        assertNear(about + (before.centroid - about) * 2.0, after.centroid, 1e-6, "centroid")
        assertEquals(plate.faces.map { it.name }, grown.faces.map { it.name })
    }

    @Test
    fun aBallShrinksToAQuarterOfItsSize() {
        val ball = Solids.revolve(
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, -8.0),
                    listOf(Segment.ArcTo(Vec2(0.0, 8.0), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(0.0, -8.0))),
                ),
            ),
            Frame.WORLD,
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "ball",
        ).orThrow()
        val shrunk = assertNotNull(ball.scaled(0.25, Vec3.ZERO))
        assertNear(4.0 / 3 * PI * 8.0, checkedProperties(shrunk).volume, 1e-6, "a ball of radius 2")
    }

    /** Two round bars crossing, square to each other: their seams traced where the cylinders meet. */
    private val crossed = Booleans.union(
        cylinder(10.0, 60.0, Frame(Vec3(0.0, 0.0, -30.0), Vec3.X, Vec3.Y), "upright"),
        cylinder(6.0, 60.0, Frame(Vec3(-30.0, 0.0, 0.0), Vec3.Y, Vec3.Z), "across"),
    ).orThrow()
    private val seams = crossed.edges.filter { it.curve !is Circle }

    /** A block with one top corner's edges rounded by 3, then two of them again by 5: set back round the first. */
    private val unequal = box(40.0, 30.0, 20.0).let { block ->
        val corner = block.edges.filter { it.distanceTo(Vec3(40.0, 30.0, 20.0)) < 1e-9 }
        val once = Blends.fillet(block, corner.take(1), 3.0, "f").orThrow()
        Blends.fillet(
            once,
            once.edges.filter { edge ->
                listOf(Vec3(40.0, 30.0, 10.0), Vec3(20.0, 30.0, 20.0)).any {
                    edge.distanceTo(it) <
                        1e-6
                }
            },
            5.0,
            "g",
        )
            .orThrow()
    }

    /** A block's top corner's three edges filleted from 2 to 4 along each, meeting in a set-back patch. */
    private val varying = box(40.0, 30.0, 20.0).let { block ->
        val pair = { a: String, b: String -> Blends.edgesBetween(block, FaceName(a), FaceName(b)) }
        Blends.filletVarying(
            block,
            pair("box.top", "box.side0") + pair("box.top", "box.side1") + pair("box.side0", "box.side1"),
            2.0,
            4.0,
            "v",
        )
            .orThrow()
    }

    /** A block's uprights at one end rounded by 8, then one arc of its top rim filleted alone, running out along the lines either side. */
    private val runOut = box(40.0, 30.0, 20.0).let { sharp ->
        val uprights = sharp.edges.filter { it.curve is Line && abs(it.startVertex.position.z - it.endVertex.position.z) > 1e-6 }
        val rounded = Blends.fillet(sharp, uprights.filter { it.midpoint.x > 20.0 }, 8.0, "u").orThrow()
        val arc = rounded.edges.first { it.curve is Circle && abs(it.midpoint.z - 20.0) < 1e-6 }
        Blends.fillet(rounded, listOf(arc), 2.0, "f").orThrow()
    }

    /**
     * Report 432: a body whose faces were traced where surfaces meet, or rolled by a blend, grows and shrinks as any
     * other: traced seams, a fillet and a chamfer along them, blends set back round each other at a corner, a corner of
     * varying fillets and a fillet running out along the edges it runs on into. Each is sound grown twice and shrunk to
     * a third, its volume the cube of the factor times its own and its faces named as they were.
     */
    @Test
    fun bodiesWithTracedAndBlendedFacesGrowAndShrink() {
        val bodies = mapOf(
            "crossed bars" to crossed,
            "their seams filleted" to Blends.fillet(crossed, seams, 1.5, "f").orThrow(),
            "their seams chamfered" to Blends.chamfer(crossed, seams.take(1), 1.5, "c").orThrow(),
            "unequal fillets at a corner" to unequal,
            "varying fillets at a corner" to varying,
            "a fillet running out" to runOut,
        )
        val kinds = bodies.values.flatMap { body ->
            body.faces.flatMap { listOfNotNull(it.surface, (it.surface as? Pipe)?.spine) } + body.edges.map { it.curve }
        }.mapNotNull { it::class.simpleName }.toSet()
        assertEquals(emptySet(), KINDS - kinds, "kinds of surface and curve the bodies are meant to hold")
        bodies.forEach { (name, body) ->
            val volume = checkedProperties(body).volume
            listOf(2.0, 1.0 / 3).forEach { factor ->
                val scaled = assertNotNull(body.scaled(factor, about), "$name scaled by $factor")
                assertNear(volume * factor * factor * factor, checkedProperties(scaled).volume, 1e-6, "$name scaled by $factor")
                assertEquals(body.faces.map { it.name }, scaled.faces.map { it.name }, "$name's faces")
                assertTrue(
                    scaled.vertices.zip(body.vertices).all { (s, b) ->
                        s.position.distanceTo(about + (b.position - about) * factor) <
                            1e-9
                    },
                )
            }
        }
    }

    private companion object {
        val KINDS =
            setOf("IntersectionCurve", "Pipe", "ContactCurve", "Ruled", "NormalFoot", "TouchingBranch", "SetbackPatch", "EasedSpine")
    }
}
