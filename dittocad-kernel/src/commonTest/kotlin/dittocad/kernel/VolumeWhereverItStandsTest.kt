package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A solid as a file writes one, its edges where two faces meet fitted a little off them, measures the same wherever it
 * stands: the faces close only as nearly as the edges do, and what they leave open is not to count against the volume as
 * far as the solid lies from the origin (an RC buggy's ball joint: 2021.40 mm³ at its own origin, 2011.89 in place).
 */
class VolumeWhereverItStandsTest {
    private val exact: Body = Booleans.union(
        Solids.cylinder(MAIN, TALL, "main").orThrow(),
        Solids.cylinder(BRANCH, 2 * MAIN, "branch", Frame(Vec3(0.0, 0.0, TALL / 2), Vec3.Y, Vec3.Z)).orThrow(),
    ).orThrow()

    /** [exact] with each edge where the cylinders meet a chain of chords through points of it, as a writer fits it. */
    private val loose: Body = run {
        val joints = exact.edges.filter { edge -> exact.faces.filter { edge in it.edges }.count { it.surface is Cylinder } == 2 }
        val chords = joints.associateWith { joint ->
            val points = (0..PIECES).map { joint.curve.point(joint.start + (joint.end - joint.start) * it / PIECES) }
            val knots = listOf(0.0) + (0..PIECES).map { it.toDouble() / PIECES } + 1.0
            Edge(BSplineCurve(1, knots, points), 0.0, 1.0, joint.startVertex, joint.endVertex)
        }
        Body(
            exact.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(loop.coedges.map { use -> chords[use.edge]?.let { Coedge(it, use.forward) } ?: use })
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    @Test
    fun aLooseSolidMeasuresTheSameMovedFarOff() {
        val here = MassProperties.of(loose)
        listOf(Vec3(300.0, 0.0, 0.0), Vec3(0.0, -500.0, 200.0), Vec3(2000.0, 2000.0, 2000.0)).forEach { by ->
            val there = MassProperties.of(loose.transformed(Transform.translation(by)))
            val off = abs(there.volume - here.volume) / here.volume
            assertTrue(off <= SAME, "moved by $by it measures ${there.volume} mm³ against ${here.volume}, $off of itself apart")
            val drift = there.centroid.distanceTo(here.centroid + by)
            assertTrue(drift <= SAME * by.length, "its centre moved by $by is ${there.centroid}, $drift mm off ${here.centroid + by}")
        }
    }

    /** What its faces leave open between them and its edges is counted: it measures as the solid it was fitted to. */
    @Test
    fun aLooseSolidMeasuresAsTheSolidItWasFittedTo() {
        val (fitted, was) = MassProperties.of(loose) to MassProperties.of(exact)
        assertTrue(abs(fitted.volume - was.volume) <= FITTED * was.volume, "it measures ${fitted.volume} mm³, fitted to ${was.volume}")
    }

    @Test
    fun anExactSolidMeasuresAsItDid() {
        val pipe = MassProperties.of(
            Solids.cylinder(MAIN, TALL, "pipe").orThrow().transformed(Transform.translation(Vec3(700.0, 0.0, 0.0))),
        )
        assertTrue(abs(pipe.volume - PI * MAIN * MAIN * TALL) <= 1e-9 * pipe.volume, "a cylinder measures ${pipe.volume} mm³")
        assertTrue(pipe.centroid.distanceTo(Vec3(700.0, 0.0, TALL / 2)) <= 1e-9, "its centre is ${pipe.centroid}")
    }
}

private const val MAIN = 10.0
private const val BRANCH = 4.0
private const val TALL = 40.0
private const val PIECES = 64

/** How far apart, as a share, two measures of one solid may be; a centre, as a share of how far it moved. */
private const val SAME = 1e-9

/** How far apart, as a share, a solid fitted with chords and the solid it was fitted to may measure: where chords meet. */
private const val FITTED = 1e-8
