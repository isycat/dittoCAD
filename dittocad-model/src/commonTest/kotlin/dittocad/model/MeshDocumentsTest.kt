package dittocad.model

import dittocad.exchange.mesh.MeshFineness
import dittocad.exchange.mesh.MeshSolid
import dittocad.exchange.mesh.MeshUnit
import dittocad.exchange.mesh.SolidMesh
import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepException
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.holdsReads
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Material
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.instancingPart
import dittocad.model.exchange.MeshDetail
import dittocad.model.exchange.MeshDocuments
import dittocad.model.exchange.MeshFiles
import dittocad.model.exchange.MeshForm
import dittocad.model.exchange.MeshSettings
import dittocad.model.exchange.PrintMeshes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A document's parts written as meshes: each where it stands, the parts asked for alone, in one file or one per volume. */
class MeshDocumentsTest {
    private val p1 = PartId("P1")

    // Two 10 mm cubes, the second placed 30 mm along x.
    private val document = Document().updatingPart(p1) {
        it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }.addingPart("Other").let { (two, other) ->
        val built = two.updatingPart(other) {
            it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
        }
        Joining.placing(built, mapOf(other to Transform.translation(Vec3(30.0, 0.0, 0.0))))
    }
    private val other = document.parts.last().id
    private val stamp = "2026-11-19T00:00:00Z"

    private fun objLines(settings: MeshSettings = MeshSettings(), parts: Set<PartId>? = null) =
        MeshDocuments.write(document, "Kit", Evaluator(), MeshForm.OBJ, stamp, settings, parts).map {
            it.name to
                it.bytes.decodeToString().lines()
        }

    private fun xs(lines: List<String>) = lines.filter { it.startsWith("v ") }.map { it.split(' ')[1].toDouble() }

    @Test
    fun eachPartIsWrittenWhereItStands() {
        val (name, lines) = objLines().single()
        assertEquals("Kit", name)
        assertEquals(2, lines.count { it.startsWith("o ") })
        val xs = xs(lines)
        assertEquals(0.0, xs.min(), 1e-9)
        assertEquals(40.0, xs.max(), 1e-9, "the second cube stands 30 mm along")
    }

    @Test
    fun aVolumeIsMeshedOnceHoweverManyInstancesStandForIt() {
        val instances = (1..INSTANCES).fold(document) { kit, at ->
            kit.instancingPart(p1, "Cube $at", Transform.translation(Vec3(0.0, 30.0 * at, 0.0))).first
        }
        val before = SolidMesh.meshed
        val lines = MeshDocuments.write(instances, "Kit", Evaluator(), MeshForm.OBJ, stamp).single().bytes.decodeToString().lines()
        assertEquals(2L, SolidMesh.meshed - before, "the two volumes meshed, no copy for an instance")
        assertEquals(2 + INSTANCES, lines.count { it.startsWith("o ") }, "each part written")
        val ys = lines.filter { it.startsWith("v ") }.map { it.split(' ')[2].toDouble() }
        assertEquals(30.0 * INSTANCES + 10.0, ys.max(), 1e-9, "each instance where it stands")
    }

    /**
     * Written from the evaluations the window has and the meshes kept from before, nothing is evaluated or meshed again
     * and the file is the same; a volume an edit made again is the one meshed (owner, 2026-12-02: Print took 3 s).
     */
    @Test
    fun whatIsEvaluatedAndMeshedAlreadyIsNeverMadeAgain() {
        val evaluator = Evaluator()
        val evaluations = document.parts.associate { it.id to evaluator.evaluate(document, it.id) }
        val (first, kept) = MeshDocuments.write(document, "Kit", { evaluations.getValue(it) }, MeshForm.STL, stamp)
        assertEquals(2, kept.madeNow, "the two volumes meshed")
        val asked = evaluator.computations
        val (again, keptAgain) = MeshDocuments.write(document, "Kit", { evaluations.getValue(it) }, MeshForm.STL, stamp, kept = kept)
        assertEquals(0, keptAgain.madeNow, "none meshed again")
        assertEquals(asked, evaluator.computations, "nothing evaluated again")
        assertTrue(first.single().bytes.contentEquals(again.single().bytes), "the same file")
        val tall = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "20 mm")
        val taller = document.updatingPart(other) { part -> part.updating(part.features.single().id) { it.copy(definition = tall) } }
        val (_, edited) = MeshDocuments.write(taller, "Kit", { evaluator.evaluate(taller, it) }, MeshForm.STL, stamp, kept = keptAgain)
        assertEquals(1, edited.madeNow, "only the volume the edit made again")
        assertEquals(2, edited.byBody.size, "and only the volumes written are kept")
    }

    @Test
    fun onlyThePartsAskedForAreWritten() {
        val (_, lines) = objLines(parts = setOf(other)).single()
        assertEquals(1, lines.count { it.startsWith("o ") })
        assertTrue(xs(lines).all { it >= 30.0 - 1e-9 }, "the second cube alone, where it stands")
    }

    @Test
    fun aFilePerVolumeIsNamedForItsVolume() {
        val files = objLines(MeshSettings(files = MeshFiles.PER_VOLUME))
        assertEquals(2, files.size)
        assertEquals(files.map { it.first }.distinct().size, 2, "each named for its own volume")
        assertTrue(files.all { (_, lines) -> lines.count { it.startsWith("o ") } == 1 })
    }

    @Test
    fun aCustomDetailIsTheUsersOwnValuesAndAUnitScalesTheNumbers() {
        val custom =
            MeshSettings(MeshDetail.CUSTOM, deviation = "0.1 mm", angle = "20 deg", longestSide = "2 mm", unit = MeshUnit.CENTIMETRE)
        val (_, lines) = objLines(custom, setOf(p1)).single()
        assertTrue(lines[1].startsWith("# centimetres, within 0.1 mm"), lines[1])
        assertTrue("sides no longer than 2 mm" in lines[1], lines[1])
        assertEquals(1.0, xs(lines).max(), 1e-9, "10 mm is 1 cm")
        assertTrue(lines.count { it.startsWith("f ") } > 12, "faces divided to sides of 2 mm, where a plain cube has 12 triangles")
    }

    @Test
    fun settingsThatCannotMeshSayWhy() {
        val failure = assertFailsWith<StepException> { objLines(MeshSettings(MeshDetail.CUSTOM, deviation = "0 mm")) }
        assertEquals("The surface deviation must be more than 0 mm", failure.message)
        assertEquals("The normal angle must be an angle", MeshSettings(MeshDetail.CUSTOM, angle = "3 mm").problem)
        assertEquals(null, MeshSettings(MeshDetail.CUSTOM, deviation = "0.5 * 0.02 mm").problem, "a definition is evaluated")
        assertEquals(null, MeshSettings(MeshDetail.HIGH, deviation = "nonsense").problem, "a preset uses its own values")
    }

    @Test
    fun a3mfHoldsEachPartAsAnObjectNamedForItItsVolumesInTheirColours() {
        val red = Colour(200, 30, 20)
        val painted = document.updatingPart(p1) { part ->
            part.copy(features = part.features.map { it.copy(material = Material(red)) })
        }
        val file = MeshDocuments.write(painted, "Kit", Evaluator(), MeshForm.THREE_MF, stamp).single()
        // The package is stored, not compressed: its model reads as it is written.
        val model = file.bytes.decodeToString()
        assertTrue("""<base name="#c81e14" displaycolor="#C81E14FF"/>""" in model, "the painted volume's colour is a base material")
        val parts = document.parts.map { it.name }
        parts.forEach { name ->
            assertTrue(Regex("""<object id="\d+" type="model" name="$name">\s*<components>""").containsMatchIn(model), name)
        }
        assertEquals(1, Regex(""" pid="1" pindex="0"""").findAll(model).count(), "the one painted volume points at its colour")
        assertEquals(2, Regex("<item ").findAll(model).count(), "each part built once")
        assertEquals(2, Regex("<component ").findAll(model).count(), "each volume a component of its part")
    }

    private companion object {
        const val INSTANCES = 3
    }

    private fun pins(count: Int) = (0 until count).map { i ->
        MeshSolid("pin$i", Solids.cylinder(5.0, 12.0, "pin$i", Frame(Vec3(20.0 * i, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow())
    }

    /** The most solids found holding what meshing read of them at once, as [count] are meshed and each is let go where resting. */
    private fun mostHeldAtOnce(count: Int): Int {
        val solids = pins(count)
        var most = 0
        MeshDocuments.meshed(solids, MeshFineness(0.01), PrintMeshes()) { _ ->
            most = maxOf(most, solids.count { it.body.holdsReads })
            true
        }
        assertTrue(solids.none { it.body.holdsReads }, "every solid's let go once meshed")
        return most
    }

    @Test
    fun whatMeshingReadOfASolidIsLetGoAsItIsMeshedWhereItRests() {
        assertEquals(1, mostHeldAtOnce(4), "the one being meshed alone")
        assertEquals(1, mostHeldAtOnce(64), "the same however many solids there are")
    }

    @Test
    fun whatMeshingReadOfASolidStaysWhereItDoesNotRest() {
        val solids = pins(4)
        val kept = solids.first().body
        val made = MeshDocuments.meshed(solids, MeshFineness(0.01), PrintMeshes()) { it !== kept }
        assertEquals(4, made.madeNow)
        assertTrue(kept.holdsReads, "as the open part's, which a drag reads")
        assertTrue(solids.drop(1).none { it.body.holdsReads }, "the others' let go")
        val same = MeshDocuments.meshed(pins(4), MeshFineness(0.01), PrintMeshes())
        assertEquals(made.byBody.values.map { it.points }, same.byBody.values.map { it.points }, "the same meshes as with nothing let go")
    }
}
