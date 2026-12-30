package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Counted work and exact-output tests for STEP parse skipping, direct point/direction parsing, single-pass spline
 * reading, shared style memoisation, assembly instance indexing, and style-indexed STEP splitting.
 */
class StepIoWorkTest {
    private fun box(x: Double, y: Double, z: Double, name: String) = Solids.box(Vec3(x, y, z), name, Frame.WORLD).orThrow()

    private fun loftedSolid() = Solids.loft(
        listOf(
            LoftSection.Planar(Profile.rectangle(10.0, 8.0), Frame.WORLD),
            LoftSection.Planar(Profile.circle(4.0), Frame(Vec3(0.0, 0.0, 6.0), Vec3.X, Vec3.Y)),
            LoftSection.Planar(Profile.rectangle(6.0, 6.0), Frame(Vec3(0.0, 0.0, 12.0), Vec3.X, Vec3.Y)),
        ),
        "loft",
    ).orThrow()

    @Test
    fun parseSkipsParameterTreesAndImportUsesDirectTriplesWithExactGeometry() {
        val base = box(20.0, 14.0, 10.0, "b")
        val top = base.faces.maxBy { it.bounds.center.z }
        val filleted = Blends.fillet(base, top.edges, 2.0, "f").orThrow()
        val lofted = loftedSolid()

        listOf("fillet" to filleted, "loft" to lofted).forEach { (label, body) ->
            val step = StepExport.write(label, listOf(StepSolid(label, body)), "2026-12-29T00:00:00")
            val attrs0 = StepWork.attributesParsed
            val skipped0 = StepWork.entitiesSkipped
            val parsed = StepFile.parse(step)
            assertEquals(0L, StepWork.attributesParsed - attrs0, "$label: parse builds no entity attribute trees")
            assertEquals(parsed.entities.size.toLong(), StepWork.entitiesSkipped - skipped0, "$label: every entity syntax-validated")

            val triples0 = StepWork.directTriples
            val read = StepImport.read(step).single()
            assertTrue(StepWork.directTriples - triples0 > 0L, "$label: points/directions read directly")
            assertTrue(read.findings.isEmpty(), "$label findings: ${read.findings}")
            val expected = MassProperties.of(body)
            val actual = MassProperties.of(read.body)
            assertTrue(abs(expected.volume - actual.volume) <= 1e-6 * expected.volume, "$label volume")
            assertTrue(abs(expected.area - actual.area) <= 1e-6 * expected.area, "$label area")
            assertEquals(body.faces.size, read.body.faces.size, "$label face count")
        }
    }

    @Test
    fun skipParametersStillRejectsMalformedSyntax() {
        val bad = listOf(
            "#1=CARTESIAN_POINT('',(1.2.3,0.,0.));",
            "#1=CARTESIAN_POINT('',(9223372036854775808,0.,0.));",
            "#1=CARTESIAN_POINT('unclosed,(0.,0.,0.));",
            "#1=CARTESIAN_POINT('',(0.,0.,0.);",
        )
        bad.forEach { entity ->
            val text = "ISO-10303-21;\nHEADER;\nFILE_SCHEMA(('X'));\nENDSEC;\nDATA;\n$entity\nENDSEC;\nEND-ISO-10303-21;\n"
            assertFailsWith<StepException>(entity) { StepFile.parse(text) }
        }
    }

    @Test
    fun sharedStyleChainResolvesOnceAmongTenAndThousandStyledItems() {
        val resolutions = listOf(10, 1000).map { count ->
            val items = (1..count).joinToString("\n") { i ->
                val targetId = 100 + i
                val styleItemId = 2000 + i
                "#$targetId=ADVANCED_FACE('',(),#1,.T.);\n#$styleItemId=STYLED_ITEM('c',(#5),#$targetId);"
            }
            val text = "ISO-10303-21;\nHEADER;\nFILE_SCHEMA(('X'));\nENDSEC;\nDATA;\n" +
                "#1=COLOUR_RGB('',0.2,0.4,0.8);\n" +
                "#2=FILL_AREA_STYLE_COLOUR('',#1);\n" +
                "#3=FILL_AREA_STYLE('',(#2));\n" +
                "#4=SURFACE_STYLE_FILL_AREA(#3);\n" +
                "#5=PRESENTATION_STYLE_ASSIGNMENT((#4));\n" +
                "$items\nENDSEC;\nEND-ISO-10303-21;\n"
            val file = StepFile.parse(text)
            val before = StepWork.styleResolutions
            val colours = StepStyles.of(file)
            assertEquals(count, colours.size)
            assertTrue(colours.values.all { it == Colour.ofFractions(0.2, 0.4, 0.8) })
            StepWork.styleResolutions - before
        }
        assertEquals(1L, resolutions.first(), "shared style chain resolved once")
        assertEquals(resolutions.first(), resolutions.last(), "style resolutions stay constant from 10 to 1,000 items")
    }

    @Test
    fun assemblySplitAndInstancesAvoidQuadraticStyleAndDefinitionScans() {
        val block = box(10.0, 5.0, 4.0, "b")
        val colour = Colour(20, 120, 220)
        val faceColours = block.faces.associate { it.name to colour }
        val lookupsPerSolid = listOf(5, 25).map { count ->
            val parts = (0 until count).map { i ->
                val solid = StepSolid("s$i", block, colour, faceColours)
                val places = listOf(Frame.WORLD, Frame(Vec3(20.0 * (i + 1), 0.0, 0.0), Vec3.X, Vec3.Y))
                StepPart("P$i", listOf(solid), places)
            }
            val text = StepExport.writeAssembly("asm", parts, "2026-12-29T00:00:00")
            val file = StepFile.parse(text)
            val sameAs0 = StepWork.sameAsScans
            val lookups0 = StepWork.splitStyleLookups
            val split = StepSplit.of(file, "asm")
            val sameAs = StepWork.sameAsScans - sameAs0
            val lookups = StepWork.splitStyleLookups - lookups0
            assertEquals(count * 2, split.size, "every placement split cleanly")
            assertEquals(count.toLong(), sameAs, "sameAs computed once per part definition, not per use")
            lookups / count
        }
        assertEquals(
            lookupsPerSolid.first(),
            lookupsPerSolid.last(),
            "style lookups per solid do not grow with the number of unrelated coloured solids",
        )
    }
}
