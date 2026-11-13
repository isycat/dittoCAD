package dittocad.exchange.step

import dittocad.kernel.check.MassProperties
import dittocad.kernel.mesh.Tessellator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val RADIUS = 1.1
private const val MAJOR = 5.0
private const val MINOR = 1.5

/**
 * A ball or a ring written as one face that only seams bound, as an assembly's balls and O-rings come (24 of them in a
 * public RC buggy file, which failed to read for them): the kernel's faces hold no seam, so it holds each as two
 * halves, parted along whole circles, and the solid has its whole volume and meshes.
 */
class WholeSurfaceTest {
    /** A file of one solid, its one face on [surface] bounded by [loop], with [entities] its edges. */
    private fun file(surface: String, entities: String, loop: String, bound: String = "#40=EDGE_LOOP('',($loop));"): String =
        """ISO-10303-21;
HEADER;
FILE_DESCRIPTION(('whole'),'2;1');
FILE_NAME('whole','2026-11-13T00:00:00',(''),(''),'','','');
FILE_SCHEMA(('AP214'));
ENDSEC;
DATA;
#1=CARTESIAN_POINT('',(0.0,0.0,0.0));
#2=DIRECTION('',(0.0,0.0,1.0));
#3=DIRECTION('',(1.0,0.0,0.0));
#4=AXIS2_PLACEMENT_3D('',#1,#2,#3);
#5=$surface;
$entities
$bound
#41=FACE_BOUND('',#40,.T.);
#42=ADVANCED_FACE('whole',(#41),#5,.T.);
#43=CLOSED_SHELL('',(#42));
#44=MANIFOLD_SOLID_BREP('whole',#43);
#53=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));
#54=(NAMED_UNIT(*) PLANE_ANGLE_UNIT() SI_UNIT(${'$'},.RADIAN.));
#55=(NAMED_UNIT(*) SI_UNIT(${'$'},.STERADIAN.) SOLID_ANGLE_UNIT());
#56=UNCERTAINTY_MEASURE_WITH_UNIT(LENGTH_MEASURE(1.0E-7),#53,'distance_accuracy_value','confusion accuracy');
#57=(GEOMETRIC_REPRESENTATION_CONTEXT(3) GLOBAL_UNCERTAINTY_ASSIGNED_CONTEXT((#56)) GLOBAL_UNIT_ASSIGNED_CONTEXT((#53,#54,#55)) REPRESENTATION_CONTEXT('Context #1','3D Context with UNIT and UNCERTAINTY'));
#58=ADVANCED_BREP_SHAPE_REPRESENTATION('whole',(#44,#4),#57);
#59=APPLICATION_CONTEXT('managed model based 3d engineering');
#61=PRODUCT_CONTEXT('',#59,'mechanical');
#62=PRODUCT_DEFINITION_CONTEXT('part definition',#59,'design');
#63=PRODUCT('whole','whole','',(#61));
#65=PRODUCT_DEFINITION_FORMATION('','',#63);
#66=PRODUCT_DEFINITION('design','',#65,#62);
#67=PRODUCT_DEFINITION_SHAPE('','',#66);
#68=SHAPE_DEFINITION_REPRESENTATION(#67,#58);
ENDSEC;
END-ISO-10303-21;
"""

    private fun assertWhole(text: String, volume: Double, area: Double, what: String) {
        val read = StepImport.read(text).single()
        assertEquals(emptyList(), read.findings, what)
        assertEquals(2, read.body.faces.size, "$what: its halves")
        val properties = MassProperties.of(read.body)
        assertTrue(abs(properties.volume - volume) <= volume * 1e-9, "$what: ${properties.volume} mm³, $volume")
        assertTrue(abs(properties.area - area) <= area * 1e-9, "$what: ${properties.area} mm², $area")
        val mesh = Tessellator(0.01).mesh(read.body).orThrow()
        assertEquals(2, mesh.faces.count { it.triangles.isNotEmpty() }, "$what: both halves meshed")
    }

    /** A sphere bound by a half circle from pole to pole, run up and back down: its seam. */
    @Test
    fun aBallBoundOnlyByItsSeamReadsWhole() {
        val r = StepWriter.real(RADIUS)
        val seam = """#10=CARTESIAN_POINT('',(0.0,0.0,-$r));
#11=VERTEX_POINT('',#10);
#12=CARTESIAN_POINT('',(0.0,0.0,$r));
#13=VERTEX_POINT('',#12);
#14=DIRECTION('',(0.0,1.0,0.0));
#15=AXIS2_PLACEMENT_3D('',#1,#14,#3);
#16=CIRCLE('',#15,$r);
#17=EDGE_CURVE('',#11,#13,#16,.T.);
#18=ORIENTED_EDGE('',*,*,#17,.T.);
#19=ORIENTED_EDGE('',*,*,#17,.F.);"""
        assertWhole(
            file("SPHERICAL_SURFACE('',#4,$r)", seam, "#18,#19"),
            4 * PI * RADIUS * RADIUS * RADIUS / 3,
            4 * PI * RADIUS * RADIUS,
            "a ball",
        )
    }

    /** A sphere bound at its north pole alone, by a VERTEX_LOOP, as some writers bound a whole ball. */
    @Test
    fun aBallBoundOnlyAtItsPoleReadsWhole() {
        val r = StepWriter.real(RADIUS)
        val pole = """#10=CARTESIAN_POINT('',(0.0,0.0,$r));
#11=VERTEX_POINT('',#10);"""
        assertWhole(
            file("SPHERICAL_SURFACE('',#4,$r)", pole, "", bound = "#40=VERTEX_LOOP('',#11);"),
            4 * PI * RADIUS * RADIUS * RADIUS / 3,
            4 * PI * RADIUS * RADIUS,
            "a ball bound at its pole",
        )
    }

    /** A torus bound by its two seams, the tube's circle and the circle round the axis, each run one way and back. */
    @Test
    fun aRingBoundOnlyByItsSeamsReadsWhole() {
        val (major, minor, outer) = listOf(MAJOR, MINOR, MAJOR + MINOR).map(StepWriter::real)
        val seams = """#10=CARTESIAN_POINT('',($outer,0.0,0.0));
#11=VERTEX_POINT('',#10);
#12=CARTESIAN_POINT('',($major,0.0,0.0));
#13=DIRECTION('',(0.0,-1.0,0.0));
#14=AXIS2_PLACEMENT_3D('',#12,#13,#3);
#15=CIRCLE('',#14,$minor);
#16=EDGE_CURVE('',#11,#11,#15,.T.);
#17=CIRCLE('',#4,$outer);
#18=EDGE_CURVE('',#11,#11,#17,.T.);
#20=ORIENTED_EDGE('',*,*,#16,.T.);
#21=ORIENTED_EDGE('',*,*,#18,.T.);
#22=ORIENTED_EDGE('',*,*,#16,.F.);
#23=ORIENTED_EDGE('',*,*,#18,.F.);"""
        val volume = 2 * PI * PI * MAJOR * MINOR * MINOR
        assertWhole(file("TOROIDAL_SURFACE('',#4,$major,$minor)", seams, "#20,#21,#22,#23"), volume, 4 * PI * PI * MAJOR * MINOR, "a ring")
    }
}
