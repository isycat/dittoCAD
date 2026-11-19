package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val BOTTOM = 10.0
private const val TOP = 6.0
private const val HEIGHT = 8.0
private const val FILLET = 1.0
private const val SLOPE = (TOP - BOTTOM) / HEIGHT
private val HALF_TURN = listOf(0.0, 0.0, 0.0, 0.5, 0.5, 1.0, 1.0, 1.0)
private val ARC = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)

/** How far in the flat face is moved. */
private const val IN = 1.5

/** The most the fillet is asked to move the flat face in, a quarter above what it takes. */
private const val MOVE_ASKS = 63_000L

/** How far out the cone is moved. */
private const val OUT = 0.5

/**
 * A corner where two faces meet smoothly and a third crosses them lies on the line the two touch along. A file's
 * fillet is a B-spline that ends at its rims: past a rim its slope is carried on along the face beside it, so the two
 * lie on each other all the way out, and steps towards where three faces meet stop anywhere out there. The line was
 * sought as a curve the two surfaces cross in, through a box the size of the solid, for each move tried: the press-pull
 * handle was kept busy for minutes and the move refused. The line is the edge the file drew between the two.
 */
class TouchingCornerTest {
    private val long = sqrt(1.0 + SLOPE * SLOPE)

    /** The circle the fillet's centre runs on: its radius, and its height. */
    private val centre = Vec2(BOTTOM + SLOPE * (HEIGHT - FILLET) - FILLET * long, HEIGHT - FILLET)

    /** Where the fillet runs into the cone: the circle's radius, and its height. */
    private val onCone = Vec2(centre.x + FILLET / long, centre.y - FILLET * SLOPE / long)

    /**
     * Half a cone's frustum, its top rim rounded, the fillet a rational B-spline as a file brings one: a quarter-circle's
     * like across the rim and half a turn round it, where the kernel's own fillet is a torus.
     */
    private fun roundedHalfFrustum(): Body {
        val half = halfFrustum(BOTTOM, TOP)
        val rim = Blends.edgesBetween(half, half.faces.first { it.surface is Cone }.name, top(half).name)
        val rounded = Blends.fillet(half, rim, FILLET, "fillet").orThrow()
        val fillet = rounded.faces.single { it.surface is Torus }
        val across = listOf(onCone to 1.0, Vec2(TOP, HEIGHT) to cos((PI / 2 - atan(-SLOPE)) / 2), Vec2(centre.x, HEIGHT) to 1.0)
        val round = listOf(
            Vec2(1.0, 0.0) to 1.0,
            Vec2(1.0, 1.0) to sqrt(0.5),
            Vec2(0.0, 1.0) to 1.0,
            Vec2(-1.0, 1.0) to sqrt(0.5),
            Vec2(-1.0, 0.0) to 1.0,
        )
        val surface = BSplineSurface(
            2,
            2,
            HALF_TURN,
            ARC,
            round.map { (turned, _) -> across.map { (at, _) -> Vec3(turned.x * at.x, turned.y * at.x, at.y) } },
            round.map { (_, about) -> across.map { (_, over) -> about * over } },
        )
        return Body(rounded.faces.map { if (it === fillet) Face(surface, true, it.loops, it.name) else it })
    }

    /** Half a cone's frustum of [bottom] and [top] radii, cut along y = 0. */
    private fun halfFrustum(bottom: Double, top: Double): Body {
        val path = listOf(Vec2(bottom, 0.0), Vec2(top, HEIGHT), Vec2(0.0, HEIGHT), Vec2(0.0, 0.0)).map(Segment::LineTo)
        val whole = Solids.revolve(
            Profile(ProfileLoop.Path(Vec2(0.0, 0.0), path)),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            2 * PI,
            "f",
        ).orThrow()
        return Booleans.subtract(whole, box(40.0, 20.0, 20.0, Vec3(-20.0, -20.0, -5.0), "cut")).orThrow()
    }

    /** The flat face of [body] that faces along [out]. */
    private fun facing(body: Body, out: Vec3): Face = body.faces.first { face ->
        face.surface is Plane && (face.normalAt(face.edges.first().startVertex.position) dot out) > 0.5
    }

    private fun top(body: Body): Face = facing(body, Vec3.Z)

    private fun flat(body: Body): Face = facing(body, -Vec3.Y)

    private fun fillet(body: Body) = body.faces.map { it.surface }.filterIsInstance<BSplineSurface>().single()

    /** The flat face moved in: its corners on the rims of the fillet lie on those circles, [IN] from where the face was. */
    @Test
    fun aFaceAcrossAFilesFilletBesideAConeMovesItsCornersAlongTheFilletsRims() {
        val body = roundedHalfFrustum()
        checkedProperties(body)
        val before = fillet(body).evaluations
        val made = Shells.moveFace(body, flat(body).name, -IN)
        val asked = fillet(body).evaluations - before
        val moved = made.orThrow()
        val corners = listOf(onCone, Vec2(centre.x, HEIGHT)).flatMap { rim ->
            listOf(-1.0, 1.0).map { Vec3(it * sqrt(rim.x * rim.x - IN * IN), IN, rim.y) }
        }
        corners.forEach { corner ->
            val nearest = moved.vertices.minOf { it.position.distanceTo(corner) }
            assertTrue(nearest <= 1e-9, "a corner at $corner, the nearest $nearest mm off")
        }
        checkedProperties(moved)
        assertTrue(asked <= MOVE_ASKS, "the move asked $asked evaluations of the fillet")
    }

    /**
     * The cone moved out beside the file's fillet takes the fillet off, moves and lays it again at its radius: the body
     * is the half frustum that much wider with its rim rounded by the kernel's own fillet.
     */
    @Test
    fun aFaceMovedOffAFilesFilletTakesTheFilletWithIt() {
        val body = roundedHalfFrustum()
        val moved = Shells.moveFace(body, body.faces.single { it.surface is Cone }.name, OUT).orThrow()
        val wider = OUT * long
        val built = halfFrustum(BOTTOM + wider, TOP + wider)
        val rim = Blends.edgesBetween(built, built.faces.first { it.surface is Cone }.name, top(built).name)
        val afresh = Blends.fillet(built, rim, FILLET, "fillet").orThrow()
        assertNear(checkedProperties(afresh).volume, checkedProperties(moved).volume, 1e-9, "beside the body built so:")
    }
}
