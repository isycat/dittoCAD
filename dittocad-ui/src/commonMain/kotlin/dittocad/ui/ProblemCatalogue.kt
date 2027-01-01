@file:Suppress("LargeClass", "MaxLineLength", "StringLiteralDuplication")

package dittocad.ui

import dittocad.ui.l10n.Strings

/**
 * Every sentence the model and the kernel say when something cannot be made, as English with `{}` where a name or a size
 * stands, each with the message that says it in the language spoken. `ProblemCatalogueTest` fails for a sentence in
 * them that is not here.
 */
internal val PROBLEM_CATALOGUE: List<Pair<String, (Strings, List<String>) -> String>> = listOf(
    "\"{}\" as {} gives it: " to
        { s, a -> s.problemAsGivesIt(a[0], a[1]) },
    "\"{}\" does not cross {}, which it is set to cut: it is left whole" to
        { s, a -> s.problemDoesNotCrossWhichIt(a[0], a[1]) },
    "#{} is past the highest number an instance has" to
        { s, a -> s.problemIsPastTheHighestNumber(a[0]) },
    "rounds that run into each other across {}, whose width changes along it, are not built yet" to
        { s, a -> s.problemRoundsThatRunIntoEachOther(a[0]) },
    "the image has no size" to
        { s, a -> s.problemTheImageHasNoSize() },
    "give it a width or a height above nothing" to
        { s, a -> s.problemGiveItAWidthOrAHeight() },
    "the corner of the walls behind {} and {} does not end on the seam beside it" to
        { s, a -> s.problemTheCornerOfTheWalls(a[0], a[1]) },
    "the face {} offset this far crosses itself" to
        { s, a -> s.problemTheFaceOffsetThisFar(a[0]) },
    "the face {} to offset is not a face of the body" to
        { s, a -> s.problemTheFaceToOffsetIs(a[0]) },
    "the faces beside an edge part past its end" to
        { s, a -> s.problemTheFacesBesideAnEdge() },
    "the faces beside {} are too short for rounds that run into each other across it" to
        { s, a -> s.problemTheFacesBesideAreTooShort(a[0]) },
    "draft it by a smaller angle or about another neutral plane" to
        { s, a -> s.problemDraftItByASmaller() },
    "the fillet the face {} is a strip of is not sound where it is offset to" to
        { s, a -> s.problemTheFilletTheFaceIs(a[0]) },
    "this draft ends the face at a wall the part does not have, which is not built yet" to
        { s, a -> s.problemThisDraftEndsTheFace() },
    "this draft leaves part of the face as it was, which is not built yet" to
        { s, a -> s.problemThisDraftLeavesPartOf() },
    "this draft leaves the part in pieces or closes a hollow in, which is not built yet" to
        { s, a -> s.problemThisDraftLeavesThePart() },
    "{} '{}' is {}, not {}" to
        { s, a -> s.problemIsNot(a[0], a[1], a[2], a[3]) },
    "'{}' is not a number" to
        { s, a -> s.problemIsNotANumber(a[0]) },
    "{}'s formula" to
        { s, a -> s.problemSFormula(a[0]) },
    "{}'s formula '{}' is {}, not a length" to
        { s, a -> s.problemSFormulaIsNotA(a[0], a[1], a[2]) },
    "{}'s formula '{}': {}" to
        { s, a -> s.problemSFormula2(a[0], a[1], a[2]) },
    "{}'s range from '{}' to '{}' is empty" to
        { s, a -> s.problemSRangeFromToIs(a[0], a[1], a[2]) },
    "{}, a face of a pocket that opens into the faces that move, {}: carrying it on through " +
        "them is not built yet" to
        { s, a -> s.problemAFaceOfAPocket(a[0], a[1]) },
    "{}, a face of no area, would need to turn or bend to stay at its corners; that is not " +
        "built yet" to
        { s, a -> s.problemAFaceOfNoArea(a[0]) },
    ", a surface {} and {} from them with its nearest points {} apart" to
        { s, a -> s.problemASurfaceAndFromThem(a[0], a[1], a[2]) },
    ", and {} more like it" to
        { s, a -> s.problemAndMoreLikeIt(a[0]) },
    ", its last steps" to
        { s, a -> s.problemItsLastSteps() },
    ", the nearest point not stopped at {} off" to
        { s, a -> s.problemTheNearestPointNotStopped(a[0]) },
    "{}, where {} stands" to
        { s, a -> s.problemWhereStands(a[0], a[1]) },
    "{}: {} closes to no width" to
        { s, a -> s.problemClosesToNoWidth(a[0], a[1]) },
    "{}: {} meets {}, and a body whose faces merge is not built yet" to
        { s, a -> s.problemMeetsAndABodyWhose(a[0], a[1], a[2]) },
    "{}: compressed by a method that is not read ({})" to
        { s, a -> s.problemCompressedByAMethodThat(a[0], a[1]) },
    "{}: dittoCAD stopped on a fault of its own, not on anything known to be wrong in what you " +
        "made" to
        { s, a -> s.problemDittocadStoppedOnAFault(a[0]) },
    "{}: it leaves nothing of the face inside that edge" to
        { s, a -> s.problemItLeavesNothingOfThe(a[0]) },
    "{}: the edge between {} and {} would cross {}" to
        { s, a -> s.problemTheEdgeBetweenAndWould(a[0], a[1], a[2], a[3]) },
    "{}: with its faces moved, {}" to
        { s, a -> s.problemWithItsFacesMoved(a[0], a[1]) },
    "{}: with its faces moved, {} has passed through another face of the body" to
        { s, a -> s.problemWithItsFacesMovedHas(a[0], a[1]) },
    "; a piece of {} is {} by a ray from {} through {}" to
        { s, a -> s.problemAPieceOfIsBy(a[0], a[1], a[2], a[3]) },
    "; its last two points lie {} apart" to
        { s, a -> s.problemItsLastTwoPointsLie(a[0]) },
    "; where {} meets {}: " to
        { s, a -> s.problemWhereMeets(a[0], a[1]) },
    "a {} of part of a circular edge whose circle meets the body elsewhere too is not built yet" to
        { s, a -> s.problemAOfPartOfA(a[0]) },
    "a B-spline curve of degree {} with {} control points has {} knots" to
        { s, a -> s.problemABSplineCurveOf(a[0], a[1], a[2]) },
    "a B-spline is displaced by no point of it" to
        { s, a -> s.problemABSplineIsDisplaced() },
    "a B-spline of degree {} needs at least {} control points" to
        { s, a -> s.problemABSplineOfDegree(a[0], a[1]) },
    "a B-spline surface has no normal where it closes to a point from every side" to
        { s, a -> s.problemABSplineSurfaceHas() },
    "a B-spline surface's net has {} by {} control points for its knots" to
        { s, a -> s.problemABSplineSurfaceS(a[0], a[1]) },
    "a B-spline's degree is at least 1" to
        { s, a -> s.problemABSplineSDegree() },
    "a B-spline's knots never decrease" to
        { s, a -> s.problemABSplineSKnots() },
    "a B-spline's knots span no parameters" to
        { s, a -> s.problemABSplineSKnots2() },
    "a backlash of {} is not from 0 to under half the pitch, {}" to
        { s, a -> s.problemABacklashOfIsNot(a[0], a[1]) },
    "a ball corner of blends sweeping a {} is not built yet" to
        { s, a -> s.problemABallCornerOfBlends(a[0]) },
    "a ball leaving its sides in the other order is not rolled here yet" to
        { s, a -> s.problemABallLeavingItsSides() },
    "a ball rolling along a blend cutter's side is not built yet" to
        { s, a -> s.problemABallRollingAlongA() },
    "a ball rolling along a chamfer's edge is not built yet" to
        { s, a -> s.problemABallRollingAlongA2() },
    "a ball rolling along a chamfer's end is not built yet" to
        { s, a -> s.problemABallRollingAlongA3() },
    "a ball rolling along another ball's contact is not built yet" to
        { s, a -> s.problemABallRollingAlongAnother() },
    "a ball rolling along two blends' seam is not built yet" to
        { s, a -> s.problemABallRollingAlongTwo() },
    "a binary runs to the end of the file" to
        { s, a -> s.problemABinaryRunsToThe() },
    "a blend and the odd one end apart at their corner" to
        { s, a -> s.problemABlendAndTheOdd() },
    "a blend does not reach the face at its end" to
        { s, a -> s.problemABlendDoesNotReach() },
    "a blend end that misses an edge at its corner is not built yet" to
        { s, a -> s.problemABlendEndThatMisses() },
    "a blend end that passes a face where {} faces meet is not built yet" to
        { s, a -> s.problemABlendEndThatPasses(a[0]) },
    "a blend ending where its edge runs on smoothly into an edge not blended is not built yet" to
        { s, a -> s.problemABlendEndingWhereIts() },
    "a blend ending where the faces it runs between meet smoothly no more is not built yet" to
        { s, a -> s.problemABlendEndingWhereThe() },
    "a blend face's boundary does not close" to
        { s, a -> s.problemABlendFaceSBoundary() },
    "a blend on a curved edge ending where {} faces meet is not built yet" to
        { s, a -> s.problemABlendOnACurved(a[0]) },
    "a blend past pieces of the body that lie side by side along its edge is not built yet" to
        { s, a -> s.problemABlendPastPiecesOf() },
    "a blend rolled on past a corner onto another blend's corner is not built yet" to
        { s, a -> s.problemABlendRolledOnPast() },
    "a blend round an arc of half a turn or more between straight edges is not built yet" to
        { s, a -> s.problemABlendRoundAnArc() },
    "a blend surface does not cross a plane at its corner in one curve" to
        { s, a -> s.problemABlendSurfaceDoesNot() },
    "a blend surface does not cross the face at its corner" to
        { s, a -> s.problemABlendSurfaceDoesNot2() },
    "a blend's boundary does not close" to
        { s, a -> s.problemABlendSBoundaryDoes() },
    "a blend's contact line runs parallel to the plane it must end on" to
        { s, a -> s.problemABlendSContactLine() },
    "a blend's contact misses an edge at its corner" to
        { s, a -> s.problemABlendSContactMisses() },
    "a bore of {} radius does not fit within the roots, at {}" to
        { s, a -> s.problemABoreOfRadiusDoes(a[0], a[1]) },
    "a boundary segment of a mesh could not be followed through its triangles" to
        { s, a -> s.problemABoundarySegmentOfA() },
    "a boundary segment of a mesh was not recovered within {} edge flips" to
        { s, a -> s.problemABoundarySegmentOfA2(a[0]) },
    "a chamfer beside the face does not keep its width" to
        { s, a -> s.problemAChamferBesideTheFace() },
    "a chamfer facet's corners do not lie in one plane" to
        { s, a -> s.problemAChamferFacetSCorners() },
    "a chamfer of no distance removes nothing" to
        { s, a -> s.problemAChamferOfNoDistance() },
    "a chamfer of two distances is not built yet on these edges" to
        { s, a -> s.problemAChamferOfTwoDistances() },
    "a chamfer of two distances is swept only among planes" to
        { s, a -> s.problemAChamferOfTwoDistances2() },
    "a chamfer round an arc of half a turn or more between straight edges is not built yet" to
        { s, a -> s.problemAChamferRoundAnArc() },
    "a chamfer's distance does not fit on a face beside its edge" to
        { s, a -> s.problemAChamferSDistanceDoes() },
    "a chamfer's edge has no direction at a point" to
        { s, a -> s.problemAChamferSEdgeHas() },
    "a chamfer's edge runs along the normal of a face beside it" to
        { s, a -> s.problemAChamferSEdgeRuns() },
    "a chamfer's side passes over two borders in one place" to
        { s, a -> s.problemAChamferSSidePasses() },
    "a circle of radius {} is a point" to
        { s, a -> s.problemACircleOfRadiusIs(a[0]) },
    "a convex and a concave blend on curved edges or of varying radius meeting at a corner are " +
        "not built yet" to
        { s, a -> s.problemAConvexAndAConcave() },
    "a corner patch needs at least three sides" to
        { s, a -> s.problemACornerPatchNeedsAt() },
    "a corner whose faces' offsets no longer meet at one point could not be split in two" to
        { s, a -> s.problemACornerWhoseFacesOffsets() },
    "a curve through the point a surface closes to, where its sides meet in one point, is not " +
        "built yet" to
        { s, a -> s.problemACurveThroughThePoint() },
    "a curve where two surfaces meet does not close or leave its region" to
        { s, a -> s.problemACurveWhereTwoSurfaces() },
    "a cut beside it was not found" to
        { s, a -> s.problemACutBesideItWas() },
    "a cut turned about an axis in it runs from the axis out of the solid more than once, or " +
        "never" to
        { s, a -> s.problemACutTurnedAboutAn() },
    "a cut turned about an axis in it runs out of the solid on a face not round about it" to
        { s, a -> s.problemACutTurnedAboutAn2() },
    "a deflate block of a type that does not exist" to
        { s, a -> s.problemADeflateBlockOfA() },
    "a deflate code that no symbol has" to
        { s, a -> s.problemADeflateCodeThatNo() },
    "a draft's angle lies between nothing and a right angle" to
        { s, a -> s.problemADraftSAngleLies() },
    "a face cut through does not close up again" to
        { s, a -> s.problemAFaceCutThroughDoes() },
    "a face drafted must run along the pull, square to the neutral plane" to
        { s, a -> s.problemAFaceDraftedMustRun() },
    "a face that lies along the neutral plane crosses it nowhere, so has no line to turn about" to
        { s, a -> s.problemAFaceThatLiesAlong() },
    "a face is not read: " to
        { s, a -> s.problemAFaceIsNotRead() },
    "a face its edge lay on was moved until it closed up, so the edge is gone" to
        { s, a -> s.problemAFaceItsEdgeLay() },
    "a face it is the centroid of is not there now" to
        { s, a -> s.problemAFaceItIsThe() },
    "a face of it {}" to
        { s, a -> s.problemAFaceOfIt(a[0]) },
    "a face that runs smoothly into the one moved runs on into one the move would part it " +
        "from: making it anew is not built yet" to
        { s, a -> s.problemAFaceThatRunsSmoothly() },
    "a face turns by less than a right angle" to
        { s, a -> s.problemAFaceTurnsByLess() },
    "a face with {} rings, winding {} times, cannot be meshed yet" to
        { s, a -> s.problemAFaceWithRingsWinding(a[0], a[1]) },
    "a fillet does not come round the odd one at its corner" to
        { s, a -> s.problemAFilletDoesNotCome() },
    "a fillet meets a rolling ball's cap at no one corner" to
        { s, a -> s.problemAFilletMeetsARolling() },
    "a fillet of no radius at an end removes nothing there" to
        { s, a -> s.problemAFilletOfNoRadius() },
    "a fillet of no radius removes nothing" to
        { s, a -> s.problemAFilletOfNoRadius2() },
    "a fillet rolling over the top of {} to its end is not capped there yet: {}" to
        { s, a -> s.problemAFilletRollingOverThe(a[0], a[1]) },
    "a fillet rolling over the top of a wall ending at this corner is not built yet" to
        { s, a -> s.problemAFilletRollingOverThe2() },
    "a fillet rolling over the top of a wall from one face onto another not meeting it along a " +
        "straight edge of a plane is not built yet" to
        { s, a -> s.problemAFilletRollingOverThe3() },
    "a fillet round a closed edge must end at the radius it starts with" to
        { s, a -> s.problemAFilletRoundAClosed() },
    "a fillet round an arc of its own radius that turns half way round or more is not built yet" to
        { s, a -> s.problemAFilletRoundAnArc() },
    "a fillet that passes over a narrow face ends where that face's end is not one face across " +
        "it" to
        { s, a -> s.problemAFilletThatPassesOver() },
    "a fillet whose ball comes to a rim at a point of it already met is not built yet" to
        { s, a -> s.problemAFilletWhoseBallComes() },
    "a fillet whose ball rolls off a face part-way along its edge {} is not built yet" to
        { s, a -> s.problemAFilletWhoseBallRolls(a[0]) },
    "a fillet whose ball rolls over another rolled edge is not built yet" to
        { s, a -> s.problemAFilletWhoseBallRolls2() },
    "a fillet whose ball rolls over more than one rim along an edge is not built yet" to
        { s, a -> s.problemAFilletWhoseBallRolls3() },
    "a fillet whose ball rolls over part of a rim that other stretches split is not built yet" to
        { s, a -> s.problemAFilletWhoseBallRolls4() },
    "a fillet's end cannot be cut square to its edge" to
        { s, a -> s.problemAFilletSEndCannot() },
    "a fillet's radius changes faster along its edge than its balls can follow" to
        { s, a -> s.problemAFilletSRadiusChanges() },
    "a flat face of it meets no other face across its section" to
        { s, a -> s.problemAFlatFaceOfIt() },
    "a gear's module of {} is not more than nothing" to
        { s, a -> s.problemAGearSModuleOf(a[0]) },
    "a gear's width of {} is not more than nothing" to
        { s, a -> s.problemAGearSWidthOf(a[0]) },
    "a helix of {} leans the teeth more than {}" to
        { s, a -> s.problemAHelixOfLeansThe(a[0], a[1]) },
    "a hole of a split face lies in no region" to
        { s, a -> s.problemAHoleOfASplit() },
    "a line of a sweep's path is too short for the corners at its ends to clear its profile" to
        { s, a -> s.problemALineOfASweep() },
    "a line square to the face only spins it in its own plane" to
        { s, a -> s.problemALineSquareToThe() },
    "a loop encloses no area" to
        { s, a -> s.problemALoopEnclosesNoArea() },
    "a mesh of {} within {} of the surface needs about " to
        { s, a -> s.problemAMeshOfWithinOf(a[0], a[1]) },
    "a mesh's triangles did not come back to Delaunay within {} edge flips" to
        { s, a -> s.problemAMeshSTrianglesDid(a[0]) },
    "a move of one face that closes a curved face up or folds it over itself, as one moved in " +
        "by its radius or more, is not built yet" to
        { s, a -> s.problemAMoveOfOneFace() },
    "a move that closes a face up and brings both ends of an edge beside it together is not " +
        "built yet" to
        { s, a -> s.problemAMoveThatClosesA() },
    "a move that closes up a face running smoothly into the faces beside it along {} edges is " +
        "not built yet" to
        { s, a -> s.problemAMoveThatClosesUp(a[0]) },
    "a patch's net cannot be moved to fit its rims" to
        { s, a -> s.problemAPatchSNetCannot() },
    "a path across a B-spline surface is not built yet; it is located by its parameters" to
        { s, a -> s.problemAPathAcrossAB() },
    "a path across an offset surface is not built yet; it is located by its parameters" to
        { s, a -> s.problemAPathAcrossAnOffset() },
    "a piece of a sweep's path has no length" to
        { s, a -> s.problemAPieceOfASweep() },
    "a piece standing out of it has no flat top and walls along one way" to
        { s, a -> s.problemAPieceStandingOutOf() },
    "a piece turned about an axis standing out of it does not run from the axis to one ring at " +
        "its foot" to
        { s, a -> s.problemAPieceTurnedAboutAn() },
    "a piece turned about an axis standing out of it meets it on a face not square to that " +
        "axis, and its wall " to
        { s, a -> s.problemAPieceTurnedAboutAn2() },
    "a place it lies between is not there now" to
        { s, a -> s.problemAPlaceItLiesBetween() },
    "a plane to split by needs a direction square to it" to
        { s, a -> s.problemAPlaneToSplitBy() },
    "a position or size of the drawing is not a finite number" to
        { s, a -> s.problemAPositionOrSizeOf() },
    "a pressure angle of {} is not between 0 and {}" to
        { s, a -> s.problemAPressureAngleOfIs(a[0], a[1]) },
    "a profile shift of {} puts the rack's tip round outside the pitch circle" to
        { s, a -> s.problemAProfileShiftOfPuts(a[0]) },
    "a rack's back of {} is not more than nothing" to
        { s, a -> s.problemARackSBackOf(a[0]) },
    "a rational B-spline has one weight for each control point" to
        { s, a -> s.problemARationalBSplineHas() },
    "a rational B-spline's weights are positive" to
        { s, a -> s.problemARationalBSplineS() },
    "a record ended inside a subtype" to
        { s, a -> s.problemARecordEndedInsideA() },
    "a revolution turns more than nothing and at most a whole turn" to
        { s, a -> s.problemARevolutionTurnsMoreThan() },
    "a revolution's angle, axis or profile is not a finite number" to
        { s, a -> s.problemARevolutionSAngleAxis() },
    "a revolution's profile reaches across the axis it turns about" to
        { s, a -> s.problemARevolutionSProfileReaches() },
    "a rim of {} radius does not reach past the roots, at {}" to
        { s, a -> s.problemARimOfRadiusDoes(a[0], a[1]) },
    "a ruled surface folds back on itself" to
        { s, a -> s.problemARuledSurfaceFolds() },
    "a ruled surface has no normal at its point" to
        { s, a -> s.problemARuledSurfaceHas() },
    "a rolling ball touching four or more faces at one corner of a larger cap is not built yet" to
        { s, a -> s.problemARollingBallTouchingFour() },
    "a round face drafted must run along the pull, its axis square to the neutral plane" to
        { s, a -> s.problemARoundFaceDraftedMust() },
    "a round face that crosses the neutral plane in no circle has none to turn about" to
        { s, a -> s.problemARoundFaceThatCrosses() },
    "a round face that lies along the neutral plane and does not cross it has no line to turn about" to
        { s, a -> s.problemARoundFaceThatLies() },
    "a round face needs a size above nothing" to
        { s, a -> s.problemARoundFaceNeedsA() },
    "a round made anew beside a face it ran smoothly into and no longer would is not built yet" to
        { s, a -> s.problemARoundMadeAnewBeside() },
    "a round over a rib, in pieces, closes up with no face across the rib's top to put back " +
        "there" to
        { s, a -> s.problemARoundOverARib() },
    "a round that crosses others is not resized beside them yet" to
        { s, a -> s.problemARoundThatCrosses() },
    "a round wall of a cut into it runs out of it" to
        { s, a -> s.problemARoundWallOfA() },
    "a round's end is found only on a cylinder, a torus or a pipe" to
        { s, a -> s.problemARoundSEndIs() },
    "a scale of {} turns the volumes inside out or to nothing" to
        { s, a -> s.problemAScaleOfTurnsThe(a[0]) },
    "a seam of blends whose balls run along a {} is not built yet" to
        { s, a -> s.problemASeamOfBlendsWhose(a[0]) },
    "a shell opened through {}, which one face beside it runs smoothly into, cannot yet keep " +
        "its wall " to
        { s, a -> s.problemAShellOpenedThroughWhich(a[0]) },
    "a shell's walls need a thickness" to
        { s, a -> s.problemAShellSWallsNeed() },
    "a shell's walls go inward, outward or both, and it takes neither" to
        { s, a -> s.problemAShellSWallsGo() },
    "a shell whose walls go both inward and outward is not built yet" to
        { s, a -> s.problemAShellWhoseWallsGo() },
    "{} a sketch's regions" to
        { s, a -> s.problemASketchSRegions(a[0]) },
    "{} a sketch's regions or an outline frozen from them" to
        { s, a -> s.problemASketchSRegionsOr(a[0]) },
    "a slab whose sides meet smoothly laid on its walls is not built yet" to
        { s, a -> s.problemASlabWhoseSidesMeet() },
    "a slab under a face with a seam it runs along twice is not built yet" to
        { s, a -> s.problemASlabUnderAFace() },
    "a spiral of centres reaches its axis" to
        { s, a -> s.problemASpiralOfCentresReaches() },
    "a split face has an unpaired ring" to
        { s, a -> s.problemASplitFaceHasAn() },
    "a split face's boundary does not close" to
        { s, a -> s.problemASplitFaceSBoundary() },
    "a stretch of an extrusion of {} has no length" to
        { s, a -> s.problemAStretchOfAnExtrusion(a[0]) },
    "a string runs to the end of the file" to
        { s, a -> s.problemAStringRunsToThe() },
    "a subtype closed that was never opened" to
        { s, a -> s.problemASubtypeClosedThatWas() },
    "a surface coefficient is not finite" to
        { s, a -> s.problemASurfaceCoefficientIsNot() },
    "a sweep round a bend that lies within the circle of an arc of its profile is not built " +
        "yet: " to
        { s, a -> s.problemASweepRoundABend() },
    "a sweep's path bends more tightly than its profile is wide, so the solid would pass " +
        "through itself" to
        { s, a -> s.problemASweepSPathBends() },
    "a sweep's path doubles back on itself" to
        { s, a -> s.problemASweepSPathDoubles() },
    "a sweep's path or profile is not a finite number" to
        { s, a -> s.problemASweepSPathOr() },
    "a sweep's path starts on the plane its profile is drawn on" to
        { s, a -> s.problemASweepSPathStarts() },
    "a zstandard block of a reserved type" to
        { s, a -> s.problemAZstandardBlockOfA() },
    "act on volumes that are there, or restore what made these" to
        { s, a -> s.problemActOnVolumesThatAre() },
    "an arc of a sweep's path is off its circle" to
        { s, a -> s.problemAnArcOfASweep() },
    "an arm parted by a slot is not run on yet" to
        { s, a -> s.problemAnArmPartedByA() },
    "an edge along a {} would be drawn in {} pieces, more than {}" to
        { s, a -> s.problemAnEdgeAlongAWould(a[0], a[1], a[2]) },
    "an edge it runs along is not there any more" to
        { s, a -> s.problemAnEdgeItRunsAlong() },
    "an edge lies {} off {}" to
        { s, a -> s.problemAnEdgeLiesOff(a[0], a[1]) },
    "an edge of a face carried along with one moved beside it cannot follow it" to
        { s, a -> s.problemAnEdgeOfAFace() },
    "an edge to blend is not an edge of the body" to
        { s, a -> s.problemAnEdgeToBlendIs() },
    "an edge to blend is not shared by exactly two faces" to
        { s, a -> s.problemAnEdgeToBlendIs2() },
    "an edge whose corners a move takes past each other could not be given up for one between " +
        "the faces at its ends" to
        { s, a -> s.problemAnEdgeWhoseCornersA() },
    "an edge's offset misses its corners' offsets" to
        { s, a -> s.problemAnEdgeSOffsetMisses() },
    "an extrusion from a face runs its own distance; without end or up to a plane are not " +
        "built for it yet" to
        { s, a -> s.problemAnExtrusionFromAFace() },
    "an extrusion of {} has no thickness" to
        { s, a -> s.problemAnExtrusionOfHasNo(a[0]) },
    "an extrusion without end can cut or intersect, but not make or add a volume: a volume has " +
        "an end" to
        { s, a -> s.problemAnExtrusionWithoutEndCan() },
    "an extrusion's distance or profile is not a finite number" to
        { s, a -> s.problemAnExtrusionSDistanceOr() },
    "an extrusion's stretches or profile are not finite numbers" to
        { s, a -> s.problemAnExtrusionSStretchesOr() },
    "{} and {} belong to one pocket that turns an outside corner between them: " to
        { s, a -> s.problemAndBelongToOnePocket(a[0], a[1]) },
    "{} and {} cannot touch along a line: one must be round" to
        { s, a -> s.problemAndCannotTouchAlongA(a[0], a[1]) },
    "{} and {} meet along no straight edge to turn about" to
        { s, a -> s.problemAndMeetAlongNoStraight(a[0], a[1]) },
    "{} and {} run on smoothly into each other at this edge: no ball rolls between them" to
        { s, a -> s.problemAndRunOnSmoothlyInto(a[0], a[1]) },
    "ask for a size above 0" to
        { s, a -> s.problemAskForASizeAbove() },
    "ask for less, or change what comes before it" to
        { s, a -> s.problemAskForLessOrChange() },
    "at a pressure angle of {} the rack's teeth come to a point" to
        { s, a -> s.problemAtAPressureAngleOf(a[0]) },
    "at a pressure angle of {} the rack's tips come to a point before its full depth" to
        { s, a -> s.problemAtAPressureAngleOf2(a[0]) },
    "blend the edges it runs on into as well: the whole tangent chain" to
        { s, a -> s.problemBlendTheEdgesItRuns() },
    "blends of {} {} at this vertex reach past the end of the edge left sharp" to
        { s, a -> s.problemBlendsOfAtThisVertex(a[0], a[1]) },
    "blends of {} {} meeting at this corner reach past the end of an edge" to
        { s, a -> s.problemBlendsOfMeetingAtThis(a[0], a[1]) },
    "blends on circular edges that end at corners are not built yet: their ends meet the next " +
        "faces on a torus" to
        { s, a -> s.problemBlendsOnCircularEdgesThat() },
    "blends on circular edges where a plane meets a cylinder at a slant are not built yet: " +
        "they sweep a pipe round an ellipse" to
        { s, a -> s.problemBlendsOnCircularEdgesWhere() },
    "blends on edges between two curved faces are not built yet: they sweep a pipe along the " +
        "curve" to
        { s, a -> s.problemBlendsOnEdgesBetweenTwo() },
    "blends on edges where a plane meets a cylinder at a slant are not built yet: they sweep a " +
        "pipe round an ellipse" to
        { s, a -> s.problemBlendsOnEdgesWhereA() },
    "blends on straight edges beside a curved face are not built yet: their corners meet that " +
        "face on a cylinder" to
        { s, a -> s.problemBlendsOnStraightEdgesBeside() },
    "blends rolling across chamfers on curved edges are not built yet" to
        { s, a -> s.problemBlendsRollingAcrossChamfersOn() },
    "bring back what gives the line, or repeat round X, Y or Z" to
        { s, a -> s.problemBringBackWhatGivesThe() },
    "bring it back and this holds again, or unlink this part" to
        { s, a -> s.problemBringItBackAndThis() },
    "bring it back, or unlink the point to keep it where it last lay" to
        { s, a -> s.problemBringItBackOrUnlink() },
    "bring the face back, or pick another" to
        { s, a -> s.problemBringTheFaceBackOr() },
    "bring the face back, or unlink the extrusion to keep its shape where it last was" to
        { s, a -> s.problemBringTheFaceBackOr2() },
    "bring the face back, or unlink the line to keep it where it last lay" to
        { s, a -> s.problemBringTheFaceBackOr3() },
    "bring the face back, or unlink the plane to keep it where it last lay" to
        { s, a -> s.problemBringTheFaceBackOr4() },
    "{} cannot be {}" to
        { s, a -> s.problemCannotBe(a[0], a[1]) },
    "{} cannot be deleted: {}" to
        { s, a -> s.problemCannotBeDeleted(a[0], a[1]) },
    "{} cannot be meshed: " to
        { s, a -> s.problemCannotBeMeshed(a[0]) },
    "{} cannot hold so: {}" to
        { s, a -> s.problemCannotHoldSo(a[0], a[1]) },
    "{} cannot hold together with {}: " to
        { s, a -> s.problemCannotHoldTogetherWith(a[0], a[1]) },
    "{} cannot move so: {}" to
        { s, a -> s.problemCannotMoveSo(a[0], a[1]) },
    "{} cannot turn {}: {}" to
        { s, a -> s.problemCannotTurn(a[0], a[1], a[2]) },
    "carry it along more than nothing and at most the whole path, 1" to
        { s, a -> s.problemCarryItAlongMoreThan() },
    "carrying such a pocket on through the faces that move is not built yet" to
        { s, a -> s.problemCarryingSuchAPocketOn() },
    "chamfers along an open {} are not built yet" to
        { s, a -> s.problemChamfersAlongAnOpenAre(a[0]) },
    "chamfers at a corner whose surfaces do not meet at one point near it are not built yet" to
        { s, a -> s.problemChamfersAtACornerWhose() },
    "chamfers of distance {} meeting at this corner reach past the end of an edge" to
        { s, a -> s.problemChamfersOfDistanceMeetingAt(a[0]) },
    "chamfers of these distances meeting at this corner reach past the end of an edge" to
        { s, a -> s.problemChamfersOfTheseDistancesMeeting() },
    "chamfers on curved edges other than square rims are not built yet: their contacts are " +
        "offset curves on each face" to
        { s, a -> s.problemChamfersOnCurvedEdgesOther() },
    "chamfers whose corner facet narrows to a point on a face beside them are not built yet" to
        { s, a -> s.problemChamfersWhoseCornerFacetNarrows() },
    "change one of them so it no longer builds on the other" to
        { s, a -> s.problemChangeOneOfThemSo() },
    "change or remove one of {}" to
        { s, a -> s.problemChangeOrRemoveOneOf(a[0]) },
    "check its sizes" to
        { s, a -> s.problemCheckItsSizes() },
    "check its sizes and its axis" to
        { s, a -> s.problemCheckItsSizesAndIts() },
    "check its sizes: a square root of a negative size, or one too large to hold, has no value" to
        { s, a -> s.problemCheckItsSizesASquare() },
    "check the sizes it is drawn with: a square root of a negative size, or one too large to " +
        "hold, has no value" to
        { s, a -> s.problemCheckTheSizesItIs() },
    "choose a part to draw" to
        { s, a -> s.problemChooseAPartToDraw() },
    "choose a plane across it" to
        { s, a -> s.problemChooseAPlaneAcrossIt() },
    "choose a plane apart from the profile" to
        { s, a -> s.problemChooseAPlaneApartFrom() },
    "choose another plane, or restore that one" to
        { s, a -> s.problemChooseAnotherPlaneOrRestore() },
    "close a loop of its curves" to
        { s, a -> s.problemCloseALoopOfIts() },
    "closing a loop with the faces between, so a face of that loop does not move" to
        { s, a -> s.problemClosingALoopWithThe() },
    "constrain flat faces, or round faces as concentric, tangent or by their size" to
        { s, a -> s.problemConstrainFlatFacesOrRound() },
    "constraint #{} copies {} points, but not every copy has as many" to
        { s, a -> s.problemConstraintCopiesPointsButNot(a[0], a[1]) },
    "constraint #{} holds {}, a curve a formula draws, to an edge: only a line, a circle, an " +
        "arc or a spline can be" to
        { s, a -> s.problemConstraintHoldsACurveA(a[0], a[1]) },
    "constraint #{} makes a line equal to a circle or an arc" to
        { s, a -> s.problemConstraintMakesALineEqual(a[0]) },
    "constraint #{} offsets a spline from what is not one" to
        { s, a -> s.problemConstraintOffsetsASplineFrom(a[0]) },
    "constraint #{} refers to curve {}, which the sketch does not have" to
        { s, a -> s.problemConstraintRefersToCurveWhich(a[0], a[1]) },
    "constraint #{} touches at a point that does not end its line" to
        { s, a -> s.problemConstraintTouchesAtAPoint(a[0]) },
    "constraint #{} wants {} to be a circle or an arc" to
        { s, a -> s.problemConstraintWantsToBeA(a[0], a[1]) },
    "constraint #{} wants {} to be a line" to
        { s, a -> s.problemConstraintWantsToBeA2(a[0], a[1]) },
    "constraints {} cannot all hold" to
        { s, a -> s.problemConstraintsCannotAllHold(a[0]) },
    "contacts along open centre paths are not built yet" to
        { s, a -> s.problemContactsAlongOpenCentrePaths() },
    "convex and concave chamfers meeting at a corner where the concave one's other face is not " +
        "square to the convex edge are not built yet" to
        { s, a -> s.problemConvexAndConcaveChamfersMeeting() },
    "{} could not be read: " to
        { s, a -> s.problemCouldNotBeRead(a[0]) },
    "count the rows, so that {} in a row by the rows make no more than {}" to
        { s, a -> s.problemCountTheRowsSoThat(a[0], a[1]) },
    "count the source and its copies, 2 or more" to
        { s, a -> s.problemCountTheSourceAndIts() },
    "curves through points where two surfaces touch rather than cross are not built yet" to
        { s, a -> s.problemCurvesThroughPointsWhereTwo() },
    "curves where two surfaces osculate rather than cross are not built yet" to
        { s, a -> s.problemCurvesWhereTwoSurfacesOsculate() },
    "cut again at its new size, the chamfer has a face that was no stretch of it: a chamfer " +
        "that comes to turn another way is not built yet" to
        { s, a -> s.problemCutAgainAtItsNew() },
    "cut again at its new size, the chamfer leaves no whole solid" to
        { s, a -> s.problemCutAgainAtItsNew2() },
    "delete faces the part has, or restore the element that made them" to
        { s, a -> s.problemDeleteFacesThePartHas() },
    "delete the constraint, or draw the point on the plane" to
        { s, a -> s.problemDeleteTheConstraintOrDraw() },
    "depends on itself: it {}" to
        { s, a -> s.problemDependsOnItselfIt(a[0]) },
    "{} does not run along {}, {}" to
        { s, a -> s.problemDoesNotRunAlong(a[0], a[1], a[2]) },
    "draft faces that stand square to the neutral plane" to
        { s, a -> s.problemDraftFacesThatStandSquare() },
    "draft faces that cross the neutral plane, or stand over it" to
        { s, a -> s.problemDraftFacesThatCrossThe() },
    "draft round faces that cross the neutral plane" to
        { s, a -> s.problemDraftRoundFacesThatCross() },
    "draft round faces whose axis is the pull's" to
        { s, a -> s.problemDraftRoundFacesWhoseAxis() },
    "draft the faces the fillet joins, which it follows" to
        { s, a -> s.problemDraftTheFacesTheFillet() },
    "drafting a cone leaning to the pull is not built yet" to
        { s, a -> s.problemDraftingAConeLeaningTo() },
    "drafting a cylinder leaning to the pull is not built yet" to
        { s, a -> s.problemDraftingACylinderLeaningTo() },
    "drafting a {} face is not built yet" to
        { s, a -> s.problemDraftingAFaceIsNot(a[0]) },
    "drafting a fillet's own face is not built yet" to
        { s, a -> s.problemDraftingAFilletsOwnFace() },
    "drafting a torus leaning to the pull is not built yet" to
        { s, a -> s.problemDraftingATorusLeaningTo() },
    "drafting faces that meet smoothly along a {} is not built yet" to
        { s, a -> s.problemDraftingFacesThatMeetSmoothly(a[0]) },
    "drafting faces that stop meeting smoothly along a straight edge is not built yet" to
        { s, a -> s.problemDraftingFacesThatStopMeeting() },
    "drag their points nearer where the constraints put them, or remove one of them" to
        { s, a -> s.problemDragTheirPointsNearerWhere() },
    "draw it again and tie this part to it, or unlink this part" to
        { s, a -> s.problemDrawItAgainAndTie() },
    "draw it on another face" to
        { s, a -> s.problemDrawItOnAnotherFace() },
    "draw it on another face, or on a plane" to
        { s, a -> s.problemDrawItOnAnotherFace2() },
    "draw it on another plane, or restore that one" to
        { s, a -> s.problemDrawItOnAnotherPlane() },
    "draw the profile on a plane through an end of the edges, square to them" to
        { s, a -> s.problemDrawTheProfileOnA() },
    "draw the profile on a plane through an end of the path, square to it" to
        { s, a -> s.problemDrawTheProfileOnA2() },
    "end it with the volume, as cylinder(5.mm, 10.mm), or declare one: val pin by volume(...)" to
        { s, a -> s.problemEndItWithTheVolume() },
    "every test ray from the point grazes an edge or a surface" to
        { s, a -> s.problemEveryTestRayFromThe() },
    "expected {}" to
        { s, a -> s.problemExpected(a[0]) },
    "expected '{}'" to
        { s, a -> s.problemExpected2(a[0]) },
    "expected , or ) but found {}" to
        { s, a -> s.problemExpectedOrButFound(a[0]) },
    "expected a name" to
        { s, a -> s.problemExpectedAName() },
    "expected digits" to
        { s, a -> s.problemExpectedDigits() },
    "extend or cut a face the part has, or restore the element that made this one" to
        { s, a -> s.problemExtendOrCutAFace() },
    "extend or cut it less far" to
        { s, a -> s.problemExtendOrCutItLess() },
    "{} faces meet at one corner of its section, where a solid's faces meet in twos" to
        { s, a -> s.problemFacesMeetAtOneCorner(a[0]) },
    "{} faces of a cut into it meet at one corner" to
        { s, a -> s.problemFacesOfACutInto(a[0]) },
    "faces of it that meet run along no one way, as a cut's or a boss's do" to
        { s, a -> s.problemFacesOfItThatMeet() },
    "faces that meet smoothly moved by different distances are not built yet" to
        { s, a -> s.problemFacesThatMeetSmoothlyMoved() },
    "faces that meet smoothly turn apart at a corner" to
        { s, a -> s.problemFacesThatMeetSmoothlyTurn() },
    "{} failed: " to
        { s, a -> s.problemFailed(a[0]) },
    "fillets at a corner whose balls do not meet in one ball touching all three faces are not " +
        "built yet" to
        { s, a -> s.problemFilletsAtACornerWhose() },
    "fillets of different radii meeting at a corner are not built yet" to
        { s, a -> s.problemFilletsOfDifferentRadiiMeeting() },
    "fillets of varying radius on curved edges or beside curved faces are not built yet" to
        { s, a -> s.problemFilletsOfVaryingRadiusOn() },
    "fillets of varying radius round this path are not built yet" to
        { s, a -> s.problemFilletsOfVaryingRadiusRound() },
    "fillets rolling over the tops of two walls that do not meet at one corner are not built " +
        "yet" to
        { s, a -> s.problemFilletsRollingOverTheTops() },
    "fillets rolling over the tops of {} and {} do not meet in the corner between them" to
        { s, a -> s.problemFilletsRollingOverTheTops2(a[0], a[1]) },
    "fix that one first" to
        { s, a -> s.problemFixThatOneFirst() },
    "fix that sketch first" to
        { s, a -> s.problemFixThatSketchFirst() },
    "fix the sketch's conflict first" to
        { s, a -> s.problemFixTheSketchSConflict() },
    "give it a distance" to
        { s, a -> s.problemGiveItADistance() },
    "give it a distance, or make it cut or intersect" to
        { s, a -> s.problemGiveItADistanceOr() },
    "give it a few degrees" to
        { s, a -> s.problemGiveItAFewDegrees() },
    "give it a number with its unit, as 10 mm or 90 deg" to
        { s, a -> s.problemGiveItANumberWith() },
    "give the walls a thickness" to
        { s, a -> s.problemGiveTheWallsAThickness() },
    "{} has a face ruled between two curves that do not scale alike yet" to
        { s, a -> s.problemHasAFaceRuledBetween(a[0]) },
    "{} has no area, touching its body at points alone: moving it, which grows it, is not " +
        "built yet" to
        { s, a -> s.problemHasNoAreaTouchingIts(a[0]) },
    "{} has no axis to turn about" to
        { s, a -> s.problemHasNoAxisToTurn(a[0]) },
    "{} holds things on the sketch's plane, and point {} is off it" to
        { s, a -> s.problemHoldsThingsOnTheSketch(a[0], a[1]) },
    "{} in {} could not be added together: " to
        { s, a -> s.problemInCouldNotBeAdded(a[0], a[1]) },
    "{} is also a parameter of the document; this part uses its own value" to
        { s, a -> s.problemIsAlsoAParameterOf(a[0]) },
    "{} is an instance of what holds it, or of itself" to
        { s, a -> s.problemIsAnInstanceOfWhat(a[0]) },
    "{} is itself a chamfer, of the edge where a pocket opens into the chamfer {}: " to
        { s, a -> s.problemIsItselfAChamferOf(a[0], a[1]) },
    "{} is laid over {} and is no fillet, so it cannot be laid back over it at another radius" to
        { s, a -> s.problemIsLaidOverAndIs(a[0], a[1]) },
    "{} is no longer in the model, so the curve stays where it was" to
        { s, a -> s.problemIsNoLongerInThe(a[0]) },
    "{} is no longer of the curve's kind" to
        { s, a -> s.problemIsNoLongerOfThe(a[0]) },
    "{} is not built yet" to
        { s, a -> s.problemIsNotBuiltYet(a[0]) },
    "{} is not flat, so it has no axes of its own" to
        { s, a -> s.problemIsNotFlatSoIt(a[0]) },
    "{} is not flat: this holds flat faces" to
        { s, a -> s.problemIsNotFlatThisHolds(a[0]) },
    "{} is not parallel to {}, so no one distance lies between them" to
        { s, a -> s.problemIsNotParallelToSo(a[0], a[1]) },
    "{} is not resized in place yet" to
        { s, a -> s.problemIsNotResizedInPlace(a[0]) },
    "{} is not round: this holds round faces" to
        { s, a -> s.problemIsNotRoundThisHolds(a[0]) },
    "{} is now seen end on, as a point" to
        { s, a -> s.problemIsNowSeenEndOn(a[0]) },
    "is too small to keep a wall under" to
        { s, a -> s.problemIsTooSmallToKeep() },
    "{} it {} is not flat" to
        { s, a -> s.problemItIsNotFlat(a[0], a[1]) },
    "{} it {} is not there" to
        { s, a -> s.problemItIsNotThere(a[0], a[1]) },
    "it could not be computed" to
        { s, a -> s.problemItCouldNotBeComputed() },
    "it has no flat or round face to run along" to
        { s, a -> s.problemItHasNoFlatOr() },
    "it has no round face, so it turns about no axis" to
        { s, a -> s.problemItHasNoRoundFace() },
    "it opens a hole through the solid" to
        { s, a -> s.problemItOpensAHoleThrough() },
    "{} it repeats made nothing to repeat" to
        { s, a -> s.problemItRepeatsMadeNothingTo(a[0]) },
    "it runs along an edge that is neither straight nor round" to
        { s, a -> s.problemItRunsAlongAnEdge() },
    "{} it runs along is not there, or is not solved" to
        { s, a -> s.problemItRunsAlongIsNot(a[0]) },
    "it runs along no edges" to
        { s, a -> s.problemItRunsAlongNoEdges() },
    "{} it runs up to is not flat; {}" to
        { s, a -> s.problemItRunsUpToIs(a[0], a[1]) },
    "{} it runs up to is not there" to
        { s, a -> s.problemItRunsUpToIs2(a[0]) },
    "{} it sweeps could not be solved: " to
        { s, a -> s.problemItSweepsCouldNotBe(a[0]) },
    "{} it sweeps has constraints that cannot all hold" to
        { s, a -> s.problemItSweepsHasConstraintsThat(a[0]) },
    "{} it sweeps is not there, or is suppressed" to
        { s, a -> s.problemItSweepsIsNotThere(a[0]) },
    "it would have to follow that edge as the chamfer moves, which is not built yet" to
        { s, a -> s.problemItWouldHaveToFollow() },
    "its end, where a fillet taken off stopped it" to
        { s, a -> s.problemItsEndWhereAFillet() },
    "its faces cut more than one loop through the axis: it is hollow inside, or more than one " +
        "solid" to
        { s, a -> s.problemItsFacesCutMoreThan() },
    "its faces reach the axis at an odd number of points" to
        { s, a -> s.problemItsFacesReachTheAxis() },
    "its faces turned about the axis make another volume than its own, so a face of it does " +
        "not run all the way round" to
        { s, a -> s.problemItsFacesTurnedAboutThe() },
    "its flat ends lie at {} heights, where a prism has two" to
        { s, a -> s.problemItsFlatEndsLieAt(a[0]) },
    "its flat faces through the axis are not the two sides of one turn" to
        { s, a -> s.problemItsFlatFacesThroughThe() },
    "its three points lie on one line, so they fix no plane" to
        { s, a -> s.problemItsThreePointsLieOn() },
    "keep the profile on one side of the axis" to
        { s, a -> s.problemKeepTheProfileOnOne() },
    "keep the size it had, or move the faces beside it" to
        { s, a -> s.problemKeepTheSizeItHad() },
    "keep the two faces apart, or wait for general surface intersection" to
        { s, a -> s.problemKeepTheTwoFacesApart() },
    "leave each corner another way" to
        { s, a -> s.problemLeaveEachCornerAnotherWay() },
    "link it again" to
        { s, a -> s.problemLinkItAgain() },
    "loop {} of the profile has a piece of zero length or an arc off its circle" to
        { s, a -> s.problemLoopOfTheProfileHas(a[0]) },
    "make a plane the cutting plane" to
        { s, a -> s.problemMakeAPlaneTheCutting() },
    "make a round face tangent to a flat face or to another round face" to
        { s, a -> s.problemMakeARoundFaceTangent() },
    "make a volume in the part" to
        { s, a -> s.problemMakeAVolumeInThe() },
    "make the faces parallel first, with a parallel constraint before this one" to
        { s, a -> s.problemMakeTheFacesParallelFirst() },
    "meets {} in an edge that does not stand out of the body" to
        { s, a -> s.problemMeetsInAnEdgeThat(a[0]) },
    "{} meets {}, which lies on the same surface, {}" to
        { s, a -> s.problemMeetsWhichLiesOnThe(a[0], a[1], a[2]) },
    "meets it at a crease of {} there, which no fillet can roll across" to
        { s, a -> s.problemMeetsItAtACrease(a[0]) },
    "merging edges did not finish within the faces' {} edge uses" to
        { s, a -> s.problemMergingEdgesDidNotFinish(a[0]) },
    "mesh with a coarser chord tolerance" to
        { s, a -> s.problemMeshWithACoarserChord() },
    "move it {} at most" to
        { s, a -> s.problemMoveItAtMost(a[0]) },
    "move it into another sketch, or out on its own" to
        { s, a -> s.problemMoveItIntoAnotherSketch() },
    "move it less" to
        { s, a -> s.problemMoveItLess() },
    "move it less far" to
        { s, a -> s.problemMoveItLessFar() },
    "move it out less far" to
        { s, a -> s.problemMoveItOutLessFar() },
    "move one of them off the line" to
        { s, a -> s.problemMoveOneOfThemOff() },
    "move one off the other's axis first" to
        { s, a -> s.problemMoveOneOffTheOther() },
    "move the operands so they overlap by more than {} or stay apart" to
        { s, a -> s.problemMoveTheOperandsSoThey(a[0]) },
    "move the plane across it, or take it out of what the plane cuts" to
        { s, a -> s.problemMoveThePlaneAcrossIt() },
    "move them apart, or end them at a shared corner" to
        { s, a -> s.problemMoveThemApartOrEnd() },
    "move them apart, or turn Combine children off for the element" to
        { s, a -> s.problemMoveThemApartOrTurn() },
    "move them to meet again, or unlink this part" to
        { s, a -> s.problemMoveThemToMeetAgain() },
    "move that face back until it is there again, or pick another edge" to
        { s, a -> s.problemMoveThatFaceBackUntil() },
    "move {} back until that face is there again, or pick another edge" to
        { s, a -> s.problemMoveBackUntilThatFace(a[0]) },
    "move {} back until the two meet again, or pick another edge" to
        { s, a -> s.problemMoveBackUntilTheTwo(a[0]) },
    "moved as it is, {} has closed up the face beside it, so the edge between them is gone" to
        { s, a -> s.problemMovedAsItIsHasClosed(a[0]) },
    "moved as it is, {} no longer meets {}, so the edge between them is gone" to
        { s, a -> s.problemMovedAsItIsNoLonger(a[0], a[1]) },
    "moved out {}, the walls beside the face lean in and close over all of it before it gets " +
        "there: none of the face is left" to
        { s, a -> s.problemMovedOutTheWallsBeside(a[0]) },
    "moved so, the fillet and the fillets it runs on into go from {} to {}, too large for the " +
        "solid there: " to
        { s, a -> s.problemMovedSoTheFilletAnd(a[0], a[1]) },
    "moving a ball whose fillets do not round three faces meeting at one corner is not built " +
        "yet" to
        { s, a -> s.problemMovingABallWhoseFillets() },
    "moving a face that meets another in a knife edge, the two folding back on each other with " +
        "no angle between " to
        { s, a -> s.problemMovingAFaceThatMeets() },
    "moving a face that meets another smoothly is not built yet" to
        { s, a -> s.problemMovingAFaceThatMeets2() },
    "Newton's method did not settle on it from {} off the surfaces and {} past a border" to
        { s, a -> s.problemNewtonSMethodDidNot(a[0], a[1]) },
    "no cut connects the two rings without crossing a hole" to
        { s, a -> s.problemNoCutConnectsTheTwo() },
    "no edge continues a split face's boundary" to
        { s, a -> s.problemNoEdgeContinuesASplit() },
    "no edge to blend" to
        { s, a -> s.problemNoEdgeToBlend() },
    "no interior point of {} could be classified without touching the other solid's boundary" to
        { s, a -> s.problemNoInteriorPointOfCould(a[0]) },
    "no piece of it there, however short, was proven to bend little" to
        { s, a -> s.problemNoPieceOfItThere() },
    "no place of the parts satisfies them all" to
        { s, a -> s.problemNoPlaceOfTheParts() },
    "no step along it from there, however short, was proven" to
        { s, a -> s.problemNoStepAlongItFrom() },
    "no wall passes between two heights its flat ends lie at" to
        { s, a -> s.problemNoWallPassesBetweenTwo() },
    "none of the edges it {}s is there" to
        { s, a -> s.problemNoneOfTheEdgesIt(a[0]) },
    "none of the faces it drafts is there" to
        { s, a -> s.problemNoneOfTheFacesIt() },
    "none of the faces it opens is there, and it names no volume to hollow" to
        { s, a -> s.problemNoneOfTheFacesIt2() },
    "none of the regions of {} it {} is there any more" to
        { s, a -> s.problemNoneOfTheRegionsOf(a[0], a[1]) },
    "none of the regions of {} it sweeps is there any more" to
        { s, a -> s.problemNoneOfTheRegionsOf2(a[0]) },
    "not a bar bent along lines and arcs: {}" to
        { s, a -> s.problemNotABarBentAlong(a[0]) },
    "not a ShapeManager binary file" to
        { s, a -> s.problemNotAShapemanagerBinaryFile() },
    "not a ZIP archive: its directory's end is missing" to
        { s, a -> s.problemNotAZipArchiveIts() },
    "not a zstandard frame" to
        { s, a -> s.problemNotAZstandardFrame() },
    "offsetting a {} face (a chamfer across a curved edge) is not built yet" to
        { s, a -> s.problemOffsettingAFaceAChamfer(a[0]) },
    "offsetting a smooth edge along a {} is not built yet" to
        { s, a -> s.problemOffsettingASmoothEdgeAlong(a[0]) },
    "offsetting a smooth edge that turns off its circle's plane is not built yet" to
        { s, a -> s.problemOffsettingASmoothEdgeThat() },
    "{} on the axis of {} would lie wholly inside the wider hole" to
        { s, a -> s.problemOnTheAxisOfWould(a[0], a[1]) },
    "{} once {} {}, and goes no further" to
        { s, a -> s.problemOnceAndGoesNoFurther(a[0], a[1], a[2]) },
    "only a fillet comes off this way: {} rounds no edge between two faces" to
        { s, a -> s.problemOnlyAFilletComesOff(a[0]) },
    "only a flat face can be pressed, pulled or extruded from, and {} is curved" to
        { s, a -> s.problemOnlyAFlatFaceCan(a[0]) },
    "only a plane can cut; a line or a point cannot" to
        { s, a -> s.problemOnlyAPlaneCanCut() },
    "open the shell through another face" to
        { s, a -> s.problemOpenTheShellThroughAnother() },
    "or is not flat" to
        { s, a -> s.problemOrIsNotFlat() },
    "{} passes through its profile, so it would run no distance" to
        { s, a -> s.problemPassesThroughItsProfileSo(a[0]) },
    "{} passes through the other solid and was not cut" to
        { s, a -> s.problemPassesThroughTheOtherSolid(a[0]) },
    "pick a face of the model for it in the inspector" to
        { s, a -> s.problemPickAFaceOfThe() },
    "pick a face to open, or a volume" to
        { s, a -> s.problemPickAFaceToOpen() },
    "pick a flat face of the model for it in the inspector" to
        { s, a -> s.problemPickAFlatFaceOf() },
    "pick a flat face of that solid" to
        { s, a -> s.problemPickAFlatFaceOfThat() },
    "pick a flat face, or a plane" to
        { s, a -> s.problemPickAFlatFaceOr() },
    "pick a round face: a hole, a boss or a fillet" to
        { s, a -> s.problemPickARoundFaceA() },
    "pick an edge where two faces meet at an angle" to
        { s, a -> s.problemPickAnEdgeWhereTwo() },
    "pick edges the part has, or restore the elements that made their faces" to
        { s, a -> s.problemPickEdgesThePartHas() },
    "pick faces the part has" to
        { s, a -> s.problemPickFacesThePartHas() },
    "pick inward or outward" to
        { s, a -> s.problemPickInwardOrOutward() },
    "pick inward or outward, one of the two" to
        { s, a -> s.problemPickInwardOrOutwardOne() },
    "pick the edges it runs along" to
        { s, a -> s.problemPickTheEdgesItRuns() },
    "pick the edges it runs along again" to
        { s, a -> s.problemPickTheEdgesItRuns2() },
    "pick the regions again" to
        { s, a -> s.problemPickTheRegionsAgain() },
    "pick the round's edge with it, or use a smaller radius" to
        { s, a -> s.problemPickTheRoundSEdge() },
    "pick two round faces, or origins" to
        { s, a -> s.problemPickTwoRoundFacesOr() },
    "{} points {}, more than the {} one face's mesh may hold" to
        { s, a -> s.problemPointsMoreThanTheOne(a[0], a[1], a[2]) },
    "pulled out, the chamfer {} would gain nothing: what crosses it takes all it would add" to
        { s, a -> s.problemPulledOutTheChamferWould(a[0]) },
    "push it in less far" to
        { s, a -> s.problemPushItInLessFar() },
    "push it in less than {}" to
        { s, a -> s.problemPushItInLessThan(a[0]) },
    "pushed in {}, the face goes right through the solid, which is {} deep there: nothing of " +
        "it is left" to
        { s, a -> s.problemPushedInTheFaceGoes(a[0], a[1]) },
    "pushed in this far the chamfer leaves nothing of {}" to
        { s, a -> s.problemPushedInThisFarThe(a[0]) },
    "pushing in a chamfer that covers only part of its edge is not built yet" to
        { s, a -> s.problemPushingInAChamferThat() },
    "put it on another axis, or remove the narrower hole" to
        { s, a -> s.problemPutItOnAnotherAxis() },
    "{} refers to point {}, which the sketch does not have" to
        { s, a -> s.problemRefersToPointWhichThe(a[0], a[1]) },
    "reflect it in a principal or fixed plane, or give it a scale above nothing" to
        { s, a -> s.problemReflectItInAPrincipal() },
    "remove one of them, or change a size" to
        { s, a -> s.problemRemoveOneOfThemOr() },
    "remove the dimension" to
        { s, a -> s.problemRemoveTheDimension() },
    "remove the view" to
        { s, a -> s.problemRemoveTheView() },
    "remove the view and make it again" to
        { s, a -> s.problemRemoveTheViewAndMake() },
    "rename one of them" to
        { s, a -> s.problemRenameOneOfThem() },
    "repeat a volume that is there, or the element that made it" to
        { s, a -> s.problemRepeatAVolumeThatIs() },
    "repeat an element that makes or acts with a volume" to
        { s, a -> s.problemRepeatAnElementThatMakes() },
    "report it with Report bug / feedback, so it can be fixed; until then, change it or suppress it" to
        { s, a -> s.problemReportItWithReportA() },
    "restore the sketch" to
        { s, a -> s.problemRestoreTheSketch() },
    "rings of a split face do not bound a band" to
        { s, a -> s.problemRingsOfASplitFace() },
    "rotate it about an edge" to
        { s, a -> s.problemRotateItAboutAnEdge() },
    "run it along edges that meet end to end" to
        { s, a -> s.problemRunItAlongEdgesThat() },
    "run it along lines and arcs that meet end to end, or along one circle" to
        { s, a -> s.problemRunItAlongLinesAnd() },
    "run it along straight and round edges" to
        { s, a -> s.problemRunItAlongStraightAnd() },
    "run it along straight lines that meet end to end, one end on the plane its profile is " +
        "drawn on" to
        { s, a -> s.problemRunItAlongStraightLines() },
    "{} runs alongside the extrusion, so it never reaches it" to
        { s, a -> s.problemRunsAlongsideTheExtrusionSo(a[0]) },
    "runs on past the edge's end into the solid there, and would cut a notch into it" to
        { s, a -> s.problemRunsOnPastTheEdge() },
    "scale by more than 0" to
        { s, a -> s.problemScaleByMoreThan() },
    "scale the volumes before they are blended, or scale what they are made from" to
        { s, a -> s.problemScaleTheVolumesBeforeThey() },
    "select at least one edge" to
        { s, a -> s.problemSelectAtLeastOneEdge() },
    "{} shares its axis with {}, so no one way leads to touching" to
        { s, a -> s.problemSharesItsAxisWithSo(a[0], a[1]) },
    "solving constraints {} did not settle from where the sketch is drawn" to
        { s, a -> s.problemSolvingConstraintsDidNotSettle(a[0]) },
    "something stands where the chamfer {} is to be cut again: a move through what stands " +
        "beside a chamfer is not built yet" to
        { s, a -> s.problemSomethingStandsWhereTheChamfer(a[0]) },
    "spread its corners apart" to
        { s, a -> s.problemSpreadItsCornersApart() },
    "spread the change in radius over a longer edge" to
        { s, a -> s.problemSpreadTheChangeInRadius() },
    "spread them over the whole path, or less of it" to
        { s, a -> s.problemSpreadThemOverTheWhole() },
    "{} stands on the chamfer {}: pushing a chamfer in under what stands on it is not built yet" to
        { s, a -> s.problemStandsOnTheChamferPushing(a[0], a[1]) },
    "start the curve a little way off the axis, or join it to the axis by a line" to
        { s, a -> s.problemStartTheCurveALittle() },
    "sweeping {} is not built yet" to
        { s, a -> s.problemSweepingIsNotBuiltYet(a[0]) },
    "sweeping along a closed path that brings its profile back turned is not built yet" to
        { s, a -> s.problemSweepingAlongAClosedPath() },
    "taking off this fillet is not built yet: {}" to
        { s, a -> s.problemTakingOffThisFilletIs(a[0]) },
    "the rim round over a fillet does not roll on round it to the next one" to
        { s, a -> s.problemTheRimRoundOverA() },
    "the slab would part the face {} from one it runs on into smoothly" to
        { s, a -> s.problemTheSlabWouldPart(a[0]) },
    "the {} {} '{}' is not {}" to
        { s, a -> s.problemTheIsNot(a[0], a[1], a[2], a[3]) },
    "the {} cannot be made at this size: without it, the faces beside it do not meet" to
        { s, a -> s.problemTheCannotBeMadeAt(a[0]) },
    "the {} cannot be carried round the arc between {} and {}" to
        { s, a -> s.problemTheCannotBeCarriedRound(a[0], a[1], a[2]) },
    "the {} does not fit along this edge: it would leave the edge as it is" to
        { s, a -> s.problemTheDoesNotFitAlong(a[0]) },
    "the {} does not fit on {}: the blend's edge there runs into another part of the face's " +
        "boundary" to
        { s, a -> s.problemTheDoesNotFitOn(a[0], a[1]) },
    "the {} face sides meeting at the edge from {} to {} do not pair into closed shells" to
        { s, a -> s.problemTheFaceSidesMeetingAt(a[0], a[1], a[2]) },
    "the {} is too large for the faces at this corner: the blend runs past the edge it would " +
        "end on" to
        { s, a -> s.problemTheIsTooLargeFor(a[0]) },
    "the two fillets do not fit across the rib between them, {} wide" to
        { s, a -> s.problemTheTwoFilletsDoNot(a[0]) },
    "the two fillets do not fit across the rib between them" to
        { s, a -> s.problemTheTwoFilletsDoNot2() },
    "use a radius of {} or less" to
        { s, a -> s.problemUseARadiusOf(a[0]) },
    "the {} is too large for these edges: it runs past {} edges beside it" to
        { s, a -> s.problemTheIsTooLargeFor2(a[0], a[1]) },
    "the {} is too large for this edge: its two ends would pass each other" to
        { s, a -> s.problemTheIsTooLargeFor3(a[0]) },
    "the {} leaves nothing of an edge between the corners at its ends" to
        { s, a -> s.problemTheLeavesNothingOfAn(a[0]) },
    "the {} leaves nothing of the volume" to
        { s, a -> s.problemTheLeavesNothingOfThe(a[0]) },
    "the {} of {} is larger than the radius of {} of the edge between {} and " to
        { s, a -> s.problemTheOfIsLargerThan(a[0], a[1], a[2], a[3]) },
    "the {} of {} is larger than the radius of {} that the edge between {} " to
        { s, a -> s.problemTheOfIsLargerThan2(a[0], a[1], a[2], a[3]) },
    "the {} of {} is too large for the edge between {} and {}: its edge on " to
        { s, a -> s.problemTheOfIsTooLarge(a[0], a[1], a[2], a[3]) },
    "the {} of {} is too large for these edges: the blend would reach {} outside the part" to
        { s, a -> s.problemTheOfIsTooLarge2(a[0], a[1], a[2]) },
    "the {} of the edge between {} and {} cut away as one piece " to
        { s, a -> s.problemTheOfTheEdgeBetween(a[0], a[1], a[2]) },
    "the {} produced an invalid solid: " to
        { s, a -> s.problemTheProducedAnInvalidSolid(a[0]) },
    "the {}'s sections either side of where its edges run on into each other part, where the " +
        "face beside " to
        { s, a -> s.problemTheSSectionsEitherSide(a[0]) },
    "the angle '{}' turns it {}" to
        { s, a -> s.problemTheAngleTurnsIt(a[0], a[1]) },
    "the arc sweeps a torus that passes through itself" to
        { s, a -> s.problemTheArcSweepsATorus() },
    "the blend produced an invalid solid: " to
        { s, a -> s.problemTheBlendProducedAnInvalid() },
    "the body encloses a volume of {}" to
        { s, a -> s.problemTheBodyEnclosesAVolume(a[0]) },
    "the body moved in round it and out through the opened face is not built" to
        { s, a -> s.problemTheBodyMovedInRound() },
    "the boundary of {} crosses itself where the face is laid flat to be meshed" to
        { s, a -> s.problemTheBoundaryOfCrossesItself(a[0]) },
    "the chamfer cannot be carried on past the seam between {} and {}" to
        { s, a -> s.problemTheChamferCannotBeCarried(a[0], a[1]) },
    "the composite element \"{}\" could not act with its volume: " to
        { s, a -> s.problemTheCompositeElementCouldNot(a[0]) },
    "the concave fillet cannot reach over the convex one at their corner" to
        { s, a -> s.problemTheConcaveFilletCannotReach() },
    "the concave fillet's wall contact misses the edge at its corner" to
        { s, a -> s.problemTheConcaveFilletSWall() },
    "the construction it is tied to is not there now" to
        { s, a -> s.problemTheConstructionItIsTied() },
    "the construction line {} turns about is not there" to
        { s, a -> s.problemTheConstructionLineTurnsAbout(a[0]) },
    "the construction plane it is drawn on is not there" to
        { s, a -> s.problemTheConstructionPlaneItIs() },
    "the corner a shell's walls make at the edge of {} and {} is not built yet" to
        { s, a -> s.problemTheCornerAShellS(a[0], a[1]) },
    "the count '{}' is not a whole number from 2 to {}" to
        { s, a -> s.problemTheCountIsNotA(a[0], a[1]) },
    "the count across '{}' is not a whole number from 1 to {}" to
        { s, a -> s.problemTheCountAcrossIsNot(a[0], a[1]) },
    "the curve two surfaces meet along between two known ends was lost on the way" to
        { s, a -> s.problemTheCurveTwoSurfacesMeet() },
    "the curve where two surfaces cross at {} was lost: " to
        { s, a -> s.problemTheCurveWhereTwoSurfaces(a[0]) },
    "the curve where two surfaces cross was lost: the steps following it ran off to no number" to
        { s, a -> s.problemTheCurveWhereTwoSurfacesRanOff() },
    "the curves of {} it runs along do not meet end to end in one path" to
        { s, a -> s.problemTheCurvesOfItRuns(a[0]) },
    "the cut across {} ends inside it" to
        { s, a -> s.problemTheCutAcrossEndsInside(a[0]) },
    "the distance {} is longer than the path, {}" to
        { s, a -> s.problemTheDistanceIsLongerThan(a[0], a[1]) },
    "the distance {} spreads the copies nowhere" to
        { s, a -> s.problemTheDistanceSpreadsTheCopies(a[0]) },
    "the distances leave nothing of the volume" to
        { s, a -> s.problemTheDistancesLeaveNothingOf() },
    "the drawing is open" to
        { s, a -> s.problemTheDrawingIsOpen() },
    "the edge between {} is smooth: its faces run into each other with no corner to {}" to
        { s, a -> s.problemTheEdgeBetweenIsSmooth(a[0], a[1]) },
    "the edge the chamfer was cut from goes on without it beside {}: " to
        { s, a -> s.problemTheEdgeTheChamferWas(a[0]) },
    "the edges either side of one a move closes up could not be made one" to
        { s, a -> s.problemTheEdgesEitherSideOf() },
    "the edges it runs along do not meet end to end in one path" to
        { s, a -> s.problemTheEdgesItRunsAlong() },
    "the edges it runs along do not reach the plane its profile is drawn on at an end" to
        { s, a -> s.problemTheEdgesItRunsAlong2() },
    "the element {} is an instance of is not there, or comes after it" to
        { s, a -> s.problemTheElementIsAnInstance(a[0]) },
    "the face {} is drawn on{} is not there, or is not flat" to
        { s, a -> s.problemTheFaceIsDrawnOn(a[0], a[1]) },
    "the face {} is not moved by its slab" to
        { s, a -> s.problemTheFaceIsNotMoved(a[0]) },
    "the face {} is not there with its fillets off" to
        { s, a -> s.problemTheFaceIsNotThere(a[0]) },
    "the face {} to move is not a face of the body" to
        { s, a -> s.problemTheFaceToMoveIs(a[0]) },
    "the face {} to turn is not a face of the body" to
        { s, a -> s.problemTheFaceToTurnIs(a[0]) },
    "the face '{}' reads is not flat" to
        { s, a -> s.problemTheFaceReadsIsNot(a[0]) },
    "the face '{}' reads is not there" to
        { s, a -> s.problemTheFaceReadsIsNot2(a[0]) },
    "the face it {}{} is not there now" to
        { s, a -> s.problemTheFaceItIsNot(a[0], a[1]) },
    "the face it extrudes{} is not there now" to
        { s, a -> s.problemTheFaceItExtrudesIs(a[0]) },
    "the face it holds to{} is not there" to
        { s, a -> s.problemTheFaceItHoldsTo(a[0]) },
    "the face it is drawn on{} is not there, " to
        { s, a -> s.problemTheFaceItIsDrawn(a[0]) },
    "the face it lies on is not there now, or is not flat" to
        { s, a -> s.problemTheFaceItLiesOn() },
    "the face it moves{} is not there" to
        { s, a -> s.problemTheFaceItMovesIs(a[0]) },
    "the face it runs up to{} is not there now" to
        { s, a -> s.problemTheFaceItRunsUp(a[0]) },
    "the face it turns{} is not there" to
        { s, a -> s.problemTheFaceItTurnsIs(a[0]) },
    "the faces round the fillet do not close where it was" to
        { s, a -> s.problemTheFacesRoundTheFillet() },
    "the faces round the fillet do not meet it where it is offset to" to
        { s, a -> s.problemTheFacesRoundTheFillet2() },
    "the faces round the one offset do not meet" to
        { s, a -> s.problemTheFacesRoundTheOne() },
    "the faces {} no longer meet, so {} has no edge to round" to
        { s, a -> s.problemTheFacesNoLongerMeet(a[0], a[1]) },
    "the faces {} to delete are not faces of the solid" to
        { s, a -> s.problemTheFacesToDeleteAre(a[0]) },
    "the faces {} to draft are not faces of the body" to
        { s, a -> s.problemTheFacesToDraftAre(a[0]) },
    "the faces {} to open are not faces of the body" to
        { s, a -> s.problemTheFacesToOpenAre(a[0]) },
    "the faces at this edge meet flat or fold onto each other, so there is no corner to blend" to
        { s, a -> s.problemTheFacesAtThisEdge() },
    "the faces beside an edge do not go on into each other at its end" to
        { s, a -> s.problemTheFacesBesideAnEdge2() },
    "the faces beside the edges turn so far towards each other that the {}'s section cannot be " +
        "carried along them" to
        { s, a -> s.problemTheFacesBesideTheEdges(a[0]) },
    "the faces either side of a cut through {} lie on one side of the other solid" to
        { s, a -> s.problemTheFacesEitherSideOf(a[0]) },
    "the faces it deletes{} are not there" to
        { s, a -> s.problemTheFacesItDeletesAre(a[0]) },
    "the faces it is the centroid of bound no area" to
        { s, a -> s.problemTheFacesItIsThe() },
    "the faces round a corner do not meet at one point" to
        { s, a -> s.problemTheFacesRoundACorner() },
    "the faces round them do not close the gap they leave" to
        { s, a -> s.problemTheFacesRoundThemDo() },
    "the file ends inside an entity" to
        { s, a -> s.problemTheFileEndsInsideAn() },
    "the fillet {} would stop partway along the edge it rounds, {} and {} meeting sharply past " to
        { s, a -> s.problemTheFilletWouldStopPartway(a[0], a[1], a[2]) },
    "the fillet is too large for this edge: its ball reaches {} edge(s) beside it" to
        { s, a -> s.problemTheFilletIsTooLarge(a[0]) },
    "the fillet leaves a side of its cutter folded back against the solid" to
        { s, a -> s.problemTheFilletLeavesASide() },
    "the fillet passes over {} onto {}, a smaller round, which goes on after it" to
        { s, a -> s.problemTheFilletPassesOverOnto(a[0], a[1]) },
    "the fillet runs on into a round of {}, no wider than the fillet, and cannot end there" to
        { s, a -> s.problemTheFilletRunsOnInto(a[0]) },
    "the fillet's ball does not fit between {} and {} all along the edge" to
        { s, a -> s.problemTheFilletSBallDoes(a[0], a[1]) },
    "the fillet's ball rolling over the top of {} cannot pass onto {}" to
        { s, a -> s.problemTheFilletSBallRolling(a[0], a[1]) },
    "the fillet's ball rolling over the top of {} does not come to touch {}" to
        { s, a -> s.problemTheFilletSBallRolling2(a[0], a[1]) },
    "the fillets would roll across the tip of {}, but {} " to
        { s, a -> s.problemTheFilletsWouldRollAcross(a[0], a[1]) },
    "the floors of a cut into it lie at more than one height" to
        { s, a -> s.problemTheFloorsOfACut() },
    "the full round {} is gone after another moved" to
        { s, a -> s.problemTheFullRoundIsGone(a[0]) },
    "the line it repeats round is not there now" to
        { s, a -> s.problemTheLineItRepeatsRound() },
    "the line it turns about belongs to a sketch it is no longer linked to" to
        { s, a -> s.problemTheLineItTurnsAbout() },
    "the line it turns about is not a line of {}" to
        { s, a -> s.problemTheLineItTurnsAbout2(a[0]) },
    "the line it turns about is not there now, or does not lie in the sketch's plane" to
        { s, a -> s.problemTheLineItTurnsAbout3() },
    "the lines it runs along do not meet end to end in one path from the profile's plane" to
        { s, a -> s.problemTheLinesItRunsAlong() },
    "the lines it runs along do not meet end to end in one path" to
        { s, a -> s.problemTheLinesItRunsAlong2() },
    "the overlap could not be measured" to
        { s, a -> s.problemTheOverlapCouldNotBe() },
    "the mesh of {} did not come within {} of the surface in {} points" to
        { s, a -> s.problemTheMeshOfDidNot(a[0], a[1], a[2]) },
    "the move closes every face up and leaves nothing of the volume" to
        { s, a -> s.problemTheMoveClosesEveryFace() },
    "the offset of an edge of {} strays from its face's offset" to
        { s, a -> s.problemTheOffsetOfAnEdge(a[0]) },
    "the path does not meet the plane its profile is drawn on at an end, or where it closes " +
        "round" to
        { s, a -> s.problemThePathDoesNotMeet() },
    "the plane it is reflected in is not there, or its scale is not a number above nothing" to
        { s, a -> s.problemThePlaneItIsReflected() },
    "the portion '{}' carries it {}" to
        { s, a -> s.problemThePortionCarriesIt(a[0], a[1]) },
    "the radius is too large for {}: the fillet would run past {}" to
        { s, a -> s.problemTheRadiusIsTooLarge(a[0], a[1]) },
    "the radius of {} is too large for the fillet's ball to roll over the top of {}: {}" to
        { s, a -> s.problemTheRadiusOfIsToo(a[0], a[1], a[2]) },
    "the result would meet itself along {} edge(s), where more than two faces share an edge" to
        { s, a -> s.problemTheResultWouldMeetItself(a[0]) },
    "the round face it runs along is not there now, or is not round" to
        { s, a -> s.problemTheRoundFaceItRuns() },
    "the script makes no volume, so there is nothing to {} with" to
        { s, a -> s.problemTheScriptMakesNoVolume(a[0]) },
    "the sketch bounds no region" to
        { s, a -> s.problemTheSketchBoundsNoRegion() },
    "the sketch it lies in could not be placed" to
        { s, a -> s.problemTheSketchItLiesIn() },
    "the sketch it lies in is not there, or holds it in turn" to
        { s, a -> s.problemTheSketchItLiesIn2() },
    "the sketch point it is tied to is not there now" to
        { s, a -> s.problemTheSketchPointItIs() },
    "the solid's surface crosses itself here: {} and {} pass through each other along a ring, " to
        { s, a -> s.problemTheSolidSSurfaceCrosses(a[0], a[1]) },
    "the solid's volume changes by {} when it is moved {}" to
        { s, a -> s.problemTheSolidSVolumeChanges(a[0], a[1]) },
    "the undercut flank of {} teeth that the root round does not cross is not built yet" to
        { s, a -> s.problemTheUndercutFlankOfTeeth(a[0]) },
    "the volume it repeats, {}, is not there" to
        { s, a -> s.problemTheVolumeItRepeatsIs(a[0]) },
    "the wall behind {}, and a shell whose walls merge is not built yet" to
        { s, a -> s.problemTheWallBehindAndA(a[0]) },
    "the walls of a cut into it make no one run" to
        { s, a -> s.problemTheWallsOfACut() },
    "the walls of a solid in several pieces, or with a cavity inside, are not built yet" to
        { s, a -> s.problemTheWallsOfASolid() },
    "their surfaces do not meet there" to
        { s, a -> s.problemTheirSurfacesDoNotMeet() },
    "them changes across a seam: carried past the edges there it is not built yet" to
        { s, a -> s.problemThemChangesAcrossASeam() },
    "them, is not built yet" to
        { s, a -> s.problemThemIsNotBuiltYet() },
    "there does not run along the axis" to
        { s, a -> s.problemThereDoesNotRunAlong() },
    "they lie either side of a plane" to
        { s, a -> s.problemTheyLieEitherSideOf() },
    "they lie on one surface" to
        { s, a -> s.problemTheyLieOnOneSurface() },
    "this evaluator has no script language to run code with" to
        { s, a -> s.problemThisEvaluatorHasNoScript() },
    "three chamfers meet at their corner's own vertex" to
        { s, a -> s.problemThreeChamfersMeetAtTheir() },
    "three of four blends at a vertex {} are not built yet" to
        { s, a -> s.problemThreeOfFourBlendsAt(a[0]) },
    "turn a face the part has, or restore the element that made this one" to
        { s, a -> s.problemTurnAFaceThePart() },
    "turn a flat face" to
        { s, a -> s.problemTurnAFlatFace() },
    "turn it about a construction line the part has" to
        { s, a -> s.problemTurnItAboutAConstruction() },
    "turn it about a line in the sketch's plane, or about one of the sketch's own lines" to
        { s, a -> s.problemTurnItAboutALine() },
    "turn it about one of the sketch's lines, or its x or y axis" to
        { s, a -> s.problemTurnItAboutOneOf() },
    "turn it by fewer degrees" to
        { s, a -> s.problemTurnItByFewerDegrees() },
    "turn it by less" to
        { s, a -> s.problemTurnItByLess() },
    "turn it by more than nothing and at most a full turn, 360 deg" to
        { s, a -> s.problemTurnItByMoreThan() },
    "turn one to run along the other first" to
        { s, a -> s.problemTurnOneToRunAlong() },
    "turn the face about a straight edge the part has" to
        { s, a -> s.problemTurnTheFaceAboutA() },
    "turn the face about an edge or a line along it" to
        { s, a -> s.problemTurnTheFaceAboutAn() },
    "turn the face about the axis of a cylinder or a cone" to
        { s, a -> s.problemTurnTheFaceAboutThe() },
    "turning a {} face is not built yet" to
        { s, a -> s.problemTurningAFaceIsNot(a[0]) },
    "turning a curve that reaches the axis is not built yet: it closes to a point there" to
        { s, a -> s.problemTurningACurveThatReaches() },
    "turning a face that meets another smoothly is not built yet" to
        { s, a -> s.problemTurningAFaceThatMeets() },
    "turning an arc that reaches the axis off its centre is not built yet: it closes to a " +
        "point there" to
        { s, a -> s.problemTurningAnArcThatReaches() },
    "turns round, and the blend could not be carried past that corner" to
        { s, a -> s.problemTurnsRoundAndTheBlend() },
    "two blends at a corner do not meet along one curve between their ends" to
        { s, a -> s.problemTwoBlendsAtACorner() },
    "two blends at a corner miss each other" to
        { s, a -> s.problemTwoBlendsAtACorner2() },
    "two blends meeting over a short edge left sharp between their corners {} are not built yet" to
        { s, a -> s.problemTwoBlendsMeetingOverA(a[0]) },
    "two blends' paths do not come together where their seam would start" to
        { s, a -> s.problemTwoBlendsPathsDoNot() },
    "two blends' seam could not be followed" to
        { s, a -> s.problemTwoBlendsSeamCouldNot() },
    "two blends' seam could not be followed from where they meet" to
        { s, a -> s.problemTwoBlendsSeamCouldNot2() },
    "two blends' seam leaves their corner" to
        { s, a -> s.problemTwoBlendsSeamLeavesTheir() },
    "two blends' seam misses the face beyond their vertex" to
        { s, a -> s.problemTwoBlendsSeamMissesThe() },
    "two chamfers at a corner do not meet along one ridge" to
        { s, a -> s.problemTwoChamfersAtACorner() },
    "two curves of the drawing cross" to
        { s, a -> s.problemTwoCurvesOfTheDrawing() },
    "two edges at a corner run in one line, so the blend has no corner point there" to
        { s, a -> s.problemTwoEdgesAtACorner() },
    "two faces meet where the surfaces they lie on do not cross" to
        { s, a -> s.problemTwoFacesMeetWhereThe() },
    "two fillets at a corner run side by side" to
        { s, a -> s.problemTwoFilletsAtACorner() },
    "two edges between {} and {} lie equally near where the edge was picked" to
        { s, a -> s.problemTwoEdgesBetweenAndLie(a[0], a[1]) },
    "two fillets that are one face close up between {} and {}, which lie on no one surface" to
        { s, a -> s.problemTwoFilletsThatAreOne(a[0], a[1]) },
    "two opposite blends at a vertex of four faces {} are not built yet" to
        { s, a -> s.problemTwoOppositeBlendsAtA(a[0]) },
    "two surfaces meet in too intricate a curve" to
        { s, a -> s.problemTwoSurfacesMeetInToo() },
    "two surfaces that touch at a point meet nowhere else near it" to
        { s, a -> s.problemTwoSurfacesThatTouchAt() },
    "under {}, which leans beside it and {}" to
        { s, a -> s.problemUnderWhichLeansBesideIt(a[0], a[1]) },
    "unexpected '{}'" to
        { s, a -> s.problemUnexpected(a[0]) },
    "unlink it, or bring the element back" to
        { s, a -> s.problemUnlinkItOrBringThe() },
    "unlink it, or move it out" to
        { s, a -> s.problemUnlinkItOrMoveIt() },
    "unlink the curve, or use another edge" to
        { s, a -> s.problemUnlinkTheCurveOrUse() },
    "unlink the curve, or use the edge again" to
        { s, a -> s.problemUnlinkTheCurveOrUse2() },
    "use a {} of {} or less, or round that corner by more first" to
        { s, a -> s.problemUseAOfOrLess(a[0], a[1]) },
    "use a {} that ends within the faces at the edge's ends" to
        { s, a -> s.problemUseAThatEndsWithin(a[0]) },
    "use a {} under {}" to
        { s, a -> s.problemUseAUnder(a[0], a[1]) },
    "use a distance larger than {}" to
        { s, a -> s.problemUseADistanceLargerThan(a[0]) },
    "use a distance smaller than the face's radius" to
        { s, a -> s.problemUseADistanceSmallerThan() },
    "use a longer line, or a narrower profile" to
        { s, a -> s.problemUseALongerLineOr() },
    "use a positive distance" to
        { s, a -> s.problemUseAPositiveDistance() },
    "use a positive radius" to
        { s, a -> s.problemUseAPositiveRadius() },
    "use a smaller {}" to
        { s, a -> s.problemUseASmaller(a[0]) },
    "use a smaller {}, or pick the edges beside this one with it" to
        { s, a -> s.problemUseASmallerOrPick(a[0]) },
    "use a smaller distance" to
        { s, a -> s.problemUseASmallerDistance() },
    "use a smaller radius" to
        { s, a -> s.problemUseASmallerRadius() },
    "use a smaller radius, or move the face less far" to
        { s, a -> s.problemUseASmallerRadiusOr() },
    "use a wider bend, or a profile that keeps outside the bend's centre" to
        { s, a -> s.problemUseAWiderBendOr() },
    "use more teeth, or a larger profile shift" to
        { s, a -> s.problemUseMoreTeethOrA() },
    "use one distance, equal on both faces" to
        { s, a -> s.problemUseOneDistanceEqualOn() },
    "use one radius round a closed edge" to
        { s, a -> s.problemUseOneRadiusRoundA() },
    "use positive radii" to
        { s, a -> s.problemUsePositiveRadii() },
    "use smaller distances" to
        { s, a -> s.problemUseSmallerDistances() },
    "use smaller radii" to
        { s, a -> s.problemUseSmallerRadii() },
    "use smaller sizes" to
        { s, a -> s.problemUseSmallerSizes() },
    "use thinner walls" to
        { s, a -> s.problemUseThinnerWalls() },
    "waits for {}, which depends on itself" to
        { s, a -> s.problemWaitsForWhichDependsOn(a[0]) },
    "walls {} thick run into each other: the wall behind {} meets " to
        { s, a -> s.problemWallsThickRunIntoEach(a[0], a[1]) },
    "walls of a cut into it cross where it runs out of the solid" to
        { s, a -> s.problemWallsOfACutInto() },
    "walls this thick leave nothing behind {} to open it into" to
        { s, a -> s.problemWallsThisThickLeaveNothing(a[0]) },
    "what it is tied to is not there now" to
        { s, a -> s.problemWhatItIsTiedTo() },
    "what it is tied to no longer meets where it was tied" to
        { s, a -> s.problemWhatItIsTiedTo2() },
    "where a {} meets a {} is sought at more than {} places along it" to
        { s, a -> s.problemWhereAMeetsAIs(a[0], a[1], a[2]) },
    "where a {} meets a {} is sought over more than {} spans" to
        { s, a -> s.problemWhereAMeetsAIs2(a[0], a[1], a[2]) },
    "where a curve turns back along a direction is not found where its turning has no bound" to
        { s, a -> s.problemWhereACurveTurnsBack() },
    "where two faces' offsets meet near an edge was not found" to
        { s, a -> s.problemWhereTwoFacesOffsetsMeet() },
    "{} would lie {} from it, past the whole face, which is {} across" to
        { s, a -> s.problemWouldLieFromItPast(a[0], a[1], a[2]) },
    "write it as two numbers, as 1:2" to
        { s, a -> s.problemWriteItAsTwoNumbers() },
    "zstandard literals that reuse a Huffman table before any is given" to
        { s, a -> s.problemZstandardLiteralsThatReuseA() },
    "zstandard sequences that reuse a table before any is given" to
        { s, a -> s.problemZstandardSequencesThatReuseA() },
    "no sketch is picked for '{}': pick one in the inspector" to
        { s, a -> s.problemNoSketchIsPickedFor(a[0]) },
    "no sketch is picked for '{}'" to
        { s, a -> s.problemNoSketchIsPickedFor2(a[0]) },
    "the radius '{}' makes no ball" to
        { s, a -> s.problemTheRadiusMakesNoBall(a[0]) },
    "a gear has a whole number of teeth, not '{}'" to
        { s, a -> s.problemAGearHasAWhole(a[0]) },
    "the sketch bound to '{}' has no line '{}' to turn about" to
        { s, a -> s.problemTheSketchBoundToHas(a[0], a[1]) },
    "none of the regions {} of the sketch bound to '{}' is there" to
        { s, a -> s.problemNoneOfTheRegionsOf3(a[0], a[1]) },
    "a polygon has a whole number of sides, three or more, not '{}'" to
        { s, a -> s.problemAPolygonHasAWhole(a[0]) },
    "a script turns a profile it draws, or a sketch's regions" to
        { s, a -> s.problemAScriptTurnsAProfile() },
    "count '{}' is not a whole number from 2 to {}" to
        { s, a -> s.problemCountIsNotAWhole(a[0], a[1]) },
    "the cut by {}{} leaves nothing of the solid" to
        { s, a -> s.problemTheCutByLeavesNothing(a[0], a[1]) },
    "no face of the solid is named '{}' to {}" to
        { s, a -> s.problemNoFaceOfTheSolid(a[0], a[1]) },
    "its part {} is not in the document" to
        { s, a -> s.problemItsPartIsNotIn(a[0]) },
    "its part has no volumes to draw" to
        { s, a -> s.problemItsPartHasNoVolumes() },
    "its view {} is not drawn" to
        { s, a -> s.problemItsViewIsNotDrawn(a[0]) },
    "its scale '{}' is not a ratio" to
        { s, a -> s.problemItsScaleIsNotA(a[0]) },
    "it is made from itself" to
        { s, a -> s.problemItIsMadeFromItself() },
    "the view it is made from, {}, is not there" to
        { s, a -> s.problemTheViewItIsMade(a[0]) },
    "no piece of the landing lies over the face" to
        { s, a -> s.problemNoPieceOfTheLanding() },
    "a wall beside the face ends before the face lands" to
        { s, a -> s.problemAWallEndsBeforeTheFaceLands() },
    "nothing is left of a wall beside the face" to
        { s, a -> s.problemNothingIsLeftOfAWall() },
    "a wall beside the face is not left in one piece" to
        { s, a -> s.problemAWallIsNotLeftInOnePiece() },
    "a face of this kind is not arranged where it lands" to
        { s, a -> s.problemAFaceOfThisKindIsNotArranged() },
    "a wall beside the face has no surface where the face lands" to
        { s, a -> s.problemAWallHasNoSurfaceWhereItLands() },
    "a cylinder's face moved in past its axis is not arranged" to
        { s, a -> s.problemACylinderFaceMovedPastItsAxis() },
    "the faces round it would meet so that the solid grows where the face goes in, or shrinks where it goes out" to
        { s, a -> s.problemTheSolidWouldGrowWhereTheFaceGoesIn() },
    "the walls around {} do not reach the lip" to
        { s, a -> s.problemTheWallsAroundDoNotReachTheLip(a[0]) },
    "the corners of the opening at {} do not follow its walls" to
        { s, a -> s.problemTheCornersOfTheOpeningDoNotFollow(a[0]) },
    "the outward shell could not be made sound" to
        { s, a -> s.problemTheOutwardShellCouldNotBeMadeSound() },
    "the bores do not share one row of round lips" to
        { s, a -> s.problemTheBoresDoNotShareOneRow() },
    "the resized round misses its seam" to
        { s, a -> s.problemTheResizedRoundMissesItsSeam() },
    "the round does not follow both sides of the slot" to
        { s, a -> s.problemTheRoundDoesNotFollowBothSides() },
    "the slot has no common mitre" to
        { s, a -> s.problemTheSlotHasNoCommonMitre() },
    "a slot end is neither flat nor conical" to
        { s, a -> s.problemASlotEndIsNeitherFlatNorConical() },
    "the outside of the slot is not turned" to
        { s, a -> s.problemTheOutsideOfTheSlotIsNotTurned() },
    "the edges round the slot do not meet" to
        { s, a -> s.problemTheEdgesRoundTheSlotDoNotMeet() },
    "pipe does not cross plane" to
        { s, a -> s.problemPipeDoesNotCrossPlane() },
    "pipe runs along plane" to
        { s, a -> s.problemPipeRunsAlongPlane() },
    "a loft needs at least two sections" to
        { s, a -> s.problemALoftNeedsAtLeastTwoSections() },
    "a loft's section contains a non-finite coordinate or size" to
        { s, a -> s.problemALoftSectionContainsNonFinite() },
    "a point apex can only be the first or last section of a loft" to
        { s, a -> s.problemAPointApexOnlyFirstOrLast() },
    "a loft needs at least one planar profile section" to
        { s, a -> s.problemALoftNeedsPlanarProfileSection() },
    "a loft's {} tangent magnitude must be a positive finite number" to
        { s, a -> s.problemALoftTangentMagnitudePositive(a[0]) },
    "a loft's {} normal tangency requires a planar profile at that end" to
        { s, a -> s.problemALoftNormalTangencyPlanar(a[0]) },
    "section {} outer loop has a zero-length piece or invalid radius" to
        { s, a -> s.problemSectionOuterLoopInvalidPiece(a[0]) },
    "section {} loop {} has zero total length" to
        { s, a -> s.problemSectionLoopZeroLength(a[0], a[1]) },
    "the loft encloses no positive volume" to
        { s, a -> s.problemTheLoftEnclosesNoPositiveVolume() },
    "two loft sections meet at the same point" to
        { s, a -> s.problemTwoLoftSectionsMeetAtSamePoint() },
    "could not solve smooth loft interpolation system" to
        { s, a -> s.problemCouldNotSolveSmoothLoftSystem() },
    "the outward shell failed" to
        { s, a -> s.problemTheOutwardShellFailed() },
    "could not open outward shell face" to
        { s, a -> s.problemCouldNotOpenOutwardShellFace() },
    "a loft runs through two profiles or more" to
        { s, a -> s.problemALoftRunsThroughTwo() },
    "pick another sketch region or flat face for it to run through" to
        { s, a -> s.problemPickAnotherForTheLoft() },
    "pick lines that meet end to end" to
        { s, a -> s.problemPickLinesThatMeetEnd() },
    "profile {} of the loft has {} regions, and it runs through one at each profile" to
        { s, a -> s.problemProfileOfTheLoftHasRegions(a[0], a[1]) },
    "pick one region there" to
        { s, a -> s.problemPickOneRegionThere() },
    "profile 1 of the loft has {} holes and profile {} has {}, and a hole runs the whole way through" to
        { s, a -> s.problemProfilesOfTheLoftHoles(a[0], a[1], a[2]) },
    "give each profile the same number of holes" to
        { s, a -> s.problemGiveEachProfileSameHoles() },
    "profiles {} and {} of the loft lie in one plane, and nothing runs between them" to
        { s, a -> s.problemProfilesOfTheLoftInOnePlane(a[0], a[1]) },
    "pick a profile in another plane to go between them, or take one out" to
        { s, a -> s.problemPickOneBetweenInAnotherPlane() },
    "the inset arc has no distinct end along its chord" to
        { s, a -> s.problemTheInsetArcHasNo() },
    "the inward chamfer misses the upright" to
        { s, a -> s.problemTheInwardChamferMissesThe() },
    "the arc has no pair of tangent edges to meet past its tip" to
        { s, a -> s.problemTheArcHasNoPair() },
    "the end of the cut meets a curved rail" to
        { s, a -> s.problemTheEndOfTheCutMeets() },
    "use a positive whole number of {} for '{}'" to
        { s, a -> s.problemUseAPositiveWholeNumber(a[0], a[1]) },
    "the bevel gear's width must lie between zero and the pitch cone distance" to
        { s, a -> s.problemTheBevelGearSWidth() },
    "the tooth reaches the axis or runs off the base cone" to
        { s, a -> s.problemTheToothReachesTheAxis() },
    "the bevel gear needs a positive bore radius or zero for a solid hub" to
        { s, a -> s.problemTheBevelGearNeedsA() },
    "the bore reaches the tooth roots at the small end" to
        { s, a -> s.problemTheBoreReachesTheTooth() },
    "the bevel teeth close up at the tips or overlap at the roots" to
        { s, a -> s.problemTheBevelTeethCloseUp() },
    "the curve has no finite span from its touching point" to
        { s, a -> s.problemTheCurveHasNoFinite() },
    "an offset needs a finite distance" to { s, a -> s.problemAnOffsetNeedsAFiniteDistance() },
    "the edge has no direction at its end" to { s, a -> s.problemTheEdgeHasNoDirection() },
)
