package dittocad.exchange.step

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The radius of the RC buggy file's M3 button head cap screws' heads, whose rims the file writes in two halves. */
private const val RADIUS = 2.85
private const val HEIGHT = 1.0
private const val EXACT = 1e-9

/** How long the short one of two arcs of a rim is. */
private const val SHORT = 5e-4

/**
 * A rim the file writes as two half circles, each on a circle of its own, the second turned the other way, as the RC
 * buggy file writes the heads of its M3 screws (12 such rims in it, one in Wabeco): read as two arcs, the circle showed
 * as two (regression case 500). It is read as the one circle, a closed edge, and the solid is as whole and as large.
 */
class SplitCircleTest {
    private val file = """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('split circle'),'2;1');
FILE_NAME('split circle','2026-11-16T00:00:00',(''),(''),'','','');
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
#9=AXIS2_PLACEMENT_3D('',#7,#5,#3);
#10=PLANE('',#6);
#11=PLANE('',#8);
#12=CYLINDRICAL_SURFACE('',#4,$RADIUS);
#13=CIRCLE('',#4,$RADIUS);
#14=CIRCLE('',#8,$RADIUS);
#15=CIRCLE('',#9,$RADIUS);
#16=VECTOR('',#2,1.0);
#20=CARTESIAN_POINT('',($RADIUS,0.0,0.0));
#21=CARTESIAN_POINT('',($RADIUS,0.0,$HEIGHT));
#22=CARTESIAN_POINT('',(-$RADIUS,0.0,$HEIGHT));
#23=VERTEX_POINT('',#20);
#24=VERTEX_POINT('',#21);
#25=VERTEX_POINT('',#22);
#26=LINE('',#20,#16);
#30=EDGE_CURVE('',#23,#23,#13,.T.);
#31=EDGE_CURVE('',#24,#25,#14,.T.);
#32=EDGE_CURVE('',#24,#25,#15,.T.);
#33=EDGE_CURVE('',#23,#24,#26,.T.);
#34=ORIENTED_EDGE('',*,*,#30,.F.);
#35=ORIENTED_EDGE('',*,*,#31,.T.);
#36=ORIENTED_EDGE('',*,*,#32,.F.);
#37=ORIENTED_EDGE('',*,*,#30,.T.);
#38=ORIENTED_EDGE('',*,*,#33,.T.);
#39=ORIENTED_EDGE('',*,*,#32,.T.);
#40=ORIENTED_EDGE('',*,*,#31,.F.);
#41=ORIENTED_EDGE('',*,*,#33,.F.);
#42=EDGE_LOOP('',(#34));
#43=EDGE_LOOP('',(#35,#36));
#44=EDGE_LOOP('',(#37,#38,#39,#40,#41));
#45=FACE_OUTER_BOUND('',#42,.T.);
#46=FACE_OUTER_BOUND('',#43,.T.);
#47=FACE_OUTER_BOUND('',#44,.T.);
#50=ADVANCED_FACE('bottom',(#45),#10,.T.);
#51=ADVANCED_FACE('top',(#46),#11,.T.);
#52=ADVANCED_FACE('side',(#47),#12,.T.);
#53=CLOSED_SHELL('',(#50,#51,#52));
#54=MANIFOLD_SOLID_BREP('head',#53);
#60=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#61=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#62=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#60,'distance_accuracy_value','');
#63=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#62)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#60,#61)) REPRESENTATION_CONTEXT('',''));
#64=ADVANCED_BREP_SHAPE_REPRESENTATION('head',(#54,#4),#63);
ENDSEC;
END-ISO-10303-21;
"""

    @Test
    fun aRimWrittenInTwoHalvesIsReadAsOneCircle() {
        val body = StepImport.read(file).single().body
        val top = body.faces.single { it.name.value == "top" }
        val rim = top.edges.single()
        assertTrue(rim.isClosed && rim.curve is Circle, "the top's rim is one closed circle: ${top.edges}")
        assertTrue(abs(rim.end - rim.start - 2 * PI) <= EXACT, "it runs once round: ${rim.end - rim.start}")
        assertEquals(2, body.edges.size, "two rims, no seam, no halves: ${body.edges}")
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message })
        val volume = PI * RADIUS * RADIUS * HEIGHT
        assertTrue(abs(body.properties.volume - volume) <= volume * EXACT, "the head's volume ${body.properties.volume}, not $volume")
    }

    @Test
    fun aRimWhoseTwoEndsAreWrittenApartInOnePlaceIsReadAsOneCircle() {
        val body = StepImport.read(rimEndingAt("$RADIUS,0.0,0.0")).single().body
        val rim = body.faces.single { it.name.value == "bottom" }.edges.single()
        assertTrue(rim.isClosed, "the bottom's rim is closed: $rim")
        assertEquals(3, body.faces.size)
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message })
    }

    @Test
    fun aFileWhoseRimDoesNotCloseStillOpens() {
        assertEquals(3, StepImport.read(rimEndingAt("$RADIUS,0.01,0.0")).single().body.faces.size)
    }

    @Test
    fun anArcShorterThanTheFilesAccuracyStaysOne() {
        val turn = SHORT / RADIUS
        val beside = "${RADIUS * cos(turn)},${RADIUS * sin(turn)},"
        val loose = file.replace("(-$RADIUS,0.0,", "($beside").replace("LENGTH_MEASURE(1.0E-7)", "LENGTH_MEASURE(${2 * SHORT})")
        val body = StepImport.read(loose).single().body
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message })
        assertEquals(PI * RADIUS * RADIUS * HEIGHT, body.properties.volume, EXACT)
    }

    /** The file with the bottom's rim begun at a vertex of its own at [place], and ended where the wall's seam does. */
    private fun rimEndingAt(place: String): String {
        val own = "#27=CARTESIAN_POINT('',($place));\n#28=VERTEX_POINT('',#27);\n#30=EDGE_CURVE('',#28,#23,"
        return file.replace("#30=EDGE_CURVE('',#23,#23,", own).also { check(it != file) }
    }
}
