package dittocad.model

import dittocad.exchange.f3d.F3dArchive
import dittocad.exchange.f3d.F3dRead
import dittocad.exchange.f3d.F3dSolid
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ImportedFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.ExchangeAnswer
import dittocad.model.exchange.ExchangeFailure
import dittocad.model.exchange.ExchangeRequest
import dittocad.model.exchange.ExchangeWork
import dittocad.model.exchange.F3dDocuments
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A Fusion archive opens as a document of its volumes, each evaluated as the STEP solid it was read as, and says what it left out. */
class F3dDocumentsTest {
    /** A box of its component's, placed by the design [at] a point, within the uses of sub-assemblies [within]. */
    private fun solid(name: String, at: Vec3, within: List<Pair<String, String>> = emptyList()) = F3dSolid(
        name,
        StepExport.write(name, listOf(StepSolid(name, Solids.box(Vec3(10.0, 20.0, 30.0), name, Frame.WORLD).orThrow())), ""),
        Transform(Vec3.X, Vec3.Y, Vec3.Z, at),
        within,
    )

    @Test
    fun anArchiveOpensAsItsVolumesAndSaysWhatWasNotRead() {
        val read =
            F3dRead(
                listOf(solid("Bracket 1", Vec3.ZERO), solid("Bracket 2", Vec3(50.0, 0.0, 0.0), listOf("7" to "Hardware"))),
                listOf("1 surface body was not imported", F3dArchive.NOT_READ),
            )
        val opened = F3dDocuments.of(read, "Bracket.f3d")
        val part = opened.document.parts.single()
        assertEquals(listOf("Bracket 1", "Bracket 2"), part.features.map { it.name })
        assertTrue(part.features.all { (it.definition as ImportedFeature).file == "Bracket.f3d" })
        assertEquals(
            listOf("Bracket", "Hardware"),
            part.elements.map {
                it.name
            },
            "held in an element named after the file, a sub-assembly in its own",
        )
        val evaluation = Evaluator().evaluate(opened.document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(2, evaluation.bodies.size)
        val second = evaluation.bodies.getValue(BodyId.of(part.features.single { it.name == "Bracket 2" }.id))
        assertEquals(50.0, second.bounds.min.x, 1e-9, "placed where the design puts it")
        val notice = opened.notice.orEmpty()
        assertTrue("2 volumes" in notice && "surface body" in notice && "design data was not read" in notice, notice)
    }

    @Test
    fun whatIsNoArchiveFailsAsOneInTheWorker() {
        val request = ExchangeWork.request(ExchangeRequest.ReadF3d(7, Base64.encode("not a zip".encodeToByteArray()), "Broken.f3d"))
        val answer: ExchangeAnswer = ExchangeWork.answer(ExchangeWork.handle(request, scripts = null))
        assertEquals(7, answer.id)
        assertEquals(ExchangeFailure.ARCHIVE, answer.failed)
    }
}
