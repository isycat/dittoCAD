package dittocad.exchange.step

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The `.stepx` form: a document comes back as written while the geometry is the same, and is set aside once it is not. */
class EmbeddedDocumentTest {
    private val block = Solids.box(Vec3(30.0, 20.0, 10.0), "block", Frame(Vec3(1.0, 2.0, 3.0), Vec3.X, Vec3.Y)).orThrow()

    /** A document longer than one piece, with quotes, backslashes, line ends and characters past ASCII. */
    private val document = buildString {
        append("{\"format\":\"dittocad\",\"name\":\"Anna's bracket \\\\ été ✓\",\n\"text\":\"")
        repeat(1500) { append("line $it, ") }
        append("\"}\n")
    }

    private fun stepx() = StepExport.write("block", listOf(StepSolid("block", block)), "2026-11-10T00:00:00", document = document)

    @Test
    fun sha256MatchesTheStandardsExamples() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", sha256(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc".encodeToByteArray()))
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            sha256("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()),
        )
    }

    @Test
    fun theDocumentComesBackAsWritten() {
        assertEquals(Embedded.Current(document), EmbeddedDocument.read(StepFile.parse(stepx())))
    }

    @Test
    fun theGeometryStillReadsAsAnyStepFile() {
        val solid = StepImport.read(stepx()).single()
        assertEquals("block", solid.name)
        assertEquals(6, solid.body.faces.size)
    }

    /** A file of another system's holds representations that are several things at once, as PMI's are: they are passed by. */
    @Test
    fun complexRepresentationsBesideTheDocumentAreReadPast() {
        val complex = "#9999=(DRAUGHTING_MODEL() REPRESENTATION('',(),#1) SHAPE_REPRESENTATION());\n"
        val text = stepx().replace("ENDSEC;\nEND-ISO", "${complex}ENDSEC;\nEND-ISO")
        check(text != stepx())
        assertEquals(true, EmbeddedDocument.read(StepFile.parse(text)) is Embedded.Current)
    }

    @Test
    fun aPlainFileHoldsNoDocument() {
        assertNull(
            EmbeddedDocument.read(StepFile.parse(StepExport.write("block", listOf(StepSolid("block", block)), "2026-11-10T00:00:00"))),
        )
    }

    /** Another tool saving the same geometry numbers and spaces it its own way, and spells reals its own way. */
    @Test
    fun renumberedAndRespacedTheDocumentStillHolds() {
        val resaved = Regex("#(\\d+)").replace(stepx()) { "#${it.groupValues[1].toInt() * 3 + 7}" }
            .replace("=", " =\n  ").replace(".0,", ".,").replace(".0)", ".)")
        check(document.none { it == '=' } && ".0" !in document) { "the test respaces and respells outside the document's text" }
        val read = EmbeddedDocument.read(StepFile.parse(resaved))
        assertEquals(true, read is Embedded.Current, "still current: $read".take(200))
        assertEquals(document, (read as Embedded.Current).document)
    }

    @Test
    fun aMovedPointSetsTheDocumentAside() {
        val moved = stepx().replaceFirst("(31.0,22.0,13.0)", "(31.0,22.0,13.5)")
        check(moved != stepx()) { "the test moves a corner of the block" }
        assertEquals(Embedded.Changed, EmbeddedDocument.read(StepFile.parse(moved)))
    }

    @Test
    fun aRenamedFaceSetsTheDocumentAside() {
        val renamed = stepx().replaceFirst("'block.top'", "'lid'")
        check(renamed != stepx()) { "the test renames the top face" }
        assertEquals(Embedded.Changed, EmbeddedDocument.read(StepFile.parse(renamed)))
    }
}
