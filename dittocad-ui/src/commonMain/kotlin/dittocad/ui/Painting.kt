// It paints the bodies of solids where they stand ([InPart]).
// It paints the bodies a scene draws, where they are drawn from where they stand.
@file:OptIn(MeshPlacing::class, InPart::class)

package dittocad.ui

import dittocad.exchange.step.Colour
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.Part
import dittocad.model.evaluation.BodyMaterials
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.RawPlacing
import dittocad.model.evaluation.Volume
import dittocad.viewport.Finish
import dittocad.viewport.InPart
import dittocad.viewport.MeshPlacing
import dittocad.viewport.Rgb
import dittocad.viewport.Scene
import dittocad.viewport.SceneBody

/**
 * What the view draws [part]'s volumes as, as [evaluation] made them. A volume with no material of its own inherits
 * its parent's: the part's colour, [palette]'s colour at [start], wherever it stands, in a group or not; only what was
 * painted, by the user or by the file it was read from, keeps its own material (reports 350 and 482). A file's colours
 * on a volume in a group are kept only where the file painted it.
 */
internal class Painting(part: Part, private val evaluation: Evaluation, private val start: Int, private val palette: List<Rgb>) {
    // The group each feature in one stands in: the outermost element holding it.
    private val groupOf: Map<FeatureId, ElementId> by lazy {
        if (part.elements.isEmpty()) return@lazy emptyMap()
        val parentOf = part.elements.associate { it.id to it.parent }
        val outermost = HashMap<ElementId, ElementId>()
        fun outermostOf(element: ElementId): ElementId = outermost.getOrPut(element) {
            generateSequence(element) { parentOf[it] }.take(parentOf.size + 1).last()
        }
        part.features.mapNotNull { feature -> feature.element?.let { feature.id to outermostOf(it) } }.toMap() +
            // An instance's volumes are named for it, as a feature's are for the feature.
            part.elements.filter { it.link != null }.associate { FeatureId(it.id.value) to outermostOf(it.id) }
    }

    /**
     * The group [body] is drawn in the colour of, or null where it stands in the part itself. A piece a cutting plane
     * left is in the group of what it came from.
     */
    fun groupOf(body: BodyId): ElementId? {
        if (groupOf.isEmpty()) return null
        val source = generateSequence(body) { evaluation.derived[it]?.from }.take(evaluation.derived.size + 1).last()
        return groupOf[source.creator]
    }

    /** What the user or its file made [body] look like, where either did: the user's over the file's. */
    private fun chosenFor(body: BodyId): BodyMaterials? = evaluation.materials[body]

    /** The material [body] is drawn as, where the user or its file gave it one: its own, never its faces'. */
    fun materialOf(body: BodyId): Material? = chosenFor(body)?.body

    /**
     * The part's own colour: what every volume of it with no material of its own inherits, never a colour generated for
     * that volume or its group alone, and what its volumes are drawn in outside its editing context (regression case 511).
     */
    val partColour: Rgb get() = palette[start.mod(palette.size)]

    /**
     * [shown], one of the part's volumes, as it is drawn outside the part's editing context: in the part's own colour
     * ([partColour]), but where the user or its file gave it a material of its own, and with its faces' own colours kept
     * (report 511).
     */
    fun outsideContext(shown: SceneBody): SceneBody = if (shown.color == partColour || materialOf(BodyId(shown.id)) != null) {
        shown
    } else {
        SceneBody(
            shown.id,
            shown.body,
            shown.mesh,
            partColour,
            shown.faceColors,
            shown.finish,
            shown.faceFinishes,
            shown.shown,
            shown.placement,
            shown.own,
        )
    }

    /**
     * [volume], made with [id], as the view draws it with [mesh], its solid's where it stands: the solid read where it
     * stands and drawn carried into the part ([SceneBody.own]), nothing of it laid out for the part.
     */
    // Drawn through its raw motion; no volume reflects yet (a mirror image is laid out), as SceneBody requires.
    @OptIn(RawPlacing::class)
    fun sceneBody(id: BodyId, volume: Volume, mesh: BodyMesh): SceneBody {
        val (body, own) = volume.solid to volume.own
        val chosen =
            chosenFor(id) ?: return SceneBody(id.value, body, mesh, partColour, finish = INHERITED_FINISH, placement = own, own = own)
        return SceneBody(
            id.value,
            body,
            mesh,
            chosen.body?.let { rgbOf(it.base) } ?: partColour,
            chosen.faces.mapValues { rgbOf(it.value.base) },
            chosen.body?.finish() ?: INHERITED_FINISH,
            chosen.faces.mapValues { it.value.finish() },
            placement = own,
            own = own,
        )
    }

    private fun rgbOf(colour: Colour) = Rgb(colour.red, colour.green, colour.blue)

    /** How this material answers light, as the view draws it: the plain finish where it is a colour alone. */
    private fun Material.finish(): Finish = if (this == Material(base)) {
        Finish.PLAIN
    } else {
        Finish(
            metallic.coerceIn(0.0, 1.0),
            roughness.coerceIn(0.0, 1.0),
            rgbOf(emissive),
            opacity.coerceIn(0.0, 1.0),
            emissiveIntensity.coerceIn(0.0, Material.MOST_GLOW),
        )
    }
}

/**
 * How a volume with no material of its own answers light: the default material's finish, 60% metallic and 30% rough,
 * in its part's colour (owner, 2026-11-19).
 */
internal val INHERITED_FINISH = Finish(metallic = 0.6, roughness = 0.3)

/** The material a volume with no material of its own is drawn as, in [colour]: what the popup opens on for it. */
internal fun inheritedMaterial(colour: Rgb): Material =
    Material(Colour(colour.red, colour.green, colour.blue), INHERITED_FINISH.metallic, INHERITED_FINISH.roughness)

/** [volumes] as the view draws them, each with its solid's mesh, [meshOf]: see [Painting.sceneBody]. */
internal fun Painting.sceneOf(volumes: Map<BodyId, Volume>, meshOf: (Body) -> BodyMesh): List<SceneBody> =
    volumes.entries.map { (id, volume) -> sceneBody(id, volume, meshOf(volume.solid)) }

/**
 * A scene of [drawn], each body [before] drew as it is drawn now drawn by the same scene body, with what it keeps of
 * itself: a volume an edit left as it was is not named anew.
 */
internal fun List<SceneBody>.keepingBodiesOf(before: Scene?): List<SceneBody> =
    if (before == null) this else map { drawn -> before.body(drawn.id)?.takeIf { it.looksAs(drawn) } ?: drawn }

/** Whether [shown] draws this volume as it is now: its solid, under its motion. */
@OptIn(RawPlacing::class, InPart::class)
internal fun Volume.drawnBy(shown: SceneBody): Boolean = shown.body === solid && shown.own == own
