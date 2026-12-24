package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.filletRunOf
import dittocad.model.evaluation.withHeldBlendsOff
import dittocad.model.evaluation.withRunSized
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One Fillet element that holds several of a file's fillets, as one of a chain round a corner does, or one of a document
 * saved when a file's fillets of one size were one element: sizing one of them sizes the run it lies in end to end alone, which is a
 * Fillet element of its own from then on, the others staying where they were at their size.
 */
class FilletRunTest {
    private val sides = (0..3).map { FaceReference("F1.side$it") }
    private val top = FaceReference("F1.top")
    private val evaluator = Evaluator()

    private fun evaluated(part: Part): Evaluation =
        evaluator.evaluate(part).also { assertTrue(it.problems.isEmpty(), "${it.problems.map { problem -> problem.said }}") }

    private fun body(part: Part): Body = evaluated(part).solids.values.single()

    /** The part a STEP file of a 40 by 30 by 20 block with [edges] rounded at 3 opens as, its fillets one element ([inOne]). */
    private fun opened(edges: List<EdgeReference>): Part {
        val block = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
        val made = body(Part().adding("block", block).first.adding("round", BlendFeature(edges, "3 mm")).first)
        val step = StepExport.write("block", listOf(StepSolid("block", made)), "")
        return StepDocuments.read(step, "block.step", asDocument = false).document.parts.single().inOne()
    }

    /** This part with every fillet its file made held by one element, as an older document has them. */
    private fun Part.inOne(): Part {
        val edges = fillets().flatMap { (it.definition as BlendFeature).edges }.map { it.copy(near = null) }.distinct()
        val one = fillets().first()
        return copy(features = features.filter { it.definition !is BlendFeature || it.id == one.id })
            .updating(one.id) { it.copy(definition = (it.definition as BlendFeature).copy(edges = edges)) }
    }

    private fun Part.fillets(): List<Feature> = features.filter { it.definition is BlendFeature }

    private fun radius(face: Face): Double = (face.surface as Cylinder).radius

    private fun upright(body: Body): List<Face> =
        body.faces.filter { face -> (face.surface as? Cylinder)?.let { abs(it.frame.z.z) > 0.5 } == true }

    /** The Fillet element whose size [face] has: the one holding it as the file made it, or the one that made it. */
    private fun owner(evaluation: Evaluation, face: FaceName): FeatureId? =
        evaluation.heldBlends[face] ?: evaluation.outcomes.keys.firstOrNull { face.value.startsWith("${it.value}[") }

    private fun owners(part: Part): Set<FeatureId?> = evaluated(part).let { evaluation ->
        evaluation.solids.values.single().faces.filter { it.surface is Cylinder }.mapTo(HashSet()) { owner(evaluation, it.name) }
    }

    /** [part] with the run of [face] made [size]. */
    private fun sized(part: Part, face: FaceName, size: String): Part {
        val before = evaluated(part)
        val run = assertNotNull(before.filletRunOf(before.solids.values.single().faces.single { it.name == face }), "$face runs on alone")
        return part.withRunSized(run, size).first
    }

    @Test
    fun oneOfSeveralFilletsOfAFileIsSizedAlone() {
        val part = opened(listOf(EdgeReference(sides[0], sides[1]), EdgeReference(sides[2], sides[3])))
        assertEquals(1, part.fillets().size, "the file's two fillets are one element")
        val before = body(part)
        val picked = upright(before).first()

        val after = sized(part, picked.name, "5 mm")

        assertEquals(2, after.fillets().size, "the run is an element of its own")
        val body = body(after)
        assertEquals(listOf(3.0, 5.0), upright(body).map(::radius).sorted())
        assertEquals(corner(5.0) + corner(3.0), 40.0 * 30.0 * 20.0 - body.properties.volume, 1e-6)
        assertEquals(2, owners(after).size, "each element has its own fillet")
    }

    @Test
    fun aFilletMeetingOthersAtBallsIsSizedWithoutThem() {
        val part = opened(listOf(EdgeReference(sides[0], sides[1]), EdgeReference(sides[0], top), EdgeReference(sides[1], top)))
        val before = body(part)
        val picked = upright(before).single()

        val after = sized(part, picked.name, "4 mm")

        val body = body(after)
        assertEquals(listOf(4.0), upright(body).map(::radius))
        val others = body.faces.filter { it.surface is Cylinder }.map(::radius).filter { abs(it - 4.0) > 1e-9 }
        assertEquals(listOf(3.0, 3.0), others, "the top's fillets keep their size")
        assertEquals(2, owners(after).size, "the run has an element of its own")
    }

    @Test
    fun filletsMeetingInAMitreAreSizedAsOneRun() {
        val part = opened(listOf(EdgeReference(sides[0], top), EdgeReference(sides[1], top), EdgeReference(sides[2], sides[3])))
        val picked = body(part).faces.first { face -> (face.surface as? Cylinder)?.let { abs(it.frame.z.z) < 0.5 } == true }

        val after = body(sized(part, picked.name, "4 mm"))

        assertEquals(listOf(3.0), upright(after).map(::radius), "the fillet away from them keeps its size")
        assertEquals(listOf(3.0, 4.0, 4.0), after.faces.filter { it.surface is Cylinder }.map(::radius).sorted())
    }

    @Test
    fun theElementThatKeptTheRestIsSizedWithoutTheRun() {
        val part = opened(listOf(EdgeReference(sides[0], sides[1]), EdgeReference(sides[0], top), EdgeReference(sides[1], top)))
        val split = sized(part, upright(body(part)).single().name, "4 mm")
        val rest = split.fillets().first()
        val after = body(split.updating(rest.id) { it.copy(definition = (it.definition as BlendFeature).copy(size = "2 mm")) })
        assertEquals(listOf(4.0), upright(after).map(::radius))
        assertEquals(listOf(2.0, 2.0, 4.0), after.faces.filter { it.surface is Cylinder }.map(::radius).sorted())
    }

    @Test
    fun anElementOfARunTakenAwayLeavesTheOthers() {
        val part = opened(listOf(EdgeReference(sides[0], sides[1]), EdgeReference(sides[0], top), EdgeReference(sides[1], top)))
        val split = sized(part, upright(body(part)).single().name, "4 mm")
        val run = split.fillets().last()
        val (off, problem) = split.withHeldBlendsOff(setOf(run.id), evaluator)
        assertNull(problem)
        val after = body(off.copy(features = off.features.filter { it.id != run.id }))
        assertEquals(listOf(3.0, 3.0), after.faces.filter { it.surface is Cylinder }.map(::radius))
    }

    @Test
    fun aRunSizedAgainIsTheSameElement() {
        val part = opened(listOf(EdgeReference(sides[0], sides[1]), EdgeReference(sides[2], sides[3])))
        val once = sized(part, upright(body(part)).first().name, "5 mm")
        val evaluation = evaluated(once)
        val face = upright(evaluation.solids.values.single()).single { abs(radius(it) - 5.0) < 1e-9 }
        assertNull(evaluation.filletRunOf(face), "its element has nothing else")
    }

    @Test
    fun twoRunsSizedTogetherAreEachTheirOwnElement() {
        val part = opened(listOf(EdgeReference(sides[0], sides[1]), EdgeReference(sides[1], sides[2]), EdgeReference(sides[2], sides[3])))
        val evaluation = evaluated(part)
        val runs = upright(evaluation.solids.values.single()).take(2).map { assertNotNull(evaluation.filletRunOf(it)) }
        val after = runs.fold(part) { next, run -> next.withRunSized(run, "5 mm").first }
        assertEquals(3, after.fillets().size)
        assertEquals(listOf(3.0, 5.0, 5.0), upright(body(after)).map(::radius).sorted())
    }

    @Test
    fun aBallsRunsAreAllThatMeetAtIt() {
        val part = opened(
            listOf(
                EdgeReference(sides[0], sides[1]),
                EdgeReference(sides[0], top),
                EdgeReference(sides[1], top),
                EdgeReference(sides[2], sides[3]),
            ),
        )
        val evaluation = evaluated(part)
        val ball = evaluation.solids.values.single().faces.single { it.surface is Sphere }
        val after = body(part.withRunSized(assertNotNull(evaluation.filletRunOf(ball)), "4 mm").first)
        assertEquals(listOf(3.0, 4.0, 4.0, 4.0), after.faces.filter { it.surface is Cylinder }.map(::radius).sorted())
        assertEquals(4.0, (after.faces.single { it.surface is Sphere }.surface as Sphere).radius, 1e-9)
    }

    @Test
    fun aRunSizedToNothingIsSharpAndTheOthersStay() {
        val part = opened(listOf(EdgeReference(sides[0], sides[1]), EdgeReference(sides[2], sides[3])))
        val after = body(sized(part, upright(body(part)).first().name, "0 mm"))
        assertEquals(listOf(3.0), upright(after).map(::radius))
        assertEquals(corner(3.0), 40.0 * 30.0 * 20.0 - after.properties.volume, 1e-6)
    }

    /**
     * A block's top edge parted by a notch, each half meeting the upright edge at its end at a ball: two chains of one size,
     * both between the top and the front, each an element of its own. One's upright fillet sized leaves the other its chain.
     */
    @Test
    fun twoElementsBetweenTheSameTwoFacesKeepTheirOwnChains() {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block", Frame.WORLD).orThrow()
        val notch = Solids.box(Vec3(10.0, 5.0, 5.0), "notch", Frame(Vec3(15.0, 0.0, 15.0), Vec3.X, Vec3.Y)).orThrow()
        val notched = Booleans.subtract(block, notch).orThrow()
        val ends = listOf(0.0, 40.0)
        val rounded = notched.edges.filter { edge ->
            val at = edge.midpoint
            val upright = ends.any { at.distanceTo(Vec3(it, 0.0, 10.0)) < 1e-9 }
            upright || (abs(at.y) < 1e-9 && abs(at.z - 20.0) < 1e-9) || ends.any { at.distanceTo(Vec3(it, 15.0, 20.0)) < 1e-9 }
        }
        assertEquals(6, rounded.size)
        val made = Blends.fillet(notched, rounded, 2.0, "round").orThrow()
        val step = StepExport.write("block", listOf(StepSolid("block", made)), "")
        val part = StepDocuments.read(step, "block.step", asDocument = false).document.parts.single().inOne()
        val one = part.fillets().single()
        val opened = body(part)
        val beside = { x: Double ->
            opened.faces.single { face ->
                face.surface is Plane &&
                    abs(face.bounds.minX - x) + abs(face.bounds.maxX - x) < 1e-6
            }
        }
        val chains = ends.map { x -> beside(x).name.value }.map { side ->
            val blend = one.definition as BlendFeature
            val shared = blend.edges.filter { edge ->
                ends.none { x ->
                    beside(x).name.value.let {
                        it == edge.first.value ||
                            it == edge.second.value
                    }
                }
            }
            blend.copy(edges = shared + blend.edges.filter { it.first.value == side || it.second.value == side })
        }
        val apart = part.updating(one.id) { it.copy(definition = chains.first()) }.adding("other", chains.last()).first
        upright(opened).forEach { picked ->
            val after = body(sized(apart, picked.name, "3 mm"))
            assertEquals(listOf(2.0, 3.0), upright(after).map(::radius).sorted())
            assertEquals(5, after.faces.count { (it.surface as? Cylinder)?.radius == 2.0 }, "every other fillet stays")
        }
    }

    /** What a fillet of [radius] along the whole 20 mm of an upright edge takes off a block. */
    private fun corner(radius: Double): Double = radius * radius * (1.0 - PI / 4.0) * 20.0
}
