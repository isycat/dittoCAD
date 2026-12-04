package dittocad.ui

import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The edit warm-up makes every edit it sets out to, each holding, so the code a user's first cut, pull and fillet resize
 * run is the code it ran; after it, those first edits on another model load next to no classes (counted, never timed).
 */
class EditWarmUpTest {
    @Test
    fun everyEditOfTheWarmUpHolds() {
        val each = listOf(EditWarmUp.CUT, EditWarmUp.PULL, EditWarmUp.RESIZE)
        assertEquals(EditWarmUp.SIZES.flatMap { each }, EditWarmUp.run())
        assertTrue(EditWarmUp.madeHolding())
    }

    /** A first cut, pull and fillet resize on a round post, after the warm-up on its block, load next to no classes. */
    @Test
    fun aFirstCutPullAndResizeAfterTheWarmUpLoadNextToNoClasses() {
        EditWarmUp.run()
        val (posted, post) = Part().adding("post", ExtrudeFeature(ProfileDefinition.Circle("10 mm"), "30 mm"))
        val body = BodyId(post.value)
        val (part, round) = posted.adding("round", BlendFeature(emptyList(), "1 mm", bodies = listOf(body)))
        val session = Session(part, "post")
        val base = session.document
        session.resultOf(part.id).meshes
        val classes = ManagementFactory.getClassLoadingMXBean()
        val before = classes.totalLoadedClassCount
        listOf<(Part) -> Part>(
            { p ->
                val origin = listOf("0 mm", "0 mm", "35 mm")
                val cut = ExtrudeFeature(ProfileDefinition.Circle("3 mm"), "-40 mm", origin = origin, operation = Operation.Cut())
                p.adding("cut", cut).first
            },
            { p -> p.adding("pull", FaceMoveFeature(FaceReference("${post.value}.top"), "2 mm", body)).first },
            { p -> p.updating(round) { f -> f.copy(definition = (f.definition as BlendFeature).copy(size = "1.5 mm")) } },
        ).forEach { change ->
            session.changeDocument(base.updatingPart(part.id, change))
            assertTrue(session.resultOf(part.id).also { it.meshes }.holds, "the edit holds")
            session.changeDocument(base)
            session.resultOf(part.id).meshes
        }
        val loaded = classes.totalLoadedClassCount - before
        assertTrue(loaded <= MOST, "the first cut, pull and resize loaded $loaded classes")
    }

    private companion object {
        /**
         * Classes a model of its own may still load that the warm-up's block had no need of: 43 after the warm-up, 584
         * with none (2026-12-03).
         */
        const val MOST = 60
    }
}
