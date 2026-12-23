package dittocad.model.document

/** The features that move [face] ([FeatureDefinition.facesMoved]), in the part's order: looked up, never searched for. */
fun Part.featuresMoving(face: FaceReference): List<Feature> = movers[face].orEmpty().map(features::get)
