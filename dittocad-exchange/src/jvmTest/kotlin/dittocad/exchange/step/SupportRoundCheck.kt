package dittocad.exchange.step

import dittocad.exchange.fileText
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import java.io.File
import kotlin.math.abs

/** Takes Support Wabeco.STEP or its base plate alone. */
object SupportRoundCheck {
    @JvmStatic
    fun main(args: Array<String>) {
        val file = File(args.single())
        val text = fileText(file.readBytes())
        val uses = StepSplit.of(text, file.nameWithoutExtension)
        val plate = uses.singleOrNull { it.name == "17 - Plaque de base - 24400017" }
        val part = StepImport.read(plate?.step ?: text).single()
        val few = resize(part.body, part.name, 10)
        val many = resize(part.body, part.name, 1_000)
        check(few.first == many.first) { "Booleans for the same resize differ: $few and $many" }
        check(abs(few.second - many.second) <= Tolerance.DEFAULT.linear) { "Volume changes differ: $few and $many" }
    }

    private fun resize(plate: Body, name: String, count: Int): Pair<Long, Double> {
        val boxes = (0 until count).flatMap { i ->
            val corner = Vec3(200.0 + 2.0 * (i % 10), 2.0 * (i / 10), 0.0)
            Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", Frame(corner, Vec3.X, Vec3.Y)).orThrow().faces
        }
        val body = Body(plate.faces + boxes)
        val round = FaceName("$name.face398")
        val edge = Blends.edgesBetween(body, FaceName("$name.face342"), round).single()
        val radius = 0.5
        val before = Booleans.runs
        val made = Blends.filletMade(body, listOf(edge), radius, "round").orThrow()
        val runs = Booleans.runs - before
        val delta = made.properties.volume - body.properties.volume
        println("boxes=$count booleans=$runs change=$delta")
        // The same folded cutter costs four extra Booleans if it is made a second time.
        check(runs in 1L..15L) { "The resize used $runs Booleans" }
        check(made.faces.size == body.faces.size + 1)
        check(boxes.all { made.faceOfName(it.name)?.surface == it.surface }) { "An unrelated wall moved or disappeared" }
        check(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        check(delta < 0.0)
        val wall = checkNotNull(made.faceOfName(round))
        check((wall.surface as Cylinder).radius == radius)
        val end = checkNotNull(made.faceOfName(FaceName("${round.value}#1")))
        check((end.surface as Pipe).radius == radius)
        check(tangencies(made, wall).count { it.surface is Plane } == 2)
        val along = tangencies(made, end)
        check(wall in along && along.any { it.surface is Plane })
        return runs to delta
    }

    private fun tangencies(body: Body, face: Face): List<Face> = face.edges.mapNotNull { edge ->
        val other = body.facesOn(edge).single { it !== face }
        val dot = face.normalAtMiddleOf(edge) dot other.normalAtMiddleOf(edge)
        check(dot > 0.0) { "Fillet folds against ${other.name} at ${edge.midpoint}" }
        other.takeIf { abs(1.0 - dot) <= Tolerance.DEFAULT.angular }
    }
}
