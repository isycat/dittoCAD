package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.construct.TurnedSections
import dittocad.kernel.construct.Twist
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.Direction
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureConversion
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchFeature
import dittocad.model.document.SweepFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.remadeAsFeatures
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A solid read from a file is made again as the features that make it: a prism as a sketch of its section and an
 * extrusion, a solid whose every face turns about one axis as a sketch of its half section and a revolve. The same
 * volume, every face where the file's lay, and what read the file's faces reading the new ones.
 */
class RemadeFromFileTest {
    /** A shaft: a chamfered end, a step down with a rounded foot, a domed end, the axis closing it. */
    private val shaft = ProfileLoop.Path(
        Vec2(0.0, 0.0),
        listOf(
            Segment.LineTo(Vec2(0.0, 9.0)),
            Segment.LineTo(Vec2(1.0, 10.0)),
            Segment.LineTo(Vec2(30.0, 10.0)),
            Segment.LineTo(Vec2(30.0, 7.0)),
            Segment.ArcTo(Vec2(31.0, 6.0), Vec2(31.0, 7.0), true),
            Segment.LineTo(Vec2(60.0, 6.0)),
            Segment.ArcTo(Vec2(66.0, 0.0), Vec2(60.0, 0.0), false),
            Segment.LineTo(Vec2(0.0, 0.0)),
        ),
    )

    /** Stepped shafts, the second step tapering away from the first (a cone whose axis runs against the shaft's). */
    private val tapered = ProfileLoop.Path(
        Vec2(0.0, 0.0),
        listOf(
            Segment.LineTo(Vec2(0.0, 8.0)),
            Segment.LineTo(Vec2(20.0, 8.0)),
            Segment.LineTo(Vec2(20.0, 5.0)),
            Segment.LineTo(Vec2(45.0, 4.0)),
            Segment.LineTo(Vec2(45.0, 0.0)),
            Segment.LineTo(Vec2(0.0, 0.0)),
        ),
    )

    // Tilted and off the origin, as a file places a part of an assembly.
    private val tilted = Frame(Vec3(5.0, -3.0, 12.0), Vec3(0.6, 0.8, 0.0), Vec3(-0.8 * sqrt(0.5), 0.6 * sqrt(0.5), sqrt(0.5)))

    /**
     * The part a file of [body] opens as, its solid alone: what Convert makes again here is the solid as the file has
     * it, chamfers and fillets on it, and the rows that hold them are BlendsAsFeaturesTest's.
     */
    private fun fileOf(body: Body): Part {
        val text = StepExport.write("part", listOf(StepSolid("part", body)), "")
        val part = StepDocuments.read(text, "part.step").document.parts.single()
        return part.copy(features = part.features.filter { it.definition !is BlendFeature })
    }

    private fun turnedFile(loop: ProfileLoop.Path = shaft): Part =
        fileOf(Solids.revolve(Profile(loop), tilted, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2 * PI, "S").orThrow())

    private fun bodyOf(part: Part): Body = Evaluator().evaluate(part).also { evaluation ->
        assertEquals(emptyList(), evaluation.problems)
    }.solids.values.single()

    @Test
    fun aTurnedSolidReadFromAFileIsMadeAgainAsASketchAndARevolveOfItExactly() = listOf(shaft, tapered).forEach { loop ->
        val turnedFile = turnedFile(loop)
        val read = bodyOf(turnedFile)
        val imported = turnedFile.features.single().id
        val remade = assertIs<FeatureConversion.Done>(turnedFile.remadeAsFeatures(imported)).part
        assertIs<RevolveFeature>(remade.feature(imported).definition, "the volume keeps its feature")
        assertEquals(1, remade.features.count { it.definition is SketchFeature }, "its half section, a sketch")
        val made = bodyOf(remade)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(read.faces.size, made.faces.size)
        assertTrue(TurnedSections.matched(read, made, 1e-9).values.all { it != null }, "every face lies where the file's lay")
        assertTrue(abs(read.properties.volume - made.properties.volume) <= 1e-9 * read.properties.volume, "the same volume")
        assertEquals(remade, DocumentFormat.decode(DocumentFormat.encode(Document.of(remade))).parts.single(), "reads back as written")
        assertSized(remade)
    }

    @Test
    fun aFeatureReadingAFaceOfTheFileReadsTheRevolvesFaceThatLiesThere() {
        val turnedFile = turnedFile()
        val read = bodyOf(turnedFile)
        val imported = turnedFile.features.single().id
        // The flat end square to the axis at the chamfered end, opened by a shell.
        val end = read.faces.single { face ->
            (face.surface as? Plane)?.let { abs(it.frame.origin.minus(tilted.origin) dot tilted.x) < 1e-9 } == true
        }
        val shelled = turnedFile.adding(
            "Shell",
            ShellFeature("1 mm", listOf(FaceReference(end.name.value)), listOf(BodyId.of(imported))),
        ).first
        val before = bodyOf(shelled).properties.volume
        val remade = assertIs<FeatureConversion.Done>(shelled.remadeAsFeatures(imported)).part
        val opened = (remade.features.single { it.definition is ShellFeature }.definition as ShellFeature).open.single()
        assertTrue(opened.value != end.name.value && opened.value.startsWith(imported.value), "renamed: $opened")
        assertTrue(abs(before - bodyOf(remade).properties.volume) <= 1e-9 * before, "the shell opens the same end")
    }

    /** A ball of radius 4 about [centre]. */
    private fun ball(centre: Vec3): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(-4.0, 0.0),
                listOf(Segment.ArcTo(Vec2(4.0, 0.0), Vec2(0.0, 0.0), true), Segment.LineTo(Vec2(-4.0, 0.0))),
            ),
        ),
        Frame(centre, Vec3.X, Vec3.Y),
        Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)),
        2 * PI,
        "R",
    ).orThrow()

    @Test
    fun aBoxIsAnExtrusionAndABlockWithABallPressedIntoAnEdgeIsRefusedSayingWhy() {
        val block = fileOf(Solids.box(Vec3(10.0, 20.0, 30.0), "B").orThrow())
        assertIs<ExtrudeFeature>(
            assertIs<FeatureConversion.Done>(block.remadeAsFeatures(block.features.single().id)).part.features.first().definition,
        )
        val dented = fileOf(Booleans.subtract(Solids.box(Vec3(10.0, 20.0, 30.0), "B").orThrow(), ball(Vec3(5.0, 20.0, 30.0))).orThrow())
        val refused = assertIs<FeatureConversion.Refused>(dented.remadeAsFeatures(dented.features.single().id))
        assertTrue(refused.reason.startsWith("no extrusion or revolve makes it, nor one with cuts"), refused.reason)
        assertTrue("F1/" !in refused.reason, "no face's inner name: ${refused.reason}")
    }

    /** A drill [depth] deep of radius [radius] going down from [top], its end [end] after its round wall, closed by the axis. */
    private fun drill(top: Vec3, radius: Double, depth: Double, end: List<Segment>): Body = Solids.revolve(
        Profile(ProfileLoop.Path(Vec2(0.0, 0.0), listOf(Segment.LineTo(Vec2(0.0, radius)), Segment.LineTo(Vec2(depth, radius))) + end)),
        Frame(top, Vec3(0.0, 0.0, -1.0), Vec3.X),
        Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)),
        2 * PI,
        "D",
    ).orThrow()

    // A drill's point: a cone 1.8 long from a 3 mm radius, about the 118 degrees of a twist drill's.
    private fun pointed(depth: Double) = listOf(Segment.LineTo(Vec2(depth + 1.8, 0.0)), Segment.LineTo(Vec2(0.0, 0.0)))

    private fun Part.turnedCuts(): List<RevolveFeature> =
        features.drop(1).mapNotNull { it.definition as? RevolveFeature }.filter { it.operation is Operation.Cut }

    @Test
    fun aBlindHoleWithADrillsPointIsARevolveCuttingTheBlock() {
        val block = Solids.box(Vec3(40.0, 20.0, 10.0), "K").orThrow()
        val remade = remadeExactly(fileOf(Booleans.subtract(block, drill(Vec3(12.0, 10.0, 12.0), 3.0, 8.0, pointed(8.0))).orThrow()))
        assertEquals(1, remade.made().size, "the block, an extrusion")
        assertEquals(1, remade.turnedCuts().size, "the hole, its point and all, one revolve cutting it")
    }

    @Test
    fun aDomedPinAndAPointedPinStandingOnABlockAreRevolvesAddedToIt() {
        val pin = { at: Vec3, end: List<Segment> ->
            Solids.revolve(
                Profile(ProfileLoop.Path(Vec2(0.0, 0.0), listOf(Segment.LineTo(Vec2(0.0, 3.0)), Segment.LineTo(Vec2(5.0, 3.0))) + end)),
                Frame(at, Vec3.Z, Vec3.X),
                Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)),
                2 * PI,
                "N",
            ).orThrow()
        }
        val domed =
            pin(Vec3(10.0, 10.0, 10.0), listOf(Segment.ArcTo(Vec2(8.0, 0.0), Vec2(5.0, 0.0), false), Segment.LineTo(Vec2(0.0, 0.0))))
        val pointed = pin(Vec3(30.0, 10.0, 10.0), listOf(Segment.LineTo(Vec2(9.0, 0.0)), Segment.LineTo(Vec2(0.0, 0.0))))
        val block = Solids.box(Vec3(40.0, 20.0, 10.0), "K").orThrow()
        val remade = remadeExactly(fileOf(Booleans.union(Booleans.union(block, domed).orThrow(), pointed).orThrow()))
        val pins = remade.features.drop(1).mapNotNull { it.definition as? RevolveFeature }
        assertEquals(2, pins.size, "both pins, revolves")
        assertTrue(pins.all { it.operation is Operation.Add }, "added to the block")
    }

    @Test
    fun aHoleDrilledIntoAShaftsSideToAPointIsARevolveCuttingTheShaft() {
        val rod = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(0.0, 8.0)),
                Segment.LineTo(Vec2(40.0, 8.0)),
                Segment.LineTo(Vec2(40.0, 0.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val hole = drill(Vec3(20.0, 0.0, 12.0), 3.0, 14.0, pointed(14.0))
        val remade = remadeExactly(fileOf(Booleans.subtract(turned(rod), hole).orThrow()))
        assertEquals(2, remade.features.count { (it.definition as? RevolveFeature) != null }, "the shaft and the hole")
        assertEquals(1, remade.turnedCuts().size)
    }

    @Test
    fun aBallEndedHoleAndABallPressedIntoAFaceAreRevolvesCuttingTheBlock() {
        val block = Solids.box(Vec3(40.0, 20.0, 10.0), "K").orThrow()
        val ballEnded =
            drill(
                Vec3(30.0, 10.0, 12.0),
                2.5,
                8.0,
                listOf(Segment.ArcTo(Vec2(10.5, 0.0), Vec2(8.0, 0.0), false), Segment.LineTo(Vec2(0.0, 0.0))),
            )
        val cut = Booleans.subtract(Booleans.subtract(block, ballEnded).orThrow(), ball(Vec3(10.0, 10.0, 10.0))).orThrow()
        val remade = remadeExactly(fileOf(cut))
        assertEquals(2, remade.turnedCuts().size, "the hole and the dimple")
    }

    @Test
    fun aShaftTurnedPartOfATurnIsARevolveAsFarRound() =
        listOf(PI to "180 deg", PI / 3 to "60 deg", 1.5 * PI to "270 deg").forEach { (turn, angle) ->
            val part = fileOf(Solids.revolve(Profile(shaft), tilted, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), turn, "H").orThrow())
            val remade = remadeExactly(part)
            val revolve = assertIs<RevolveFeature>(remade.features.single { it.definition !is SketchFeature }.definition)
            assertEquals(angle, revolve.angle)
        }

    @Test
    fun aShaftTurnedPartOfATurnWithAHoleThroughItsFlatIsARevolveThatFarRoundAndACut() {
        val half = Solids.revolve(Profile(shaft), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), PI, "H").orThrow()
        val drill = Solids.cylinder(2.0, 40.0, "D", upright(Vec3(40.0, 0.0, -20.0))).orThrow()
        val remade = remadeExactly(fileOf(Booleans.subtract(half, drill).orThrow()))
        val revolve = assertIs<RevolveFeature>(remade.features.first { it.definition !is SketchFeature }.definition)
        assertEquals("180 deg", revolve.angle)
        assertIs<Operation.Cut>(remade.made().single().operation)
    }

    @Test
    fun aPlateReadFromAFileIsMadeAgainAsASketchAndAnExtrusionOfItExactly() {
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(40.0, 0.0)),
                Segment.LineTo(Vec2(40.0, 15.0)),
                Segment.ArcTo(Vec2(35.0, 20.0), Vec2(35.0, 15.0), true),
                Segment.LineTo(Vec2(0.0, 20.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val hole = ProfileLoop.Round(Vec2(12.0, 10.0), 4.0, counterclockwise = false)
        val file = fileOf(Solids.extrude(Profile(outline, listOf(hole)), tilted, 6.0, "P").orThrow())
        val read = bodyOf(file)
        val plate = file.features.single().id
        val wall = read.faces.first { it.surface is Plane && abs((it.surface as Plane).frame.z dot tilted.z) < 1e-9 }
        val shelled = file.adding("Shell", ShellFeature("1 mm", listOf(FaceReference(wall.name.value)), listOf(BodyId.of(plate)))).first
        val before = bodyOf(shelled).properties.volume
        val remade = assertIs<FeatureConversion.Done>(shelled.remadeAsFeatures(plate)).part
        val extrusion = assertIs<ExtrudeFeature>(remade.feature(plate).definition)
        assertEquals("6 mm", extrusion.distance, "its thickness as plainly as the file gives it")
        assertSized(remade)
        val made = bodyOf(remade.copy(features = remade.features.filter { it.definition !is ShellFeature }))
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertTrue(TurnedSections.matched(read, made, 1e-9).values.all { it != null }, "every face lies where the file's lay")
        assertTrue(abs(read.properties.volume - made.properties.volume) <= 1e-9 * read.properties.volume, "the same volume")
        assertTrue(abs(before - bodyOf(remade).properties.volume) <= 1e-9 * before, "the shell opens the same wall")
    }

    /**
     * [part] made again as features, checked as making the file's solid: every face within [near] of where the file's lay,
     * the same volume.
     */
    private fun remadeExactly(part: Part, near: Double = 1e-9): Part {
        val read = bodyOf(part)
        val remade = when (val conversion = part.remadeAsFeatures(part.features.single().id)) {
            is FeatureConversion.Done -> conversion.part
            is FeatureConversion.Refused -> error(conversion.reason)
        }
        val made = bodyOf(remade)
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertTrue(made.faces.size <= read.faces.size, "no face split in two")
        assertTrue(TurnedSections.matched(read, made, near).values.all { it != null }, "every face lies where the file's lay")
        assertTrue(TurnedSections.matched(made, read, near).values.all { it != null }, "no face the file has not")
        assertTrue(abs(read.properties.volume - made.properties.volume) <= near * read.properties.volume, "the same volume")
        assertEquals(remade, DocumentFormat.decode(DocumentFormat.encode(Document.of(remade))).parts.single(), "reads back as written")
        // Sizes as plain as the solid was drawn where its corners are; irrational corners keep the places they need.
        if (near < ROUNDED) assertSized(remade)
        return remade
    }

    /** Every sketch of [part] held fully by its relations and sizes, each size as plainly as the solid was drawn. */
    private fun assertSized(part: Part) {
        val evaluation = Evaluator().evaluate(part)
        part.features.filter { it.definition is SketchFeature }.forEach { sketch ->
            assertEquals(0, evaluation.sketches.getValue(sketch.id).freedom.count, "${sketch.name} fully held")
            val sizes = (sketch.definition as SketchFeature).sketch.constraints.mapNotNull(::sizeOf)
            assertTrue(sizes.isNotEmpty(), "${sketch.name} has sizes")
            assertTrue(sizes.all { PLAIN.matches(it) }, "${sketch.name}: $sizes")
        }
    }

    private fun sizeOf(constraint: SketchConstraint): String? = when (constraint) {
        is SketchConstraint.HorizontalDistance -> constraint.value
        is SketchConstraint.VerticalDistance -> constraint.value
        is SketchConstraint.Radius -> constraint.value
        is SketchConstraint.CurveGap -> constraint.value
        is SketchConstraint.PointGap -> constraint.value
        else -> null
    }

    private companion object {
        /** A size as a person writes it: whole millimetres or a few places, no digits a double's rounding left. */
        val PLAIN = Regex("""\d+(\.\d{1,4})? mm""")

        /** How near faces lie made again from sizes written in a few places, where the part's corners are irrational. */
        const val ROUNDED = 1e-6
    }

    private fun Part.made(): List<ExtrudeFeature> = features.mapNotNull { it.definition as? ExtrudeFeature }

    private fun upright(origin: Vec3) = Frame(origin, Vec3.X, Vec3.Y)

    private fun turned(loop: ProfileLoop.Path) =
        Solids.revolve(Profile(loop), Frame.WORLD, Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)), 2 * PI, "S").orThrow()

    @Test
    fun aPlateWithABossAndAStepIsThePlateWithEachAddedToItFromItsTop() {
        val plate = Solids.box(Vec3(40.0, 30.0, 5.0), "P").orThrow()
        val boss = Solids.cylinder(6.0, 10.0, "B", upright(Vec3(12.0, 15.0, 5.0))).orThrow()
        val step = Solids.box(Vec3(10.0, 30.0, 3.0), "S", upright(Vec3(30.0, 0.0, 5.0))).orThrow()
        val file = fileOf(Booleans.union(Booleans.union(plate, boss).orThrow(), step).orThrow())
        val extrusions = remadeExactly(file).made()
        // Drawn as a person draws it: the plate, then the step and the boss each from its top down to the plate.
        assertEquals(listOf("5 mm", "3 mm", "10 mm"), extrusions.map { it.distance })
        assertEquals(Operation.NewBody, extrusions.first().operation)
        assertTrue(extrusions.drop(1).all { it.operation is Operation.Add }, "the step and the boss added to the plate")
    }

    @Test
    fun aShaftWithACrossHoleIsARevolveAndACutThroughIt() {
        val drill = Solids.cylinder(2.0, 40.0, "D", Frame(Vec3(10.0, -20.0, 0.0), Vec3.Z, Vec3.X)).orThrow()
        val remade = remadeExactly(fileOf(Booleans.subtract(turned(tapered), drill).orThrow()))
        assertIs<RevolveFeature>(remade.features.first { it.definition !is SketchFeature }.definition)
        val hole = remade.made().single()
        assertIs<Operation.Cut>(hole.operation)
        assertEquals(Extent.ThroughAll(Direction.BOTH), hole.extent)
    }

    @Test
    fun aFlatMilledIntoAShaftsStepIsACutAsDeepAsTheFlat() {
        // Across the first step, 2 mm deep, stopping short of both its ends.
        val cutter = Solids.box(Vec3(10.0, 20.0, 10.0), "C", upright(Vec3(5.0, -10.0, 6.0))).orThrow()
        val flat = remadeExactly(fileOf(Booleans.subtract(turned(tapered), cutter).orThrow())).made().single()
        assertEquals("2 mm", flat.distance)
        assertEquals(Extent.Distance, flat.extent)
    }

    @Test
    fun aBlockWithAHoleAlongItAndAPocketInItsSideIsTheBlockAndAPocketCut() {
        val block = Solids.box(Vec3(40.0, 20.0, 10.0), "K").orThrow()
        val along = Solids.cylinder(3.0, 60.0, "D", Frame(Vec3(-10.0, 10.0, 5.0), Vec3.Y, Vec3.Z)).orThrow()
        val pocket = Solids.box(Vec3(8.0, 4.0, 6.0), "Q", upright(Vec3(26.0, -1.0, 2.0))).orThrow()
        val cut = Booleans.subtract(Booleans.subtract(block, along).orThrow(), pocket).orThrow()
        val extrusions = remadeExactly(fileOf(cut)).made()
        // The block drawn with its hole and run its length, the pocket cut into its side: not slabs with a window in one.
        assertEquals(listOf("40 mm", "3 mm"), extrusions.map { it.distance }, extrusions.toString())
        assertEquals(Operation.NewBody, extrusions.first().operation)
        assertIs<Operation.Cut>(extrusions.last().operation)
    }

    @Test
    fun aDrilledShaftMovedAndTurnedStandsWhereItStoodMadeAgain() {
        val drill = Solids.cylinder(2.0, 40.0, "D", Frame(Vec3(10.0, -20.0, 0.0), Vec3.Z, Vec3.X)).orThrow()
        val file = fileOf(Booleans.subtract(turned(tapered), drill).orThrow())
        val moved = file.updating(file.features.single().id) {
            it.copy(location = listOf("12 mm", "-4 mm", "30 mm"), rotation = listOf("0 deg", "0 deg", "30 deg"))
        }
        val read = bodyOf(moved)
        val made = bodyOf(assertIs<FeatureConversion.Done>(moved.remadeAsFeatures(moved.features.single().id)).part)
        assertTrue(TurnedSections.matched(read, made, 1e-9).values.all { it != null }, "every face where it stood")
        assertTrue(abs(read.properties.volume - made.properties.volume) <= 1e-9 * read.properties.volume, "the same volume")
    }

    @Test
    fun aSolidMadeAgainAsSeveralFeaturesIsOneCompositeThatMovesAndTurnsWhole() {
        val drill = Solids.cylinder(2.0, 40.0, "D", Frame(Vec3(10.0, -20.0, 0.0), Vec3.Z, Vec3.X)).orThrow()
        val plate = Solids.box(Vec3(40.0, 30.0, 5.0), "P").orThrow()
        val boss = Solids.cylinder(6.0, 10.0, "B", upright(Vec3(12.0, 15.0, 5.0))).orThrow()
        listOf(
            Booleans.subtract(turned(tapered), drill).orThrow(),
            Booleans.union(plate, boss).orThrow(),
        ).forEach { solid ->
            val file = fileOf(solid)
            val imported = file.features.single().id
            val remade = assertIs<FeatureConversion.Done>(file.remadeAsFeatures(imported)).part
            val composite = remade.elements.single()
            assertTrue(composite.joined, "Combine children on: the pieces are one volume")
            assertEquals(file.feature(imported).name, composite.name)
            assertEquals(emptyList(), remade.features.filter { it.element != composite.id }, "every feature made is in it")
            // Moved and turned as a person moves the composite: the same solid as the file's, placed the same way.
            val place = { element: dittocad.model.document.Element ->
                element.copy(location = listOf("12 mm", "-4 mm", "30 mm"), rotation = listOf("0 deg", "20 deg", "30 deg"))
            }
            val (held, around) = file.addingElement("held")
            val read = bodyOf(
                held.updating(imported) { it.copy(element = around) }.let { p -> p.copy(elements = p.elements.map(place)) },
            )
            val made = bodyOf(remade.copy(elements = remade.elements.map(place)))
            assertTrue(TurnedSections.matched(read, made, 1e-9).values.all { it != null }, "every face, cuts and bosses too, went with it")
            assertTrue(abs(read.properties.volume - made.properties.volume) <= 1e-9 * read.properties.volume, "the same volume")
        }
    }

    @Test
    fun aSolidMadeAgainAsOneFeatureIsNoComposite() {
        val remade = assertIs<FeatureConversion.Done>(turnedFile().remadeAsFeatures(turnedFile().features.single().id)).part
        assertEquals(emptyList(), remade.elements)
    }

    @Test
    fun aTwistedBarIsRefusedNamingHowManyFacesNoSketchDraws() {
        val bar = Solids.twisted(Profile.rectangle(10.0, 4.0), Frame.WORLD, listOf(Twist(30.0, PI / 2)), "T").orThrow()
        val file = fileOf(bar)
        val refused = assertIs<FeatureConversion.Refused>(file.remadeAsFeatures(file.features.single().id))
        assertEquals(
            "4 faces of it are curved freely, not flat, round, conical, a ball or a ring, and no sketch draws them",
            refused.reason,
        )
    }

    @Test
    fun aLugStandingOutOfAShaftIsAnExtrusionAddedToTheRevolveAsDeepAsItsWallsReach() {
        val rod = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(0.0, 8.0)),
                Segment.LineTo(Vec2(40.0, 8.0)),
                Segment.LineTo(Vec2(40.0, 0.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        val lug = Solids.box(Vec3(6.0, 4.0, 6.0), "L", upright(Vec3(10.0, -2.0, 5.0))).orThrow()
        val drill = Solids.cylinder(1.0, 40.0, "D", upright(Vec3(30.0, 0.0, -20.0))).orThrow()
        val remade = remadeExactly(fileOf(Booleans.subtract(Booleans.union(turned(rod), lug).orThrow(), drill).orThrow()))
        assertIs<RevolveFeature>(remade.features.first { it.definition !is SketchFeature }.definition)
        val (boss, hole) = remade.made()
        assertIs<Operation.Add>(boss.operation)
        assertEquals("4 mm", boss.distance, "from its top into the shaft a whole number of millimetres")
        assertIs<Operation.Cut>(hole.operation)
    }

    @Test
    fun aDomedPinStandingOnAShaftsSideIsARevolveAddedToItFromAWholeMillimetreInside() {
        val rod = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(0.0, 8.0)),
                Segment.LineTo(Vec2(40.0, 8.0)),
                Segment.LineTo(Vec2(40.0, 0.0)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        // Its wall from inside the shaft up to 13 mm from the shaft's axis, its dome to 16 mm.
        val pin = Solids.revolve(
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, 0.0),
                    listOf(
                        Segment.LineTo(Vec2(0.0, 3.0)),
                        Segment.LineTo(Vec2(8.0, 3.0)),
                        Segment.ArcTo(Vec2(11.0, 0.0), Vec2(8.0, 0.0), false),
                        Segment.LineTo(Vec2(0.0, 0.0)),
                    ),
                ),
            ),
            Frame(Vec3(20.0, 0.0, 5.0), Vec3.Z, Vec3.X),
            Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)),
            2 * PI,
            "N",
        ).orThrow()
        val remade = remadeExactly(fileOf(Booleans.union(turned(rod), pin).orThrow()))
        val revolves = remade.features.mapNotNull { it.definition as? RevolveFeature }
        assertEquals(2, revolves.size, "the shaft and the pin")
        assertIs<Operation.Add>(revolves.last().operation)
        val section = remade.features.filter { it.definition is SketchFeature }.last().definition as SketchFeature
        // Its foot, where the pin's wall meets the shaft lowest, 7.42 mm from the axis, carried down to 7 mm.
        assertTrue(section.sketch.points.any { abs(it.x - 7.0) <= 1e-9 || abs(it.y - 7.0) <= 1e-9 }, section.sketch.points.toString())
    }

    /** A solid turned about z through [at] from [corners], (along, radius) pairs closed back to the first. */
    private fun turnedZ(at: Vec3, vararg corners: Pair<Double, Double>): Body = Solids.revolve(
        Profile(
            ProfileLoop.Path(
                Vec2(corners[0].first, corners[0].second),
                corners.drop(1).map { Segment.LineTo(Vec2(it.first, it.second)) } +
                    Segment.LineTo(Vec2(corners[0].first, corners[0].second)),
            ),
        ),
        Frame(at, Vec3.Z, Vec3.X),
        Axis2(Vec2(0.0, 0.0), Vec2(1.0, 0.0)),
        2 * PI,
        "T",
    ).orThrow()

    /** A hexagon [across] wide across its flats, about the origin. */
    private fun hexagon(across: Double): Profile =
        Profile.polygon((0 until 6).map { Vec2(across / sqrt(3.0) * cos(it * PI / 3), across / sqrt(3.0) * sin(it * PI / 3)) })

    @Test
    fun aCapScrewWithAHexagonSocketIsARevolveAndTheSocketCutToItsFloor() {
        val blank = turnedZ(Vec3.ZERO, 0.0 to 0.0, 0.0 to 3.5, 0.5 to 4.0, 30.0 to 4.0, 30.0 to 6.5, 37.5 to 6.5, 38.0 to 6.0, 38.0 to 0.0)
        val socket = Solids.extrude(hexagon(6.0), upright(Vec3(0.0, 0.0, 34.0)), 5.0, "H").orThrow()
        val remade = remadeExactly(fileOf(Booleans.subtract(blank, socket).orThrow()), ROUNDED)
        assertIs<RevolveFeature>(remade.features.first { it.definition !is SketchFeature }.definition)
        val cut = remade.made().single()
        assertIs<Operation.Cut>(cut.operation)
        assertEquals("4 mm", cut.distance, "down to the socket's floor")
        assertEquals(Extent.Distance, cut.extent)
    }

    @Test
    fun aHexagonMilledOnARoundBlankIsTheRevolveAndACutTakingAllRoundTheHexagon() {
        val across = 13.0
        val hex = Solids.extrude(hexagon(across), Frame.WORLD, 6.5, "N").orThrow()
        val k = tan(PI / 6)
        val blank = turnedZ(Vec3.ZERO, 0.0 to 0.0, 0.0 to 6.175, 1.825 * k to 8.0, 6.5 - 1.825 * k to 8.0, 6.5 to 6.175, 6.5 to 0.0)
        val remade = remadeExactly(fileOf(Booleans.intersect(hex, blank).orThrow()), ROUNDED)
        assertIs<RevolveFeature>(remade.features.first { it.definition !is SketchFeature }.definition)
        val cut = remade.made().single()
        assertIs<Operation.Cut>(cut.operation)
        val sketch = remade.features.single { it.definition is SketchFeature && (it.definition as SketchFeature).sketch.curves.size > 6 }
        assertEquals(10, (sketch.definition as SketchFeature).sketch.curves.size, "the hexagon inside a square round the blank")
    }

    @Test
    fun aNutChamferedAtItsCornersIsAHexagonAndATurnedCutAtEachEnd() {
        val hex = Solids.extrude(hexagon(13.0), Frame.WORLD, 6.5, "N").orThrow()
        val k = tan(PI / 6)
        // Chamfer cones wider than the flats at the ends, so each leaves six pieces, one at each corner.
        val chamfer = turnedZ(Vec3.ZERO, 0.0 to 0.0, 0.0 to 6.6, 1.4 * k to 8.0, 6.5 - 1.4 * k to 8.0, 6.5 to 6.6, 6.5 to 0.0)
        val bore = Solids.cylinder(4.0, 10.0, "B", upright(Vec3(0.0, 0.0, -1.0))).orThrow()
        val read = Booleans.subtract(Booleans.intersect(hex, chamfer).orThrow(), bore).orThrow()
        assertEquals(12, read.faces.count { it.surface is dittocad.kernel.geometry.Cone }, "six pieces of each chamfer")
        val remade = remadeExactly(fileOf(read), ROUNDED)
        assertIs<ExtrudeFeature>(remade.features.first { it.definition !is SketchFeature }.definition, "the hexagon with its bore")
        assertEquals(2, remade.turnedCuts().size, "a chamfer ring at each end, each one turn")
        val hexagon = (remade.features.first { it.definition is SketchFeature }.definition as SketchFeature).sketch
        val sizes = hexagon.constraints.mapNotNull(::sizeOf)
        // Drawn about its centre: 13 mm across each pair of flats, each flat 6.5 mm from the centre, the bore's radius.
        assertEquals(listOf("4 mm", "13 mm", "13 mm", "13 mm"), sizes.filter { it != "6.5 mm" }, sizes.toString())
        assertTrue(hexagon.constraints.count { it is SketchConstraint.Equal } == 5, "six sides alike")
    }

    @Test
    fun aRetainingRingWhoseArcsTouchInsideOneAnotherIsItsOutlineExtruded() {
        val mirrored = { p: Vec2 -> Vec2(-p.x, p.y) }
        // An open ring round 6.1 mm with ears: each ear's outer arc touches its corner round from outside it, and the ring's
        // outer arc touches the round into the ear from outside too, all three about one centre 0.425 mm off the bore's.
        val centre = Vec2(0.0, 0.425)
        val bore = Vec2(1.5787961751253765, -5.892147540363316)
        val ear = Vec2(2.484656931219699, -9.272865906690086)
        val earEnd = Vec2(5.598136075935994, -7.874578042605779)
        val corner = Vec2(5.122822107985859, -7.169896105933994)
        val into = Vec2(6.098795987733973, -5.673795987733972)
        val ringStart = Vec2(5.497755223725408, -5.072755223725407)
        val (lineStart, lineEnd) = Vec2(5.783396634154086, -6.634974340273237) to Vec2(5.438221461565745, -6.208717753394728)
        val outline = ProfileLoop.Path(
            bore,
            listOf(
                Segment.LineTo(ear), Segment.ArcTo(earEnd, centre, true), Segment.ArcTo(lineStart, corner, true),
                Segment.LineTo(lineEnd), Segment.ArcTo(ringStart, into, false), Segment.ArcTo(mirrored(ringStart), centre, true),
                Segment.ArcTo(mirrored(lineEnd), mirrored(into), false), Segment.LineTo(mirrored(lineStart)),
                Segment.ArcTo(mirrored(earEnd), mirrored(corner), true), Segment.ArcTo(mirrored(ear), centre, true),
                Segment.LineTo(mirrored(bore)), Segment.ArcTo(bore, Vec2(0.0, 0.0), false),
            ),
        )
        val holes = listOf(-1.0, 1.0).map { side -> ProfileLoop.Round(Vec2(side * 3.6, -6.875), 0.85, counterclockwise = false) }
        val remade = remadeExactly(fileOf(Solids.extrude(Profile(outline, holes), Frame.WORLD, 1.2, "R").orThrow()), ROUNDED)
        assertEquals("1.2 mm", remade.made().single().distance)
    }

    @Test
    fun aWireBentAlongLinesAndArcsIsACircleSweptAlongThem() {
        // A lever's wire 1 mm thick, 3 mm above the ground: along x, a bend of 9 mm round to y, on, a bend of 8 mm back
        // round to x, and on to its end.
        val path = SweepPath(
            Vec3(0.0, 0.0, 3.0),
            listOf(
                PathPiece.LineTo(Vec3(20.0, 0.0, 3.0)),
                PathPiece.ArcTo(Vec3(29.0, 9.0, 3.0), Vec3(20.0, 9.0, 3.0), Vec3.Z),
                PathPiece.LineTo(Vec3(29.0, 24.0, 3.0)),
                PathPiece.ArcTo(Vec3(37.0, 32.0, 3.0), Vec3(37.0, 24.0, 3.0), -Vec3.Z),
                PathPiece.LineTo(Vec3(47.0, 32.0, 3.0)),
            ),
        )
        val wire = Solids.sweep(Profile(ProfileLoop.Round(Vec2(0.0, 0.0), 0.5)), Frame(Vec3(0.0, 0.0, 3.0), Vec3.Y, Vec3.Z), path, "W")
        val remade = remadeExactly(fileOf(wire.orThrow()))
        val swept = remade.features.single { it.definition is SweepFeature }.definition as SweepFeature
        assertEquals(5, (swept.path as PathReference.Curves).curves.size, "three runs and two bends")
    }

    @Test
    fun aCrossRecessIsTheHeadsRevolveAndASlotCutAlongEachArm() {
        val head = turnedZ(Vec3.ZERO, 0.0 to 0.0, 0.0 to 3.5, 3.0 to 3.5, 3.0 to 0.0)
        // Each arm 1 mm wide, its floor 1.5 mm up, its ends sloping out at 45 degrees through the top.
        val arm = Profile.polygon(listOf(Vec2(-1.0, 1.5), Vec2(1.0, 1.5), Vec2(3.5, 4.0), Vec2(-3.5, 4.0)))
        val alongX = Solids.extrude(arm, Frame(Vec3(0.0, 0.5, 0.0), Vec3.X, Vec3.Z), 1.0, "A").orThrow()
        val alongY = Solids.extrude(arm, Frame(Vec3(-0.5, 0.0, 0.0), Vec3.Y, Vec3.Z), 1.0, "B").orThrow()
        val read = Booleans.subtract(Booleans.subtract(head, alongX).orThrow(), alongY).orThrow()
        val remade = remadeExactly(fileOf(read), ROUNDED)
        assertIs<RevolveFeature>(remade.features.first { it.definition !is SketchFeature }.definition)
        val cuts = remade.made()
        assertEquals(2, cuts.size, "a slot along each arm")
        assertTrue(cuts.all { it.operation is Operation.Cut && it.distance == "1 mm" }, cuts.toString())
    }
}
