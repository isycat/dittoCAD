package dittocad.exchange.step

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A solid read from a file whose edges stray from their faces as far as the file allows, written again: the file it is
 * written to states an accuracy that holds those edges, as the file it came from did, so a reader takes it as it is and
 * not as broken (cut bench cup, written again: 201 edges and vertices read as off their faces and curves).
 */
class LooseFitExportTest {
    private val exact: Body = Booleans.union(
        Solids.cylinder(MAIN_RADIUS, TALL, "main").orThrow(),
        Solids.cylinder(BRANCH_RADIUS, 2 * MAIN_RADIUS, "branch", Frame(Vec3(0.0, 0.0, TALL / 2), Vec3.Y, Vec3.Z)).orThrow(),
    ).orThrow()

    /** [exact] with each edge where the cylinders meet a chain of chords through points of it, as a writer fits it. */
    private val loose: Body = run {
        val joints = exact.edges.filter { edge -> exact.faces.filter { edge in it.edges }.count { it.surface is Cylinder } == 2 }
        val chords = joints.associateWith { joint ->
            val points = (0..PIECES).map { joint.curve.point(joint.start + (joint.end - joint.start) * it / PIECES) }
            Edge(
                BSplineCurve(
                    1,
                    listOf(0.0) + (0..PIECES).map {
                        it.toDouble() / PIECES
                    } + 1.0,
                    points,
                ),
                0.0,
                1.0,
                joint.startVertex,
                joint.endVertex,
            )
        }
        Body(
            exact.faces.map { face ->
                Face(
                    face.surface,
                    face.forward,
                    face.loops.map { loop -> Loop(loop.coedges.map { use -> chords[use.edge]?.let { Coedge(it, use.forward) } ?: use }) },
                    face.name,
                    face.origins,
                )
            },
        )
    }

    @Test
    fun aLooseSolidIsWrittenToTheAccuracyItsEdgesHold() {
        assertTrue(loose.fit > LOOSEST_FIT, "the solid's edges stray ${loose.fit} mm from its faces")
        val text = StepExport.write("pipe", listOf(StepSolid("pipe", loose)), "2026-11-19T00:00:00")
        val stated = Regex("""UNCERTAINTY_MEASURE_WITH_UNIT\(LENGTH_MEASURE\(([^)]+)\)""").find(text)!!.groupValues[1].toDouble()
        assertTrue(stated >= loose.fit, "the file states an accuracy of $stated mm for edges that stray ${loose.fit} mm")
    }

    /**
     * A solid a file stated an accuracy for, a fillet of it taken off and written again: the file it is written to
     * states that accuracy still, and read back, the solid's edges pass the check they passed when first read (an RC
     * buggy's bearing housing: read at the file's 0.01 mm, written at its edges' own 0.00268 mm, and one edge read back
     * a rounding further off failed).
     */
    @Test
    fun aSolidReadFromAFileIsWrittenToTheAccuracyTheFileStated() {
        val text = StepExport.write("pipe", listOf(StepSolid("pipe", loose, accuracy = FILE_ACCURACY)), "2026-11-26T00:00:00")
        val read = StepImport.read(text).single()
        assertTrue(read.accuracy >= FILE_ACCURACY, "read back to ${read.accuracy} mm, as the file stated $FILE_ACCURACY")
        assertTrue(read.findings.isEmpty(), "read back, the solid passes its check: ${read.findings}")
    }

    /** Written to the accuracy its own edges hold, the solid read back passes the check, however near its edges come to it. */
    @Test
    fun aLooseSolidReadBackPassesItsCheck() {
        val read = StepImport.read(StepExport.write("pipe", listOf(StepSolid("pipe", loose)), "2026-11-26T00:00:00")).single()
        assertTrue(read.findings.isEmpty(), "read back, the solid passes its check: ${read.findings}")
    }

    /**
     * An edge the kernel worked out is written as near its faces as in a solid made here, whatever accuracy the file the solid
     * came from states (an RC buggy's link, hollowed: one face held to 0.0067 mm, two edges of the hollow written 0.0033 mm off).
     */
    @Test
    fun anEdgeWorkedOutHereIsWrittenNoLooserForTheFilesAccuracy() {
        val text = StepExport.write("pipe", listOf(StepSolid("pipe", exact, accuracy = FILE_ACCURACY)), "2026-12-25T00:00:00")
        val fit = StepImport.read(text).single().body.fit
        assertTrue(fit <= StepExport.APPROXIMATION, "read back, the solid's edges stray $fit mm from its faces")
    }

    @Test
    fun aSolidOfTheModelIsWrittenToTheModelsResolution() {
        val text = StepExport.write("pipe", listOf(StepSolid("pipe", exact)), "2026-11-19T00:00:00")
        val stated = Regex("""UNCERTAINTY_MEASURE_WITH_UNIT\(LENGTH_MEASURE\(([^)]+)\)""").find(text)!!.groupValues[1].toDouble()
        assertTrue(stated <= Tolerance.DEFAULT.linear * 2, "a solid made here is written to the model's resolution, not $stated mm")
    }
}

private const val MAIN_RADIUS = 10.0
private const val BRANCH_RADIUS = 4.0
private const val TALL = 40.0

/** An accuracy a file states, coarser than the solid's edges stray. */
private const val FILE_ACCURACY = 0.01
private const val PIECES = 64
