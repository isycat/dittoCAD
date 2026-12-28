package dittocad.exchange.step

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StepMaterialsTest {
    private val solid = StepSolid("block", Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow())
    private val plain = StepExport.write("block", listOf(solid), "")

    @Test
    fun densityUsesItsOwnUnitsAndCanPrecedeTheName() {
        val text = withProperties("-3.")
        val material = assertNotNull(StepImport.read(text).single().material)
        assertEquals("Stål 18-8", material.name)
        assertEquals(7850.0, assertNotNull(material.densityKgPerM3), 1e-9)
        assertEquals(material, StepSplit.of(text, "block").single().material)
    }

    @Test
    fun anUnrelatedPropertyIsNoMaterialAndADifferentDimensionIsNoDensity() {
        assertNull(StepImport.read(plain).single().material)
        val text = withProperties("-2.")
        assertEquals(StepMaterial("Stål 18-8"), StepImport.read(text).single().material)
        val other = text.replace("material property", "inspection").replace("material name", "inspector")
        assertNull(StepImport.read(other).single().material)
    }

    @Test
    fun oneProductCarriesOneMaterialHoweverManyTimesItIsUsed() {
        for (count in listOf(10, 1000)) {
            val part = StepPart("block", listOf(solid), List(count) { Frame.WORLD }, StepMaterial("Aluminium", 2700.0))
            val file = StepFile.parse(StepExport.writeAssembly("blocks", listOf(part), ""))
            val uses = usesOf(file).single().third
            assertEquals(count, uses.size)
            assertEquals(listOf(part.material), uses.map { it.material }.distinct())
            assertEquals(1, file.ofType("MEASURE_REPRESENTATION_ITEM").size)
            assertEquals(1, file.scans)
        }
    }

    @Test
    fun aDesignationAloneGivesANameWithoutInventingADensity() {
        val file = StepFile.parse(plain)
        val product = file.ofType("PRODUCT_DEFINITION").single().id
        val designation = "#${file.lastId + 1}=MATERIAL_DESIGNATION('Brass',#$product);"
        val text = plain.replace("DATA;", "DATA;\n$designation")
        assertEquals(StepMaterial("Brass"), StepImport.read(text).single().material)
    }

    @Test
    fun aPropertyUsesMetresEvenWhenTheShapeUsesMillimetres() {
        val text = withProperties("-3.")
            .replace("SI_UNIT(.CENTI.,.METRE.)", "SI_UNIT($,.METRE.)")
            .replace("SI_UNIT($,.GRAM.)", "SI_UNIT(.KILO.,.GRAM.)")
            .replace("POSITIVE_RATIO_MEASURE(7.85)", "POSITIVE_RATIO_MEASURE(7850.)")
            .replace("'material name',${StepWriter.text("Stål 18-8")}", "'Steel','Steel'")
        val material = StepMaterial("Steel", 7850.0)
        assertEquals(material, StepImport.read(text).single().material)
        val written = StepExport.write("part", listOf(solid), "", material = material)
        assertTrue("DESCRIPTIVE_REPRESENTATION_ITEM('Steel','Steel')" in written)
        assertEquals(material, StepImport.read(written).single().material)
    }

    private fun withProperties(exponent: String): String {
        val file = StepFile.parse(plain)
        val product = file.ofType("PRODUCT_DEFINITION").single().id
        val context = file.ofType("ADVANCED_BREP_SHAPE_REPRESENTATION").single().attributes()[2].reference()
        val last = file.lastId
        val properties = """
            #${last + 1}=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.CENTI.,.METRE.));
            #${last + 2}=(MASS_UNIT() NAMED_UNIT(*) SI_UNIT($,.GRAM.));
            #${last + 3}=DERIVED_UNIT_ELEMENT(#${last + 1},$exponent);
            #${last + 4}=DERIVED_UNIT_ELEMENT(#${last + 2},1.);
            #${last + 5}=DERIVED_UNIT((#${last + 3},#${last + 4}));
            #${last + 6}=MEASURE_REPRESENTATION_ITEM('density measure',POSITIVE_RATIO_MEASURE(7.85),#${last + 5});
            #${last + 7}=REPRESENTATION('density',(#${last + 6}),#$context);
            #${last + 8}=PROPERTY_DEFINITION('material property','density of part',#$product);
            #${last + 9}=PROPERTY_DEFINITION_REPRESENTATION(#${last + 8},#${last + 7});
            #${last + 10}=DESCRIPTIVE_REPRESENTATION_ITEM('material name',${StepWriter.text("Stål 18-8")});
            #${last + 11}=REPRESENTATION('material name',(#${last + 10}),#$context);
            #${last + 12}=PROPERTY_DEFINITION('material property','material name',#$product);
            #${last + 13}=PROPERTY_DEFINITION_REPRESENTATION(#${last + 12},#${last + 11});
        """.trimIndent()
        return plain.replace("DATA;", "DATA;\n$properties")
    }
}
