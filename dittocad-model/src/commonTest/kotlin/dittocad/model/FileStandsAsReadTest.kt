package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An opened file's solid is the file's, exactly: its fillets are rows as it is read, and a row makes nothing the file
 * does not have. A block notched across its top front edge has its top and front faces meet along two edges, one each
 * side of the notch; the file rounds only one. The row that holds that round leaves the other edge sharp, as the file
 * does (the RC buggy's parts were drawn up to 0.42 mm from where the file puts them).
 */
class FileStandsAsReadTest {
    private val file: Body = run {
        val block = Solids.box(Vec3(40.0, 30.0, 20.0), "block", Frame.WORLD).orThrow()
        val notch = Solids.box(Vec3(10.0, 10.0, 15.0), "notch", Frame.WORLD.copy(origin = Vec3(15.0, -5.0, 10.0))).orThrow()
        val notched = Booleans.subtract(block, notch).orThrow()
        Blends.fillet(notched, listOf(frontTop(notched).minBy { it.midpoint.x }), 3.0, "round").orThrow()
    }

    /** The edges along the top front, where the front (y = 0) meets the top (z = 20). */
    private fun frontTop(body: Body) = body.edges.filter { edge ->
        edge.curve is Line && abs(edge.midpoint.y) < 1e-9 && abs(edge.midpoint.z - 20.0) < 1e-9
    }

    @Test
    fun aFilesRoundIsARowThatMakesNothingTheFileDoesNotHave() {
        val step = StepExport.write("block", listOf(StepSolid("block", file)), "")
        val part = StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
        assertTrue(part.features.any { it.definition is BlendFeature }, "the file's round is a row")
        val opened = Evaluator().evaluate(part)
        assertEquals(emptyList(), opened.problems.map { it.said.toString() })
        val body = opened.bodies.values.single()
        assertEquals(1, frontTop(body).size, "the edge the file leaves sharp stays sharp")
        assertEquals(1, body.faces.count { it.surface is Cylinder }, "one round, the file's")
        assertTrue(
            abs(body.properties.volume - file.properties.volume) < 1e-6,
            "volume ${body.properties.volume}, the file's ${file.properties.volume}",
        )
        assertTrue(
            body.bounds.min.distanceTo(file.bounds.min) < 1e-6 && body.bounds.max.distanceTo(file.bounds.max) < 1e-6,
            "where the file puts it",
        )
    }

    /**
     * Two faces a file rounds in two places at two sizes, a row for each size, each row names the same two faces: each
     * holds its own round, and the file's solid stands as the file has it (the RC buggy's fuel tank, Fillets 63 and 64).
     */
    @Test
    fun twoRoundsBetweenTheSameFacesAreEachTheirOwnRows() {
        val once = file
        val twice = Blends.fillet(once, frontTop(once), 2.0, "round 2").orThrow()
        val step = StepExport.write("block", listOf(StepSolid("block", twice)), "")
        val part = StepDocuments.read(step, "block.step", asDocument = false).document.parts.single()
        assertEquals(2, part.features.count { it.definition is BlendFeature }, "a row for each size")
        val opened = Evaluator().evaluate(part)
        assertEquals(emptyList(), opened.problems.map { it.said.toString() })
        val body = opened.bodies.values.single()
        assertEquals(2, body.faces.count { it.surface is Cylinder }, "the file's two rounds")
        assertTrue(
            abs(body.properties.volume - twice.properties.volume) < 1e-6,
            "volume ${body.properties.volume}, the file's ${twice.properties.volume}",
        )
        // Resizing one row remakes its own round alone.
        val small = part.features.first { (it.definition as? BlendFeature)?.size == "2 mm" }
        val resized = Evaluator().evaluate(
            part.updating(small.id) {
                it.copy(definition = (it.definition as BlendFeature).copy(size = "2.5 mm"))
            },
        )
        assertEquals(emptyList(), resized.problems.map { it.said.toString() })
        val radii = resized.bodies.values.single().faces.mapNotNull { (it.surface as? Cylinder)?.radius }.sorted()
        assertEquals(2, radii.size, "$radii")
        assertTrue(abs(radii[0] - 2.5) < 1e-6 && abs(radii[1] - 3.0) < 1e-6, "$radii")
    }
}
