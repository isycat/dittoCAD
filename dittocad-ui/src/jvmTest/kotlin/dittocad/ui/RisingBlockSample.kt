package dittocad.ui

import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part

/**
 * The sample model with its block's height set by the part's parameter `rise`, 20 mm, rather than written in its
 * script: no number of the script moves the block's top, so a drag of it adds an extension, as tests of extensions
 * need. Its shape is the sample's.
 */
internal fun sampleWithRisingBlock(): Part = SampleModel.document().withParameter("rise", "20 mm").updating(FeatureId("F2")) {
    it.copy(definition = (it.definition as CodeFeature).copy(source = SampleModel.BLOCK_SOURCE.replace("20.mm", "rise")))
}
