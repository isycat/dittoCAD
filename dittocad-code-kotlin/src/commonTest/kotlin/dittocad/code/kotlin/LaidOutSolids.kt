package dittocad.code.kotlin

import dittocad.kernel.topology.Body
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.laidOut

/** The evaluation's volumes laid out in the part's frame, as a test reads their faces where they are. */
internal val Evaluation.solids: Map<BodyId, Body> get() = bodies.laidOut()

/** Each feature's volumes laid out in the part's frame ([Evaluation.featureBodies]). */
internal val Evaluation.featureSolids: Map<FeatureId, Map<BodyId, Body>> get() = featureBodies.mapValues { it.value.laidOut() }

/** Each element's volumes laid out in the part's frame ([Evaluation.elementBodies]). */
internal val Evaluation.elementSolids: Map<ElementId, Map<BodyId, Body>> get() = elementBodies.mapValues { it.value.laidOut() }
