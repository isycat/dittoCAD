package dittocad.exchange.step

import dittocad.exchange.fileText
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.FaceOffsets
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.over
import dittocad.kernel.topology.renamed
import java.io.File
import kotlin.math.abs

/** Takes Support Wabeco.STEP or its base plate alone. */
object SupportFaceMoveCheck {
    private const val DISTANCE = 0.5
    private val fit = Tolerance.DEFAULT

    @JvmStatic
    fun main(args: Array<String>) {
        val file = File(args.single())
        val text = fileText(file.readBytes())
        val uses = StepSplit.of(text, file.nameWithoutExtension)
        val plate = uses.singleOrNull { it.name == "17 - Plaque de base - 24400017" }
        val part = StepImport.read(plate?.step ?: text).single()
        val stock = part.body.renamed { FaceName("F1/" + it.value) }
        val names = (437..439).map { FaceName("F1/${part.name}.face$it") }
        val round = checkNotNull(Rounds.roundOf(stock, names.first(), fit.over(stock)))
        check(round.chain == names.toSet())
        val radius = round.radiusMovedBy(DISTANCE)
        val few = pulled(stock, names, radius, 10)
        val many = pulled(stock, names, radius, 1_000)
        check(few.first == many.first) { "Booleans differ for the same chain: $few, $many" }
        check(abs(few.second - many.second) <= fit.linear) { "Volume changes differ: $few, $many" }
        offset(stock, names, round.radius - DISTANCE)
    }

    private fun pulled(plate: Body, names: List<FaceName>, radius: Double, count: Int): Pair<Long, Double> {
        val boxes = (0 until count).flatMap { i ->
            val corner = Vec3(200.0 + 2.0 * (i % 10), 2.0 * (i / 10), 0.0)
            Solids.box(Vec3(1.0, 1.0, 1.0), "box$i", Frame(corner, Vec3.X, Vec3.Y)).orThrow().faces
        }
        val stock = Body(plate.faces + boxes)
        val before = Booleans.runs
        val made = Shells.moveFace(stock, names.first(), DISTANCE).orThrow()
        val runs = Booleans.runs - before
        val delta = made.properties.volume - stock.properties.volume
        println("pull boxes=$count booleans=$runs change=$delta faces=${made.faces.size - boxes.size} radius=$radius")
        check(runs <= 1L) { "A chain made in place needed $runs Booleans" }
        check(made.faces.size == stock.faces.size && delta > 0.0)
        check(stock.faces.filterNot { it.name in names }.all { made.faceOfName(it.name)?.surface == it.surface })
        check(BodyCheck.findingsSince(made, listOf(stock), fit).isEmpty())
        check(made.faceOfName(names[1])?.surface is Pipe)
        for (name in names) {
            val round = checkNotNull(Rounds.roundOf(made, name, fit.over(made)))
            check(abs(round.radius - radius) <= fit.linear)
            val face = checkNotNull(made.faceOfName(name))
            val needed = round.sides.first + round.sides.second + names
            val joined = face.edges.filter { edge -> made.facesOn(edge).any { it !== face && it.name in needed } }
            check(joined.size >= 3)
            for (edge in joined) {
                val (a, b) = made.facesOn(edge)
                check(a.normalAt(edge.midpoint).distanceTo(b.normalAt(edge.midpoint)) <= fit.angular)
            }
        }
        return runs to delta
    }

    private fun offset(stock: Body, names: List<FaceName>, radius: Double) {
        val made = FaceOffsets.offset(stock, names.first(), DISTANCE).orThrow()
        val face = checkNotNull(made.faceOfName(names.first()))
        check(abs((face.surface as Cylinder).radius - radius) <= fit.linear)
        check(names.drop(1).all { made.faceOfName(it)?.surface == stock.faceOfName(it)?.surface })
        check(made.faces.size == stock.faces.size + 6)
        check(BodyCheck.findingsSince(made, listOf(stock), fit).isEmpty())
        println("offset faces=${made.faces.size} change=${made.properties.volume - stock.properties.volume}")
    }
}
