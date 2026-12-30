package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepFile
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.Tasks
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.dissolving
import dittocad.model.exchange.StepDocuments
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An imported file's solids are volumes of their own (regression case 301): named as the file names them, placed, movable, dissolvable. */
class ImportedVolumesTest {
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val base = Solids.box(Vec3(40.0, 30.0, 5.0), "base", Frame.WORLD).orThrow()

    /** A stand: a base, and a block used twice, the second turned a quarter about z and moved 50 along x. */
    private val text = StepExport.writeAssembly(
        "stand",
        listOf(
            StepPart("Base", listOf(StepSolid("base", base))),
            StepPart("Block", listOf(StepSolid("block", block)), listOf(Frame.WORLD, Frame(Vec3(50.0, 0.0, 0.0), Vec3.Y, -Vec3.X))),
        ),
        "2026-11-11T00:00:00",
    )

    // The stand as one part, as a file of one product or an F3D archive opens; an assembly opens as parts
    // (StepAssembliesTest).
    private val part = StepDocuments.partOf(StepSplit.of(text, "stand"), "stand.step", "stand")
    private val opened = Document.of(part)

    @Test
    fun eachUseOfEachSolidIsAVolumeOfItsOwnInAnElementNamedAfterTheFile() {
        val element = part.elements.single()
        assertEquals("stand", element.name)
        assertEquals(listOf("Base", "Block", "Block 2"), part.features.map { it.name }, "named as the file names each use")
        assertTrue(part.features.all { it.element == element.id })
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(part.features.map { BodyId.of(it.id) }, evaluation.bodies.keys.toList(), "each the volume of its own feature")
        // The same solids, in the same places, as the whole file reads.
        StepImport.read(text).zip(evaluation.solids.values) { whole, own ->
            assertEquals(MassProperties.of(whole.body).volume, MassProperties.of(own).volume)
            assertTrue(whole.body.bounds.min.distanceTo(own.bounds.min) <= 1e-12)
            assertTrue(whole.body.bounds.max.distanceTo(own.bounds.max) <= 1e-12)
        }
        assertEquals(opened, DocumentFormat.decode(DocumentFormat.encode(opened)), "saved and read back as it was")
    }

    @Test
    fun aVolumeMovesByItsOriginAndTheElementDissolvesIntoItsVolumes() {
        val turned = part.features[2]
        val moved = part.copy(
            features = part.features.map {
                val imported = it.definition as ImportedFeature
                if (it == turned) it.copy(definition = imported.copy(origin = listOf("1 mm", "2 mm", "3 mm"))) else it
            },
        )
        val before = Evaluator().evaluate(part).bodies.getValue(BodyId.of(turned.id)).bounds
        val after = Evaluator().evaluate(moved).bodies.getValue(BodyId.of(turned.id)).bounds
        val shift = after.min - before.min
        assertTrue(abs(shift.x - 1.0) <= 1e-12 && abs(shift.y - 2.0) <= 1e-12 && abs(shift.z - 3.0) <= 1e-12, "$shift")
        val dissolved = moved.dissolving(part.elements.single().id)
        assertTrue(dissolved.elements.isEmpty())
        assertTrue(dissolved.features.all { it.element == null }, "plain volumes of the part")
        val bounds = { of: Part -> Evaluator().evaluate(of).bodies.mapValues { it.value.bounds } }
        assertEquals(bounds(moved), bounds(dissolved))
    }

    /**
     * The files a part holds are handed to the evaluator's tasks together, once, and the faces of each solid read from
     * them together, to be checked: where the platform has threads they are read and checked side by side, and the part
     * is the same as read one after another.
     */
    @Test
    fun aPartsFilesAreHandedToTheEvaluatorsTasksTogether() {
        val handed = mutableListOf<Int>()
        val counting = object : Tasks {
            override fun <T> all(work: List<() -> T>): List<T> = work.map { it() }.also { handed += work.size }
        }
        val evaluator = Evaluator(tasks = counting)
        val bounds = evaluator.evaluate(part).bodies.mapValues { it.value.bounds }
        evaluator.evaluate(part.copy(elements = part.elements.map { it.copy(location = listOf("5 mm", "0 mm", "0 mm")) }))
        val expected = listOf(base.faces.size, base.faces.size, block.faces.size, block.faces.size, 2)
        assertEquals(
            expected,
            handed,
            "each solid's faces alone and then their edges crossing, then the base and the block together, and nothing when the element moves",
        )
        assertEquals(2, evaluator.filesRead)
        assertEquals(Evaluator().evaluate(part).bodies.mapValues { it.value.bounds }, bounds)
    }

    /**
     * Opening a file parses it once: its document is looked for, its solids taken apart and each read from that one
     * reading, as it is opened, and the document is evaluated from the solids read then.
     */
    @OptIn(ExperimentalAtomicApi::class)
    @Test
    fun aFileIsParsedOnceToOpenItAndReadItsSolids() {
        val before = StepFile.parsed.load()
        val opened = StepDocuments.read(text, "stand.step")
        val read = opened.document
        assertEquals(2, checkNotNull(opened.solids).filesRead)
        val evaluator = Evaluator().also { opened.solids?.lendFiles(it, read) }
        read.parts.forEach { evaluator.evaluate(read, it.id) }
        assertEquals(0, evaluator.filesRead, "none read again")
        assertEquals(1, StepFile.parsed.load() - before, "the whole file, once")
    }

    @Test
    fun eachSolidIsReadOnceHoweverOftenItIsPlacedOrItsElementMoves() {
        val evaluator = Evaluator()
        val before = evaluator.evaluate(part).bodies.mapValues { it.value.bounds }
        assertEquals(2, evaluator.filesRead, "the base, and the block once for both its places")
        val moved = part.copy(elements = part.elements.map { it.copy(location = listOf("5 mm", "0 mm", "0 mm")) })
        val after = evaluator.evaluate(moved).bodies.mapValues { it.value.bounds }
        assertEquals(2, evaluator.filesRead, "moving the element reads no file again")
        before.forEach { (id, bounds) -> assertTrue((after.getValue(id).min - bounds.min).distanceTo(Vec3(5.0, 0.0, 0.0)) <= 1e-12) }
    }
}
