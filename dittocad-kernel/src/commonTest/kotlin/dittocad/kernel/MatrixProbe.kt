package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

/**
 * A sweep of sizes over the blends and shells of shapes that have no closed form here: an L, a drilled block, and
 * the prisms of [MatrixSweep] under blends it does not hold, a rim alone, every edge, and a rim blended by more than
 * its uprights' radius. Each body must build and pass its check; a shell opened through a face is held against a
 * second route where that applies. Its size is its count of cases, [tried]; nothing in it is timed.
 */
class MatrixProbe(private val shape: String, private val body: Body, private val open: List<String>) {
    /** One case refused with [cause], or built wrong: failing its check, or with a volume the second route does not give. */
    data class Finding(val family: String, val case: String, val wrong: Boolean, val cause: String)

    val findings = ArrayList<Finding>()

    var tried = 0
        private set
    var compared = 0
        private set

    private fun cause(message: String): String =
        message.replace(Regex("""[a-z]\[[^ ]*"""), "<face>").replace(Regex("""\b(p|hole)\.[a-z0-9.]+"""), "<face>")
            .replace(Regex("""-?\d+(\.\d+)?(E-?\d+)?( mm)?"""), "N").take(CAUSE_LENGTH)

    private fun held(family: String, case: String, made: Outcome<Body>, expected: () -> Double? = { null }): Body? {
        tried++
        val built = (made as? Outcome.Done)?.value
        val volume = built?.let { runCatching { checkedProperties(it).volume } }
        when {
            built == null -> findings += Finding(family, case, false, cause((made as Outcome.Failed).failure.message))
            volume?.isFailure == true ->
                findings += Finding(family, case, true, "the body fails its check: ${cause(volume.exceptionOrNull()?.message.orEmpty())}")
            else -> expected()?.let { other ->
                compared++
                val got = volume!!.getOrThrow()
                if (abs(got - other) > MatrixSweep.CLOSE * maxOf(1.0, abs(other))) {
                    findings += Finding(family, case, true, "volume $got, by the second route $other")
                }
            }
        }
        return built.takeIf { volume?.isSuccess == true }
    }

    /**
     * A shell opened through [face] by another route: the face pulled out, the longer body moved in whole, and that
     * taken from the body. Null where that route is refused, where the body goes on past the face's plane, as an L's
     * arm past its step: the longer body is then another shape, and where the face takes the rounds that run into it
     * out with it: the longer body's hollow then runs straight through the opening, where a shell's is carried up to
     * it by the outline of its own end.
     */
    private fun secondRoute(made: Body, walls: Double, face: FaceName): Double? = runCatching {
        val opened = made.faceNamed(face)!!
        val at = opened.edges.first().startVertex.position
        val out = opened.normalAt(at)
        check(made.vertices.all { ((it.position - at) dot out) <= ON_PLANE })
        val longer = Shells.moveFace(made, face, 3 * walls).orThrow()
        check(longer.faces.zip(made.faces).count { (now, was) -> now.surface != was.surface } == 1)
        checkedProperties(Booleans.subtract(made, Shells.offset(longer, -walls).orThrow()).orThrow()).volume
    }.getOrNull()

    private fun shells(family: String, case: String, made: Body, walls: List<Double>) = walls.forEach { t ->
        held("$family, shell closed", "$case t=$t", Shells.shell(made, t, emptySet(), "s"))
        open.forEach { face ->
            val through = FaceName(face)
            val kind = if (face.endsWith("top")) "open top" else "open side"
            held("$family, shell $kind", "$case t=$t", Shells.shell(made, t, setOf(through), "s")) { secondRoute(made, t, through) }
        }
    }

    /** Sweeps [sizes]: for each, the shape's uprights, rim and every edge blended by it, and each body's shells under [walls]. */
    fun run(sizes: List<Double>, walls: List<Double>) {
        val uprights = body.edges.filter { it.curve is Line && it.startVertex.position.z != it.endVertex.position.z }
        sizes.forEach { r ->
            val at = "$shape $r"
            val column = held("uprights", at, Blends.fillet(body, uprights, r, "u"))
            if (column != null) {
                shells("uprights", at, column, walls)
                listOf(r / 2, r, r * LARGER).forEach { rim -> rimmed(column, r, rim, walls) }
            }
            held("rim alone, fillet", at, Blends.fillet(body, top(body), r, "r"))?.let { shells("rim alone, fillet", at, it, walls) }
            held("rim alone, chamfer", at, Blends.chamfer(body, top(body), r, "c"))?.let { shells("rim alone, chamfer", at, it, walls) }
            held("every edge, fillet", at, Blends.fillet(body, body.edges, r, "f"))?.let { shells("every edge, fillet", at, it, walls) }
            held("every edge, chamfer", at, Blends.chamfer(body, body.edges, r, "c"))?.let { shells("every edge, chamfer", at, it, walls) }
        }
    }

    private fun top(made: Body) = made.faceNamed(FaceName("p.top"))!!.edges

    /** [column], its uprights filleted [r], with its rim blended by [rim], a fillet and a chamfer, and each one's shells. */
    private fun rimmed(column: Body, r: Double, rim: Double, walls: List<Double>) {
        val family = if (rim > r) "rim larger than its uprights" else "rim round uprights"
        val at = "$shape $r rim $rim"
        held("$family, fillet", at, Blends.fillet(column, top(column), rim, "r"))?.let { shells("$family, fillet", at, it, walls) }
        held("$family, chamfer", at, Blends.chamfer(column, top(column), rim, "c"))?.let { shells("$family, chamfer", at, it, walls) }
    }

    /** The findings as a table: by family and cause, how many were refused and how many came out wrong, with one case of each. */
    fun table(): List<String> = findings.groupBy { Triple(it.family, it.wrong, it.cause) }.entries
        .sortedByDescending { it.value.size }
        .map { (key, cases) ->
            "${if (key.second) "WRONG" else "refused"} ${cases.size} | ${key.first} | ${key.third} | e.g. ${cases.first().case}"
        }

    companion object {
        private const val CAUSE_LENGTH = 240
        private const val ON_PLANE = 1e-9

        /** A rim blended by this much of its uprights' radius is larger than they are. */
        private const val LARGER = 1.5

        private fun prism(points: List<Vec2>) = Solids.extrude(Profile.polygon(points), Frame.WORLD, MatrixSweep.HEIGHT, "p").orThrow()

        /** The shapes probed, each with the faces its shells are opened through. */
        fun shapes(): Map<String, Pair<Body, List<String>>> = MatrixSweep.SHAPES.mapValues { (_, points) ->
            prism(points) to listOf("p.top", "p.side1")
        } + mapOf(
            "L" to (
                prism(listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 15.0), Vec2(20.0, 15.0), Vec2(20.0, 30.0), Vec2(0.0, 30.0))) to
                    listOf("p.top", "p.side2")
                ),
            "drilled" to (
                Booleans.subtract(
                    box(40.0, 30.0, 20.0, name = "p"),
                    cylinder(5.0, 30.0, Frame(Vec3(20.0, 15.0, -5.0), Vec3.X, Vec3.Y), "hole"),
                ).orThrow() to listOf("p.top", "p.side0")
                ),
        )
    }
}
