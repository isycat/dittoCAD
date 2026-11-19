package dittocad.exchange.step

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 60.0
private const val HEIGHT = 12.0
private const val EXACT = 1e-12

/**
 * A round plateau whose wall the file writes as two half cylinders, each under its own name, its rims as two arcs each,
 * as Wabeco writes its drill stand's table: shown so, the wall and each rim came in halves, which no others
 * shows (owner, 2026-11-18). The wall is read as one face answering to both names, each rim as one closed circle.
 */
class SplitWallTest {
    private val file = """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('split wall'),'2;1');
FILE_NAME('split wall','2026-11-18T00:00:00',(''),(''),'','','');
FILE_SCHEMA(('AP214'));
ENDSEC;
DATA;
#1=CARTESIAN_POINT('',(0.0,0.0,0.0));
#2=DIRECTION('',(0.0,0.0,1.0));
#3=DIRECTION('',(1.0,0.0,0.0));
#4=AXIS2_PLACEMENT_3D('',#1,#2,#3);
#5=DIRECTION('',(0.0,0.0,-1.0));
#6=AXIS2_PLACEMENT_3D('',#1,#5,#3);
#7=CARTESIAN_POINT('',(0.0,0.0,$HEIGHT));
#8=AXIS2_PLACEMENT_3D('',#7,#2,#3);
#10=PLANE('',#6);
#11=PLANE('',#8);
#12=CYLINDRICAL_SURFACE('',#4,$RADIUS);
#13=CIRCLE('',#4,$RADIUS);
#14=CIRCLE('',#8,$RADIUS);
#16=VECTOR('',#2,1.0);
#20=CARTESIAN_POINT('',($RADIUS,0.0,0.0));
#21=CARTESIAN_POINT('',(-$RADIUS,0.0,0.0));
#22=CARTESIAN_POINT('',($RADIUS,0.0,$HEIGHT));
#23=CARTESIAN_POINT('',(-$RADIUS,0.0,$HEIGHT));
#24=VERTEX_POINT('',#20);
#25=VERTEX_POINT('',#21);
#26=VERTEX_POINT('',#22);
#27=VERTEX_POINT('',#23);
#28=LINE('',#20,#16);
#29=LINE('',#21,#16);
#30=EDGE_CURVE('',#24,#25,#13,.T.);
#31=EDGE_CURVE('',#25,#24,#13,.T.);
#32=EDGE_CURVE('',#26,#27,#14,.T.);
#33=EDGE_CURVE('',#27,#26,#14,.T.);
#34=EDGE_CURVE('',#24,#26,#28,.T.);
#35=EDGE_CURVE('',#25,#27,#29,.T.);
#40=ORIENTED_EDGE('',*,*,#31,.F.);
#41=ORIENTED_EDGE('',*,*,#30,.F.);
#42=ORIENTED_EDGE('',*,*,#32,.T.);
#43=ORIENTED_EDGE('',*,*,#33,.T.);
#44=ORIENTED_EDGE('',*,*,#30,.T.);
#45=ORIENTED_EDGE('',*,*,#35,.T.);
#46=ORIENTED_EDGE('',*,*,#32,.F.);
#47=ORIENTED_EDGE('',*,*,#34,.F.);
#48=ORIENTED_EDGE('',*,*,#31,.T.);
#49=ORIENTED_EDGE('',*,*,#34,.T.);
#50=ORIENTED_EDGE('',*,*,#33,.F.);
#51=ORIENTED_EDGE('',*,*,#35,.F.);
#52=EDGE_LOOP('',(#40,#41));
#53=EDGE_LOOP('',(#42,#43));
#54=EDGE_LOOP('',(#44,#45,#46,#47));
#55=EDGE_LOOP('',(#48,#49,#50,#51));
#56=FACE_OUTER_BOUND('',#52,.T.);
#57=FACE_OUTER_BOUND('',#53,.T.);
#58=FACE_OUTER_BOUND('',#54,.T.);
#59=FACE_OUTER_BOUND('',#55,.T.);
#70=ADVANCED_FACE('bottom',(#56),#10,.T.);
#71=ADVANCED_FACE('top',(#57),#11,.T.);
#72=ADVANCED_FACE('wall',(#58),#12,.T.);
#73=ADVANCED_FACE('wall2',(#59),#12,.T.);
#74=CLOSED_SHELL('',(#70,#71,#72,#73));
#75=MANIFOLD_SOLID_BREP('plateau',#74);
#60=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#61=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#62=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#60,'distance_accuracy_value','');
#63=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#62)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#60,#61)) REPRESENTATION_CONTEXT('',''));
#64=ADVANCED_BREP_SHAPE_REPRESENTATION('plateau',(#75,#4),#63);
ENDSEC;
END-ISO-10303-21;
"""

    @Test
    fun aWallWrittenInTwoHalvesIsReadAsOneFaceWithWholeRims() {
        val body = StepImport.read(file).single().body
        assertEquals(3, body.faces.size, "top, bottom and one wall: ${body.faces.map { it.name }}")
        val wall = body.faces.single { it.surface is Cylinder }
        assertTrue(
            FaceName("wall") in wall.origins && FaceName("wall2") in wall.origins,
            "the wall answers to both halves: ${wall.origins}",
        )
        assertEquals(2, body.edges.size, "two rims, no seam: ${body.edges}")
        assertTrue(body.edges.all { it.isClosed && it.curve is Circle && abs(it.end - it.start - 2 * PI) <= EXACT }, "whole circles")
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message })
        val volume = PI * RADIUS * RADIUS * HEIGHT
        assertTrue(abs(body.properties.volume - volume) <= volume * EXACT, "the plateau's volume ${body.properties.volume}, not $volume")
    }

    /**
     * The file's colours of the halves are the joined wall's: one colour for the one face, under the name it goes by, and
     * written back so. A colour kept for the half the wall is not named after named no face, so an export left it out.
     */
    @Test
    fun theHalvesColoursAreTheWallsAndAreWrittenBack() {
        val teal = Colour(0, 128, 128)
        listOf(listOf(73), listOf(72, 73)).forEach { styled ->
            val read = StepImport.read(coloured(styled)).single()
            val wall = read.body.faces.single { it.surface is Cylinder }.name
            assertEquals(mapOf(wall to teal), read.faceColours, "faces styled: $styled")
            val again = StepImport.read(StepExport.write("plateau", listOf(StepSolid("plateau", read.body, null, read.faceColours)), DATE))
            assertEquals(mapOf(wall to teal), again.single().faceColours, "written back, faces styled: $styled")
        }
    }

    /** [file] with each face of [faces] styled teal, as a presentation styles it. */
    private fun coloured(faces: List<Int>): String = file.substringBeforeLast("ENDSEC;") +
        buildString {
            appendLine("#80=COLOUR_RGB('',0.0,0.50196,0.50196);")
            appendLine("#81=FILL_AREA_STYLE_COLOUR('',#80);")
            appendLine("#82=FILL_AREA_STYLE('',(#81));")
            appendLine("#83=SURFACE_STYLE_FILL_AREA(#82);")
            appendLine("#84=SURFACE_SIDE_STYLE('',(#83));")
            appendLine("#85=SURFACE_STYLE_USAGE(.BOTH.,#84);")
            appendLine("#86=PRESENTATION_STYLE_ASSIGNMENT((#85));")
            faces.forEachIndexed { index, face -> appendLine("#${90 + index}=STYLED_ITEM('color',(#86),#$face);") }
        } + "ENDSEC;" + file.substringAfterLast("ENDSEC;")

    private companion object {
        const val DATE = "2026-11-19T00:00:00"
    }
}
