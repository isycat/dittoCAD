package dittocad.exchange.step

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val RADIUS = 60.0
private const val HEIGHT = 12.0
private const val EXACT = 1e-9
private const val MESHED = 1e-3

/** The file's header, up to its data. */
private const val HEADER = """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('spline split wall'),'2;1');
FILE_NAME('spline split wall','2026-11-18T00:00:00',(''),(''),'','','');
FILE_SCHEMA(('AP214'));
ENDSEC;
DATA;
"""

/** The file's units and context, and its end. */
private val UNITS = """#60=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#61=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#62=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#60,'distance_accuracy_value','');
#63=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#62)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#60,#61)) REPRESENTATION_CONTEXT('',''));
#64=ADVANCED_BREP_SHAPE_REPRESENTATION('plateau',(#75,#4),#63);
ENDSEC;
END-ISO-10303-21;
"""

/**
 * A round plateau whose wall the file writes as two half cylinders, each a rational B-spline surface of its own under
 * its own name: the seam between the halves separates nothing, and no others shows it (owner, 2026-11-18). The
 * halves are read as one face on the one closed surface they make together, its rims whole circles.
 */
class SplineSplitWallTest {
    private val file = fileOf(0.0)

    /** The plateau, its wall bulging [bulge] out at half its height, as a barrel's. */
    private fun fileOf(bulge: Double) = """$HEADER#1=CARTESIAN_POINT('',(0.0,0.0,0.0));
#2=DIRECTION('',(0.0,0.0,1.0));
#3=DIRECTION('',(1.0,0.0,0.0));
#4=AXIS2_PLACEMENT_3D('',#1,#2,#3);
#5=DIRECTION('',(0.0,0.0,-1.0));
#6=AXIS2_PLACEMENT_3D('',#1,#5,#3);
#7=CARTESIAN_POINT('',(0.0,0.0,$HEIGHT));
#8=AXIS2_PLACEMENT_3D('',#7,#2,#3);
#10=PLANE('',#6);
#11=PLANE('',#8);
${half(1.0, 100, 12, bulge)}
${half(-1.0, 200, 15, bulge)}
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
${seams(bulge)}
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
#73=ADVANCED_FACE('wall2',(#59),#15,.T.);
#74=CLOSED_SHELL('',(#70,#71,#72,#73));
#75=MANIFOLD_SOLID_BREP('plateau',#74);
$UNITS"""

    @Test
    fun aWallWrittenInTwoSplineHalvesIsReadAsOneFaceWithWholeRims() {
        val body = StepImport.read(file).single().body
        assertEquals(3, body.faces.size, "top, bottom and one wall: ${body.faces.map { it.name }}")
        val wall = body.faces.single { it.surface is BSplineSurface }
        assertTrue(
            FaceName("wall") in wall.origins && FaceName("wall2") in wall.origins,
            "the wall answers to both halves: ${wall.origins}",
        )
        assertNotNull((wall.surface as BSplineSurface).periodU, "the wall's surface closes on itself")
        assertEquals(2, body.edges.size, "two rims, no seam: ${body.edges}")
        assertTrue(body.edges.all { it.isClosed && it.curve is Circle && abs(it.end - it.start - 2 * PI) <= EXACT }, "whole circles")
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message })
        val volume = PI * RADIUS * RADIUS * HEIGHT
        assertTrue(abs(body.properties.volume - volume) <= volume * EXACT, "the plateau's volume ${body.properties.volume}, not $volume")
        val mesh = Tessellator().mesh(body).orThrow().faces.single { it.face === wall }
        val covered = (mesh.triangles.indices step 3).sumOf { t ->
            val (a, b, c) = (0..2).map { mesh.positions[mesh.triangles[t + it]] }
            ((b - a) cross (c - a)).length / 2
        }
        val around = 2 * PI * RADIUS * HEIGHT
        assertTrue(abs(covered - around) <= around * MESHED, "the wall's mesh covers $covered of $around")
    }

    /** The plateau's top drags up and back down over the one wall (report 575). */
    @Test
    fun theTopDragsUpAndBackDown() {
        val body = StepImport.read(file).single().body
        val top = FaceName("top")
        val up = Shells.moveFace(body, top, 5.0).orThrow()
        val raised = PI * RADIUS * RADIUS * (HEIGHT + 5.0)
        assertTrue(abs(up.properties.volume - raised) <= raised * EXACT, "raised: ${up.properties.volume}, not $raised")
        val down = Shells.moveFace(up, top, -5.0).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(down).map { it.message })
        val volume = PI * RADIUS * RADIUS * HEIGHT
        assertTrue(abs(down.properties.volume - volume) <= volume * EXACT, "back down: ${down.properties.volume}, not $volume")
    }

    /**
     * Each half of the wall written on a whole turn of its own surface, as the Wabeco file writes a thread's faces: the
     * two surfaces carry on into each other smoothly, but laid end to end they would go round twice and every point of
     * the wall would lie on the wall twice; the halves' rings traced "unpaired" and the file did not open. They stay
     * two faces on their own surfaces, and the solid is whole.
     */
    @Test
    fun halvesEachOnAWholeTurnStayApart() {
        val wholes = file.replace(half(1.0, 100, 12, 0.0), whole(100, 12)).replace(half(-1.0, 200, 15, 0.0), whole(200, 15))
        val body = StepImport.read(wholes).single().body
        assertEquals(4, body.faces.size, "top, bottom and both halves: ${body.faces.map { it.name }}")
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message })
        val volume = PI * RADIUS * RADIUS * HEIGHT
        assertTrue(abs(body.properties.volume - volume) <= volume * MESHED, "the plateau's volume ${body.properties.volume}, not $volume")
    }

    /** A whole turn of the wall as entity [id], round from x = R through y = R, in four rational quarter circles; its points numbered from [points]. */
    private fun whole(points: Int, id: Int): String {
        val w = sqrt(0.5)
        val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        val net = round.flatMapIndexed { i, (x, y) ->
            listOf(0.0, HEIGHT).mapIndexed { j, z -> "#${points + 2 * i + j}=CARTESIAN_POINT('',(${x * RADIUS},${y * RADIUS},$z));" }
        }.joinToString("\n")
        val rows = round.indices.joinToString(",") { i -> "(#${points + 2 * i},#${points + 2 * i + 1})" }
        val weights = round.indices.joinToString(",") { i -> if (i % 2 == 0) "(1.0,1.0)" else "($w,$w)" }
        return net + "\n#$id=(BOUNDED_SURFACE() B_SPLINE_SURFACE(2,1,($rows),.UNSPECIFIED.,.F.,.F.,.F.) " +
            "B_SPLINE_SURFACE_WITH_KNOTS((3,2,2,2,3),(2,2),(0.0,1.0,2.0,3.0,4.0),(0.0,1.0),.UNSPECIFIED.) " +
            "GEOMETRIC_REPRESENTATION_ITEM() RATIONAL_B_SPLINE_SURFACE(($weights)) REPRESENTATION_ITEM('') SURFACE());"
    }

    /**
     * A barrel's top pulled up past where the file ends its bulging wall: the wall runs on along its lines as they
     * leave the top, a cone round the top rim, and comes back as it was when the top goes back down.
     */
    @Test
    fun aBarrelsTopPullsUpPastItsWallAndBack() {
        val bulge = 3.0
        val body = StepImport.read(fileOf(bulge)).single().body
        val volume = body.properties.volume
        val top = FaceName("top")
        val up = Shells.moveFace(body, top, 2.0).orThrow()
        // Along each line of the wall the top leaves inward at slope 2 bulge over the height: a cone's frustum 2 high.
        val narrow = RADIUS - 2.0 * (2.0 * bulge / HEIGHT)
        val frustum = PI * 2.0 / 3.0 * (RADIUS * RADIUS + RADIUS * narrow + narrow * narrow)
        assertEquals(emptyList(), BodyCheck.findings(up).map { it.message })
        val raised = volume + frustum
        assertTrue(abs(up.properties.volume - raised) <= frustum * 1e-6, "raised: ${up.properties.volume}, not $raised")
        val down = Shells.moveFace(up, top, -2.0).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(down).map { it.message })
        assertTrue(abs(down.properties.volume - volume) <= volume * EXACT, "back down: ${down.properties.volume}, not $volume")
    }

    /** The seams between the halves, #28 at x = R and #29 at x = -R: straight up, or bulging out as the wall does. */
    private fun seams(bulge: Double): String = if (bulge == 0.0) {
        "#28=LINE('',#20,#16);\n#29=LINE('',#21,#16);"
    } else {
        listOf(28 to 1.0, 29 to -1.0).joinToString("\n") { (id, x) ->
            val points = listOf(0.0 to RADIUS, HEIGHT / 2 to RADIUS + bulge, HEIGHT to RADIUS).mapIndexed { i, (z, r) ->
                "#${id * 10 + i}=CARTESIAN_POINT('',(${x * r},0.0,$z));"
            }.joinToString("\n")
            "$points\n#$id=B_SPLINE_CURVE_WITH_KNOTS('',2,(#${id * 10},#${id * 10 + 1},#${id * 10 + 2}),.UNSPECIFIED.,.F.,.F.,(3,3),(0.0,1.0),.UNSPECIFIED.);"
        }
    }

    /**
     * Half the wall as entity [id], round from x = R through y = [side] R to x = -R, or back, in two rational quarter
     * circles, straight up the height or bulging [bulge] out at half of it; its points numbered from [points].
     */
    private fun half(side: Double, points: Int, id: Int, bulge: Double): String {
        val w = sqrt(0.5)
        val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0).map { (x, y) -> x * side to y * side }
        // Straight up, or bulging out at half the height, as a barrel's wall: a quadratic along v through the middle row.
        val heights = listOf(0.0 to 1.0) + (if (bulge == 0.0) emptyList() else listOf(HEIGHT / 2 to 1.0 + bulge / RADIUS)) + (HEIGHT to 1.0)
        val rowsUp = heights.size
        val net = round.flatMapIndexed { i, (x, y) ->
            heights.mapIndexed { j, (z, out) ->
                "#${points + rowsUp * i + j}=CARTESIAN_POINT('',(${x * RADIUS * out},${y * RADIUS * out},$z));"
            }
        }.joinToString("\n")
        val row = { i: Int, entry: (Int) -> String -> heights.indices.joinToString(",", "(", ")") { entry(it) } }
        val rows = round.indices.joinToString(",") { i -> row(i) { j -> "#${points + rowsUp * i + j}" } }
        val weights = round.indices.joinToString(",") { i -> row(i) { if (i % 2 == 0) "1.0" else "$w" } }
        val (degreeV, knotsV) = if (bulge == 0.0) 1 to "(2,2)" else 2 to "(3,3)"
        return net + "\n#$id=(BOUNDED_SURFACE() B_SPLINE_SURFACE(2,$degreeV,($rows),.UNSPECIFIED.,.F.,.F.,.F.) " +
            "B_SPLINE_SURFACE_WITH_KNOTS((3,2,3),$knotsV,(0.0,1.0,2.0),(0.0,1.0),.UNSPECIFIED.) " +
            "GEOMETRIC_REPRESENTATION_ITEM() RATIONAL_B_SPLINE_SURFACE(($weights)) REPRESENTATION_ITEM('') SURFACE());"
    }
}
