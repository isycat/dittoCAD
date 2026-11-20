package dittocad.exchange.step

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.isWhole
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
 * public RC buggy file, which failed to read for them): the seams are the surface's parameters', not edges, so it is
 * read as one whole face with no loops and no edges, and the solid has its whole volume and meshes. Written out again,
 * the face is bounded by its surface's seams once more, as other systems read it, and reads back as one face.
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
        assertTrue(read.body.faces.single().isWhole && read.body.edges.isEmpty(), "$what: one whole face, no edge")
        val properties = MassProperties.of(read.body)
        assertTrue(abs(properties.volume - volume) <= volume * 1e-9, "$what: ${properties.volume} mm³, $volume")
        assertTrue(abs(properties.area - area) <= area * 1e-9, "$what: ${properties.area} mm², $area")
        val mesh = Tessellator(0.01).mesh(read.body).orThrow()
        assertTrue(mesh.faces.single().triangles.isNotEmpty(), "$what: meshed")
        val again = StepImport.read(StepExport.write("again", listOf(StepSolid("again", read.body)), "2026-11-20T00:00:00")).single()
        assertTrue(again.findings.isEmpty() && again.body.faces.single().isWhole, "$what: written and read again, one whole face")
        assertTrue(abs(MassProperties.of(again.body).volume - volume) <= volume * 1e-9, "$what: written and read again, its volume")
        val drawn = mesh.faces.sumOf { half ->
            half.triangles.toList().chunked(3).sumOf { (a, b, c) ->
                ((half.positions[b] - half.positions[a]) cross (half.positions[c] - half.positions[a])).length / 2
            }
        }
        assertTrue(abs(drawn - area) <= area * 0.02, "$what: its mesh covers $drawn mm² of $area")
    }

    private fun seamBoundBall(): String {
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
        return file("SPHERICAL_SURFACE('',#4,$r)", seam, "#18,#19")
    }

    /** A sphere bound by a half circle from pole to pole, run up and back down: its seam. */
    @Test
    fun aBallBoundOnlyByItsSeamReadsWhole() {
        assertWhole(
            seamBoundBall(),
            4 * PI * RADIUS * RADIUS * RADIUS / 3,
            4 * PI * RADIUS * RADIUS,
            "a ball",
        )
    }

    /**
     * A ball so read is cut as any solid is: a pocket in one side, across its middle, through it, and through its poles.
     * It was held as two halves parted along the great circle through both poles, where a sphere closes to a point and a
     * face on it is not told from the one beside it: 67 of 585 pockets tried over such a ball were refused, "the cut
     * across whole ends inside it" or "a split face's boundary does not close", as a public RC buggy file's bearing
     * balls were. It is held now as the kernel's own turned balls are, no face holding a pole. Each pocket takes what its
     * mirror image takes.
     */
    @Test
    fun aBallBoundOnlyByItsSeamIsCutLikeAnySolid() {
        val pockets = listOf(
            Vec3(-0.4, -0.74, 0.6) to Vec3(0.5, 0.4, 1.0),
            Vec3(-1.0, -0.37, 0.6) to Vec3(0.5, 0.4, 1.0),
            Vec3(-1.2, -0.37, -1.4) to Vec3(0.5, 0.4, 3.0),
            Vec3(-1.4, -0.8, 0.37) to Vec3(3.0, 0.5, 0.4),
            Vec3(0.37, -1.4, -0.6) to Vec3(0.4, 3.0, 0.5),
            // A side through both poles, and one through the equator's start.
            Vec3(0.0, -0.37, 0.6) to Vec3(0.5, 0.4, 1.0),
            Vec3(-0.2, -0.4, -1.4) to Vec3(0.5, 0.4, 3.0),
            Vec3(-1.4, -0.5, 0.74) to Vec3(3.0, 0.5, 0.4),
        )
        assertCutLikeItsMirror(StepImport.read(seamBoundBall()).single().body, pockets)
    }

    /** Each of [pockets] takes of [solid], which a mirror through y leaves as it is, what its mirror image takes. */
    private fun assertCutLikeItsMirror(solid: Body, pockets: List<Pair<Vec3, Vec3>>) {
        val whole = MassProperties.of(solid).volume
        pockets.forEach { (corner, size) ->
            val mirrored = Vec3(corner.x, -corner.y - size.y, corner.z)
            val (taken, mirror) = listOf(corner, mirrored).map { at ->
                val left = Booleans.subtract(solid, Solids.box(size, "pocket", Frame.WORLD.copy(origin = at)).orThrow()).orThrow()
                whole - MassProperties.of(left).volume
            }
            assertTrue(taken > 1e-3 && taken < whole, "a pocket of $size at $corner takes $taken mm³ of $whole")
            assertTrue(abs(taken - mirror) <= 1e-9, "a pocket at $corner takes $taken mm³, its mirror image $mirror")
        }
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

    private fun seamBoundRing(): String {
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
        return file("TOROIDAL_SURFACE('',#4,$major,$minor)", seams, "#20,#21,#22,#23")
    }

    /**
     * A ring so read is cut as any solid is. It was held as two halves parted along two of its tube's circles, each
     * running the whole way round the tube: 42 of 330 pockets tried over such a ring were refused, "a hole of a split
     * face lies in no region" or "no interior point of whole could be classified", as a public RC buggy file's rings
     * were. A cut works on it in the pieces the kernel cuts every whole face in, top and bottom.
     */
    @Test
    fun aRingBoundOnlyByItsSeamsIsCutLikeAnySolid() {
        val pockets = listOf(
            Vec3(-6.5, -1.495, 0.65) to Vec3(1.95, 1.56, 2.15),
            Vec3(-5.2, -1.495, 0.65) to Vec3(1.95, 1.56, 2.15),
            Vec3(5.2, -1.3, -0.69) to Vec3(2.6, 1.95, 1.05),
            Vec3(3.9, 0.2, -3.0) to Vec3(1.95, 1.56, 6.0),
        )
        assertCutLikeItsMirror(StepImport.read(seamBoundRing()).single().body, pockets)
    }

    /** A torus bound by its two seams, the tube's circle and the circle round the axis, each run one way and back. */
    @Test
    fun aRingBoundOnlyByItsSeamsReadsWhole() {
        val volume = 2 * PI * PI * MAJOR * MINOR * MINOR
        assertWhole(seamBoundRing(), volume, 4 * PI * PI * MAJOR * MINOR, "a ring")
    }

    /**
     * A ring so read and cut keeps one face of its torus, round its tube: notched, or cut through. Written, that face
     * goes out as its tiles, each within one span of the torus as every reader takes a face to be, and reads back the same solid.
     */
    @Test
    fun aCutRingIsOneFaceOfItsTorusAndWritesOut() {
        val ring = StepImport.read(seamBoundRing()).single().body
        val tools = listOf(
            Vec3(MAJOR - 0.5, -0.5, MINOR - 0.5) to Vec3(1.0, 1.0, 1.0),
            Vec3(MAJOR - 2 * MINOR, -0.5, -2 * MINOR) to Vec3(4 * MINOR, 1.0, 4 * MINOR),
        )
        tools.forEach { (corner, size) ->
            val cut = Booleans.subtract(ring, Solids.box(size, "tool", Frame.WORLD.copy(origin = corner)).orThrow()).orThrow()
            assertEquals(1, cut.faces.count { it.surface is dittocad.kernel.geometry.Torus }, "cut at $corner: one face of its torus")
            val volume = MassProperties.of(cut).volume
            val again = StepImport.read(StepExport.write("again", listOf(StepSolid("again", cut)), "2026-11-20T00:00:00")).single()
            assertEquals(emptyList(), again.findings, "cut at $corner, written and read again")
            assertTrue(
                abs(MassProperties.of(again.body).volume - volume) <= volume * 1e-9,
                "cut at $corner, written and read again: its volume",
            )
        }
    }
}
