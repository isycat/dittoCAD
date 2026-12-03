package dittocad.exchange.step

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A solid written to STEP and read back is the same solid: as many faces, edges and vertices, the same face names, and
 * the same volume and area, to the last bit where its curves are exact and within a ten-billionth where an edge is traced.
 */
class StepRoundTripTest {
    private fun box(x: Double, y: Double, z: Double, at: Vec3 = Vec3.ZERO, name: String = "box") =
        Solids.box(Vec3(x, y, z), name, Frame(at, Vec3.X, Vec3.Y)).orThrow()

    private fun cylinder(radius: Double, height: Double, frame: Frame, name: String) =
        Solids.cylinder(radius, height, name, frame).orThrow()

    private fun polygon(vararg points: Pair<Double, Double>): Profile {
        val corners = points.map { (x, y) -> Vec2(x, y) }
        return Profile(ProfileLoop.Path(corners.first(), corners.drop(1).map(Segment::LineTo) + Segment.LineTo(corners.first())))
    }

    private fun roundTrip(name: String, body: Body, traced: Boolean = false): Body {
        val text = StepExport.write(name, listOf(StepSolid(name, body)), "2026-11-10T00:00:00")
        val read = StepImport.read(text)
        assertEquals(listOf(name), read.map { it.name }, "the solid keeps its name")
        val back = read.single()
        assertEquals(emptyList(), back.findings, "$name reads back as a valid solid")
        val again = back.body
        assertEquals(body.faces.size, again.faces.size, "$name: faces")
        assertEquals(body.edges.size, again.edges.size, "$name: edges")
        assertEquals(body.vertices.size, again.vertices.size, "$name: vertices")
        assertEquals(body.shells.size, again.shells.size, "$name: shells")
        assertEquals(body.faces.map { it.name }.toSet(), again.faces.map { it.name }.toSet(), "$name: face names")
        val (before, after) = MassProperties.of(body) to MassProperties.of(again)
        if (traced) {
            assertTrue(abs(before.volume - after.volume) <= 1e-10 * before.volume, "$name: volume ${before.volume} became ${after.volume}")
        } else {
            assertEquals(before.volume, after.volume, "$name: volume, exactly")
            assertEquals(before.area, after.area, "$name: area, exactly")
        }
        return again
    }

    @Test
    fun aBoxComesBackExactly() {
        roundTrip("block", box(70.0, 40.0, 20.0, Vec3(-3.25, 1.0 / 3.0, 0.1)))
    }

    @Test
    fun aDrilledPlateComesBackExactly() {
        val plate = box(60.0, 40.0, 20.0)
        val drill = cylinder(6.0, 40.0, Frame(Vec3(30.0, 20.0, -10.0), Vec3.X, Vec3.Y), "drill")
        roundTrip("drilled", Booleans.subtract(plate, drill).orThrow())
    }

    @Test
    fun aHollowBoxKeepsItsVoid() {
        val hollow = Booleans.subtract(box(30.0, 30.0, 30.0), box(10.0, 10.0, 10.0, Vec3(10.0, 10.0, 10.0), "void")).orThrow()
        val back = roundTrip("hollow", hollow)
        assertEquals(2, back.shells.size)
        assertEquals(emptyList(), BodyCheck.findings(back))
    }

    /** A STEP solid is connected: a volume in two pieces is written as two solids, the second named as a reader keeps names apart. */
    @Test
    fun aVolumeInTwoPiecesIsTwoSolids() {
        val apart = Booleans.union(box(5.0, 5.0, 5.0), box(5.0, 5.0, 5.0, Vec3(20.0, 0.0, 0.0), "other")).orThrow()
        val read = StepImport.read(StepExport.write("apart", listOf(StepSolid("apart", apart)), "2026-11-10T00:00:00"))
        assertEquals(listOf("apart", "apart#2"), read.map { it.name })
        assertEquals(
            apart.shells.map { shell ->
                apart.faces.filter { it in shell }.map { it.name }
            },
            read.map { solid -> solid.body.faces.map { it.name } },
        )
        assertEquals(MassProperties.of(apart).volume, read.sumOf { MassProperties.of(it.body).volume })
    }

    @Test
    fun crossedCylindersComeBackWithTheirTracedEdges() {
        val upright = cylinder(5.0, 30.0, Frame(Vec3(0.0, 0.0, -15.0), Vec3.X, Vec3.Y), "upright")
        val across = cylinder(3.0, 30.0, Frame(Vec3(-15.0, 1.0, 0.0), Vec3.Y, Vec3.Z), "across")
        roundTrip("crossed", Booleans.union(upright, across).orThrow(), traced = true)
    }

    @Test
    fun turnedSolidsComeBackOnTheirConesAndTori() {
        val yAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val frustum = Solids.revolve(polygon(2.0 to 0.0, 8.0 to 0.0, 4.0 to 10.0, 2.0 to 10.0), Frame.WORLD, yAxis, 2 * PI, "frustum")
        roundTrip("frustum", frustum.orThrow())
        val ring = Solids.revolve(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0)), Frame.WORLD, yAxis, 2 * PI, "ring")
        roundTrip("ring", ring.orThrow())
        val narrowing = Solids.revolve(polygon(2.0 to 0.0, 4.0 to 0.0, 8.0 to 10.0, 2.0 to 10.0), Frame.WORLD, yAxis, PI, "half")
        roundTrip("half", narrowing.orThrow())
    }

    /** A bent pipe: its wall goes round the torus's tube, bounded by the tube's circles at its ends (as robots' and piping files' do). */
    @Test
    fun aBentPipeComesBackWithItsVolume() {
        val yAxis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val bend = Solids.revolve(Profile(ProfileLoop.Round(Vec2(10.0, 0.0), 3.0)), Frame.WORLD, yAxis, PI / 2, "bend").orThrow()
        val volume = PI * 3.0 * 3.0 * 10.0 * PI / 2
        assertTrue(abs(MassProperties.of(bend).volume - volume) <= 1e-9 * volume, "the bend: ${MassProperties.of(bend).volume}, $volume")
        roundTrip("bend", bend)
    }

    /** A solid made for the file alone is made when it is written, once, so no two such are ever held side by side. */
    @Test
    fun eachSolidIsMadeOnceWhenItIsWritten() {
        val made = ArrayList<String>()
        val solids = listOf("one", "two").mapIndexed { index, name ->
            StepSolid(name, { box(1.0, 1.0, 1.0, at = Vec3(index * 2.0, 0.0, 0.0), name = name).also { made += name } })
        }
        assertEquals(emptyList(), made, "nothing made before writing")
        val text = StepExport.write("two", solids, "2026-11-10T00:00:00")
        assertEquals(listOf("one", "two"), made, "each made once, in turn")
        val bodies = listOf("one", "two").mapIndexed { index, name ->
            StepSolid(name, box(1.0, 1.0, 1.0, at = Vec3(index * 2.0, 0.0, 0.0), name = name))
        }
        assertEquals(StepExport.write("two", bodies, "2026-11-10T00:00:00"), text, "written as the bodies themselves are")
    }

    @Test
    fun theFileIsPlainAp242InMillimetres() {
        val text = StepExport.write("block", listOf(StepSolid("block", box(1.0, 2.0, 3.0))), "2026-11-10T00:00:00")
        val file = StepFile.parse(text)
        assertEquals(listOf(StepExport.SCHEMA), file.schemas)
        assertEquals(1, file.ofType("MANIFOLD_SOLID_BREP").size)
        assertEquals(6, file.ofType("ADVANCED_FACE").size)
        assertEquals(1, file.ofType("PRODUCT").size)
        assertTrue(file.ofType("SI_UNIT").any { it.attributes("SI_UNIT")[0] == StepValue.Enumeration("MILLI") })
    }

    @Test
    fun aFileInInchesReadsInMillimetres() {
        val text = StepExport.write("block", listOf(StepSolid("block", box(1.0, 2.0, 3.0))), "2026-11-10T00:00:00")
        val inches = text.replace(
            Regex("""#(\d+)=\(LENGTH_UNIT\(\) NAMED_UNIT\(\*\) SI_UNIT\(\.MILLI\.,\.METRE\.\)\);"""),
            "#$1=(CONVERSION_BASED_UNIT('INCH',#9001) LENGTH_UNIT() NAMED_UNIT(*));\n" +
                "#9001=LENGTH_MEASURE_WITH_UNIT(LENGTH_MEASURE(25.4),#9002);\n#9002=(LENGTH_UNIT() NAMED_UNIT(*) SI_UNIT(.MILLI.,.METRE.));",
        )
        val volume = MassProperties.of(StepImport.read(inches).single().body).volume
        assertTrue(abs(volume - 6.0 * 25.4 * 25.4 * 25.4) <= 1e-9 * volume, "a 1 × 2 × 3 inch block: $volume mm³")
    }

    @Test
    fun namesWithApostrophesAndAccentsSurvive() {
        val name = "Ella's bracket, été"
        val back = StepImport.read(StepExport.write(name, listOf(StepSolid(name, box(1.0, 1.0, 1.0))), "2026-11-10T00:00:00"))
        assertEquals(name, back.single().name)
    }

    /** Some writers name every face and solid "NONE": they read as unnamed, each face named after its solid (337). */
    @Test
    fun aNameOfNoneIsNoName() {
        val text = StepExport.write("block", listOf(StepSolid("block", box(1.0, 2.0, 3.0))), "2026-11-10T00:00:00")
            .replace(Regex("ADVANCED_FACE\\('[^']*'"), "ADVANCED_FACE('NONE'")
            .replace(Regex("MANIFOLD_SOLID_BREP\\('[^']*'"), "MANIFOLD_SOLID_BREP('NONE'")
        val read = StepImport.read(text).single()
        assertTrue(read.body.faces.none { "NONE" in it.name.value }, read.body.faces.map { it.name.value }.toString())
        assertTrue("NONE" !in read.name, read.name)
        assertEquals(6, read.body.faces.map { it.name }.distinct().size)
        assertEquals(emptyList(), read.findings)
    }

    @Test
    fun whatCannotBeReadIsNamed() {
        val text = StepExport.write("block", listOf(StepSolid("block", box(1.0, 2.0, 3.0))), "2026-11-10T00:00:00")
        val read = StepImport.read(text.replaceFirst("=PLANE(", "=SURFACE_REPLICA(")).single()
        val findings = read.findings.map { it.message }
        assertTrue(findings.any { "a face is not read" in it && "surface_replica is not read yet" in it }, findings.toString())
        assertEquals(5, read.body.faces.size, "the other five faces are read")
    }

    @Test
    fun aMalformedSweptFaceIsNamedNotFatal() {
        val text = StepExport.write("block", listOf(StepSolid("block", box(1.0, 2.0, 3.0))), "2026-11-10T00:00:00")
        val read = StepImport.read(text.replaceFirst("=PLANE(", "=SURFACE_OF_LINEAR_EXTRUSION(")).single()
        val findings = read.findings.map { it.message }
        assertTrue(
            findings.any {
                "a face is not read" in it && "surface_of_linear_extrusion with 2 attributes" in it
            },
            findings.toString(),
        )
        assertEquals(5, read.body.faces.size, "the other five faces are read")
    }

    @Test
    fun aMalformedBSplineFaceIsNamedNotFatal() {
        val text = StepExport.write("block", listOf(StepSolid("block", box(1.0, 2.0, 3.0))), "2026-11-10T00:00:00")
        val read = StepImport.read(text.replaceFirst("=PLANE(", "=B_SPLINE_SURFACE_WITH_KNOTS(")).single()
        val findings = read.findings.map { it.message }
        assertTrue(
            findings.any {
                "a face is not read" in it && "b_spline_surface_with_knots with 2 attributes" in it
            },
            findings.toString(),
        )
        assertEquals(5, read.body.faces.size, "the other five faces are read")
    }

    /** A quarter disc whose arc is a rational quadratic B-spline, extruded: its wall a rational B-spline surface. */
    private fun splineSolid(curve: BSplineCurve, end: Vec2): Body {
        val start = Vec2(curve.points.first().x, curve.points.first().y)
        val profile = Profile(
            ProfileLoop.Path(Vec2(0.0, 0.0), listOf(Segment.LineTo(start), Segment.CurveTo(end, curve), Segment.LineTo(Vec2(0.0, 0.0)))),
        )
        return Solids.extrude(profile, Frame.WORLD, 7.0, "spline").orThrow()
    }

    private fun exactSplinesComeBack(body: Body, rational: Boolean) {
        val text = StepExport.write("spline", listOf(StepSolid("spline", body)), "2026-11-12T00:00:00")
        assertTrue("B_SPLINE_SURFACE_WITH_KNOTS" in text && "B_SPLINE_CURVE_WITH_KNOTS" in text, "written as B-splines")
        assertEquals(rational, "RATIONAL_B_SPLINE_SURFACE" in text && "RATIONAL_B_SPLINE_CURVE" in text, "rational as rational")
        val again = roundTrip("spline", body)
        val splines = { b: Body -> b.faces.map { it.surface }.filterIsInstance<BSplineSurface>().toSet() }
        assertEquals(splines(body), splines(again), "the B-spline wall comes back as it was, not refitted")
        assertTrue(splines(body).isNotEmpty())
        val curves = { b: Body -> b.edges.map { it.curve }.filterIsInstance<BSplineCurve>().toSet() }
        assertEquals(curves(body), curves(again), "the B-spline edges come back as they were")
    }

    @Test
    fun aRationalBSplineSolidComesBackExactly() {
        val arc = BSplineCurve(
            2,
            listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
            listOf(Vec3(20.0, 0.0, 0.0), Vec3(20.0, 20.0, 0.0), Vec3(0.0, 20.0, 0.0)),
            listOf(1.0, sqrt(0.5), 1.0),
        )
        exactSplinesComeBack(splineSolid(arc, Vec2(0.0, 20.0)), rational = true)
    }

    @Test
    fun aCubicBSplineSolidComesBackExactly() {
        val cubic = BSplineCurve(
            3,
            listOf(0.0, 0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0, 1.0),
            listOf(Vec3(20.0, 0.0, 0.0), Vec3(21.0, 6.0, 0.0), Vec3(14.0, 11.0, 0.0), Vec3(6.0, 13.0, 0.0), Vec3(0.0, 10.0, 0.0)),
        )
        exactSplinesComeBack(splineSolid(cubic, Vec2(0.0, 10.0)), rational = false)
    }

    @Test
    fun aWholeCylinderIsWrittenWithItsSeam() {
        val body = cylinder(8.0, 20.0, Frame.WORLD, "post")
        val file = StepFile.parse(StepExport.write("post", listOf(StepSolid("post", body)), "2026-11-12T00:00:00"))
        val side = file.ofType("ADVANCED_FACE").single { file[it.attributes("ADVANCED_FACE")[2]].has("CYLINDRICAL_SURFACE") }
        val bounds = side.attributes("ADVANCED_FACE")[1].items()
        assertEquals(1, bounds.size, "one loop round the side")
        val uses = file[file[bounds.single()].attributes()[1]].attributes("EDGE_LOOP")[1].items().map { file[it] }
        assertEquals(4, uses.size, "rim, seam, rim, seam")
        val seam = uses.map { it.attributes("ORIENTED_EDGE")[3] }.groupBy { it }.filterValues { it.size == 2 }.keys.single()
        assertTrue(file[file[seam].attributes("EDGE_CURVE")[3]].has("LINE"), "the seam is a line up the side")
        roundTrip("post", body)
    }
}
