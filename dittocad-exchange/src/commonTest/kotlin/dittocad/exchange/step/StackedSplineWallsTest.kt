package dittocad.exchange.step

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

private const val RADIUS = 9.0
private const val THICK = 1.0
private const val CLOSE = 1e-6

/**
 * Round shims stacked on one axle, as the RC buggy's: the file writes each one's wall as two rational B-spline halves
 * of one tall wall, from the lowest shim's bottom to the highest's top, each shim's faces a band of it. The collision search
 * could not intersect two of them ("two surfaces meet in too intricate a curve"): a B-spline face was boxed as its whole
 * surface, so shims far apart were met, and two walls of one surface were traced as if they crossed.
 */
class StackedSplineWallsTest {
    @Test
    fun shimsFarApartOnOneWallAreNotMet() {
        val (low, high) = shim(0.0) to shim(29.0)
        assertFalse(low.bounds.overlaps(high.bounds), "the shims' boxes are their own: ${low.bounds} and ${high.bounds}")
        assertTrue(met(low, high) <= CLOSE, "nothing shared")
    }

    @Test
    fun shimsStackedFaceToFaceOnlyTouch() {
        assertTrue(met(shim(0.0), shim(THICK)) <= CLOSE, "touching shims share no volume")
    }

    @Test
    fun shimsSunkHalfIntoEachOtherShareHalfOfOne() {
        val half = PI * RADIUS * RADIUS * THICK / 2
        val shared = met(shim(0.0), shim(THICK / 2))
        assertTrue(abs(shared - half) <= half * CLOSE, "shared $shared, not $half")
    }

    /** The upper shim's file lists its wall's halves the other way round: its wall starts half a turn round, and is the same wall. */
    @Test
    fun aWallLaidFromItsOtherHalfIsTheSameWall() {
        val half = PI * RADIUS * RADIUS * THICK / 2
        val shared = met(shim(0.0), shim(THICK / 2, turned = true))
        assertTrue(abs(shared - half) <= half * CLOSE, "shared $shared, not $half")
    }

    /** The volume [a] and [b] share; never refused. */
    private fun met(a: Body, b: Body): Double = when (val met = Booleans.intersect(a, b)) {
        is Outcome.Done -> if (met.value.isEmpty) 0.0 else MassProperties.of(met.value).volume
        is Outcome.Failed -> fail("refused: ${met.failure}")
    }

    /** A shim from [bottom] up [THICK], its wall a band of one B-spline wall from 0 to 30 high, its halves listed [turned] round. */
    private fun shim(bottom: Double, turned: Boolean = false): Body {
        val top = bottom + THICK
        return StepImport.read(
            """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('stacked shims'),'2;1');
FILE_NAME('stacked shims','2026-11-18T00:00:00',(''),(''),'','','');
FILE_SCHEMA(('AP214'));
ENDSEC;
DATA;
#1=CARTESIAN_POINT('',(0.0,0.0,$bottom));
#2=DIRECTION('',(0.0,0.0,1.0));
#3=DIRECTION('',(1.0,0.0,0.0));
#4=AXIS2_PLACEMENT_3D('',#1,#2,#3);
#5=DIRECTION('',(0.0,0.0,-1.0));
#6=AXIS2_PLACEMENT_3D('',#1,#5,#3);
#7=CARTESIAN_POINT('',(0.0,0.0,$top));
#8=AXIS2_PLACEMENT_3D('',#7,#2,#3);
#10=PLANE('',#6);
#11=PLANE('',#8);
${half(1.0, 100, 12)}
${half(-1.0, 200, 15)}
#13=CIRCLE('',#4,$RADIUS);
#14=CIRCLE('',#8,$RADIUS);
#16=VECTOR('',#2,1.0);
#20=CARTESIAN_POINT('',($RADIUS,0.0,$bottom));
#21=CARTESIAN_POINT('',(-$RADIUS,0.0,$bottom));
#22=CARTESIAN_POINT('',($RADIUS,0.0,$top));
#23=CARTESIAN_POINT('',(-$RADIUS,0.0,$top));
#24=VERTEX_POINT('',#20);
#25=VERTEX_POINT('',#21);
#26=VERTEX_POINT('',#22);
#27=VERTEX_POINT('',#23);
#28=LINE('',#20,#16);
#29=LINE('',#21,#16);
${topology(turned)}""",
        ).single().body
    }

    /** A shim's edges, faces and shell, its wall's halves listed [turned] round, and the file's units and end. */
    private fun topology(turned: Boolean) = """#30=EDGE_CURVE('',#24,#25,#13,.T.);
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
#74=CLOSED_SHELL('',(#70,#71,${if (turned) "#73,#72" else "#72,#73"}));
#75=MANIFOLD_SOLID_BREP('shim',#74);
#60=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#61=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#62=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#60,'distance_accuracy_value','');
#63=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#62)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#60,#61)) REPRESENTATION_CONTEXT('',''));
#64=ADVANCED_BREP_SHAPE_REPRESENTATION('shim',(#75,#4),#63);
ENDSEC;
END-ISO-10303-21;
"""

    /**
     * Half the tall wall as entity [id], round from x = R through y = [side] R to x = -R, or back, in two rational
     * quarter circles, straight up from 0 to 30; its points numbered from [points].
     */
    private fun half(side: Double, points: Int, id: Int): String {
        val w = sqrt(0.5)
        val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0).map { (x, y) -> x * side to y * side }
        val net = round.flatMapIndexed { i, (x, y) ->
            listOf(0.0, WALL).mapIndexed { j, z -> "#${points + 2 * i + j}=CARTESIAN_POINT('',(${x * RADIUS},${y * RADIUS},$z));" }
        }.joinToString("\n")
        val rows = round.indices.joinToString(",") { i -> "(#${points + 2 * i},#${points + 2 * i + 1})" }
        val weights = round.indices.joinToString(",") { i -> if (i % 2 == 0) "(1.0,1.0)" else "($w,$w)" }
        return net + "\n#$id=(BOUNDED_SURFACE() B_SPLINE_SURFACE(2,1,($rows),.UNSPECIFIED.,.F.,.F.,.F.) " +
            "B_SPLINE_SURFACE_WITH_KNOTS((3,2,3),(2,2),(0.0,1.0,2.0),(0.0,1.0),.UNSPECIFIED.) " +
            "GEOMETRIC_REPRESENTATION_ITEM() RATIONAL_B_SPLINE_SURFACE(($weights)) REPRESENTATION_ITEM('') SURFACE());"
    }

    private companion object {
        /** The height of the one wall every shim's is a band of. */
        const val WALL = 30.0
    }
}
