package dittocad.ui

import androidx.compose.ui.geometry.Offset
import com.isycat.editormodule.Carried
import com.isycat.editormodule.DropEffect
import com.isycat.editormodule.LetGo
import dittocad.exchange.picture.Picture
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Feature
import dittocad.model.document.ImageFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Images put in a part: where they lie, what holds them there, and what is done with them. */
class ImagesTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(session, RunPreferences(), NoFiles)
    private val files = checkNotNull(workspace.files)

    private object NoFiles : DocumentFiles {
        override suspend fun pick(): OpenedFile? = null

        override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? = null
    }

    private val png = pngOf(wide = 40, high = 20)

    private val top = session.scene.faces.first { it.body == "F1" && it.face.name.value == "F1.top" }

    private fun put(name: String = "plan.png"): Feature = runBlocking {
        files.perform(FileRequest.ImportImage(session, listOf(suspend { PickedFile(name, png) })))
        session.part.features.last()
    }

    private fun lies(image: Feature): DatumGeometry.Plane = assertIs(session.evaluation.datums[image.id])

    private fun undoes(): String = session.undoSteps.first()

    @Test
    fun anImageOnNothingLiesOnThePlaneTheViewFacesPickedAndNamedAsItsFile() {
        session.view.select(Selection.Empty)
        val image = put()
        assertEquals("plan", image.name)
        assertEquals(Selection.Feature(image.id), session.view.selection)
        val laid = assertNotNull(lies(image).image)
        assertEquals(2.0, laid.width / laid.height, 1e-9)
        assertNull(session.document.laysOn(session.active, image.id))
        assertTrue(undoes().startsWith("Image on ") && undoes().endsWith(" plane"), undoes())
        session.undo()
        assertNull(session.part.featureOrNull(image.id), "one step to undo")
    }

    @Test
    fun anImageOnAFaceIsLinkedToItAndSlidesAlongItAlone() {
        session.view.select(Selection.Faces(listOf(top)))
        val image = put()
        assertEquals("Image on face", undoes())
        assertIs<Anchor.OnFace>(session.document.laysOn(session.active, image.id))
        val lying = lies(image)
        assertTrue((lying.frame.z cross Vec3.Z).length < 1e-9, "flat on the face")
        assertTrue(session.slides(session.moversOf()), "it slides in the face")
        assertTrue(session.canRotate(), "and turns in it")
        assertNull(session.heldPlaceOf(image.id), "its place is still its own to set")
    }

    @Test
    fun anImageLetGoOfWhileAToolIsOpenEndsTheToolFirstAndIsItsOwnStep() {
        session.view.select(Selection.Empty)
        assertTrue(workspace.runCommand(Commands.ADD_BOX))
        assertIs<OpenTool.Operation>(session.openTool())
        val box = session.part.features.last()
        val image = put()
        assertNull(session.openTool(), "the box is applied")
        assertEquals(Selection.Feature(image.id), session.view.selection)
        session.undo()
        assertNull(session.part.featureOrNull(image.id))
        assertNotNull(session.part.featureOrNull(box.id), "the box stays")
        session.redo()
        assertNotNull(session.part.featureOrNull(image.id))
    }

    @Test
    fun anImageLetGoOfOverAFaceLiesOnItThoughAPlaneThroughTheOriginIsInFront() {
        val size = 800 to 600
        val aim = Aim(session.scene, Picking(session.scene), Camera(Vec3.ZERO, 400.0, -PI / 4, PI / 6), size, 8f)
        val datums = Datums(emptyMap(), DatumReach.of(session))
        val picture = Picture({ aim }, { true }, Pickables(session.scene), 8f to 8f, DatumIndex(emptyMap(), datums.reach))
        val hidden = (0 until size.first step 10).flatMap { x -> (0 until size.second step 10).map { Offset(x.toFloat(), it.toFloat()) } }
            .filter { placeAt(aim, it, datums) { true } is SketchPlace.OnPlane }
            .associateWith { at -> placesUnder(aim, at, datums) { true }.firstOrNull { it is SketchPlace.OnFace } }
            .filterValues { it != null }
        assertTrue(hidden.isNotEmpty(), "a plane stands before a face somewhere")
        assertTrue(hidden.keys.any { picture.laysImageAt(it) is SketchPlace.OnFace }, "the face takes it")
        assertTrue(hidden.keys.none { picture.laysImageAt(it) is SketchPlace.OnPlane })
    }

    @Test
    fun aSketchOnAnImageIsOnWhatTheImageLiesOn() {
        session.view.select(Selection.Faces(listOf(top)))
        val image = put()
        assertTrue(workspace.runCommand(SketchCommands.SKETCH_ON))
        val sketch = session.part.features.last()
        val drawn = assertIs<SketchFeature>(sketch.definition).sketch
        assertNull(drawn.on, "not on the image")
        assertEquals(BodyId("F1"), drawn.faceLink?.body)
        session.view.sketch.open(null)
        session.view.select(Selection.Feature(image.id))
        workspace.runCommand(Commands.DELETE)
        assertTrue(session.evaluation.problems.isEmpty(), "the sketch stands with the image gone: ${session.evaluation.problems}")
        assertTrue(session.part.featureOrNull(sketch.id) != null)
    }

    @Test
    fun aSketchOnAnImageThatLiesOnNothingIsOnTheImage() {
        session.view.select(Selection.Empty)
        val image = put()
        assertTrue(workspace.runCommand(SketchCommands.SKETCH_ON))
        assertEquals(image.id, assertIs<SketchFeature>(session.part.features.last().definition).sketch.on)
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
    }

    @Test
    fun anImageOnAPlaneSaysThePlanesName() {
        val (part, plane) = session.part.adding("deck", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "50 mm"))))
        session.change(part)
        session.view.select(Selection.Feature(plane))
        val image = put()
        assertEquals("Image on deck", undoes())
        assertEquals(50.0, lies(image).frame.origin.z, 1e-6)
    }

    @Test
    fun itsMenuLeadsWithItsTools() {
        put()
        val groups = menuGroups(workspace).map { group -> group.map { it.id } }
        assertEquals(
            listOf(
                Commands.SUPPRESS_FEATURE,
                LOCK,
                Commands.GROUP,
                MoveCommands.MOVE,
                MoveCommands.ROTATE,
                ImageCommands.SCALE_BY_DIMENSION,
                SketchCommands.SKETCH_ON,
                Commands.RENAME,
                Commands.DUPLICATE,
            ),
            groups.first().take(9),
        )
        assertEquals(listOf(Commands.DELETE), groups.last())
        assertTrue(MoveCommands.SCALE !in groups.flatten(), "no factor to scale by")
    }

    @Test
    fun filesHeldOverTheWindowSayWhatTheyWouldDo() {
        var shown: CarriedFiles? = null
        val carry = FileCarry(workspace, session, { png }, scope = null) { shown = it }
        fun over(vararg names: String) = carry.over(Carried(names.map { FilePath.of("/tmp/$it") }, directories = emptyList()), Offset.Zero)
        assertEquals(DropEffect.COPY, over("plan.PNG"))
        assertEquals(false, shown?.refused)
        assertEquals(DropEffect.NONE, over("photo.heic"))
        assertEquals("dittoCAD cannot read HEIC files", shown?.said)
        assertEquals(DropEffect.COPY, over("lid.step"))
        assertNull(shown, "a document says nothing: it opens in a tab")
        assertEquals(DropEffect.COPY, carry.over(Carried(files = null, directories = null, kinds = listOf("image/png")), Offset.Zero))
        assertEquals("Place in the document", shown?.said)
        assertEquals(DropEffect.NONE, carry.over(Carried(files = null, directories = null, kinds = listOf("image/heic")), Offset.Zero))
        assertEquals(DropEffect.COPY, carry.over(Carried(null, null, count = 1), Offset.Zero))
        assertNull(shown)
        assertEquals(DropEffect.COPY, carry.over(Carried(null, null), Offset.Zero))
        assertEquals(DropEffect.COPY, carry.over(Carried(null, null, listOf("image/heic"), count = 2), Offset.Zero))
        assertEquals(DropEffect.NONE, carry.over(Carried(null, null, text = true), Offset.Zero))
        assertEquals(DropEffect.NONE, carry.over(Carried(null, null, count = 0), Offset.Zero))
        assertTrue(!carry.dropped(LetGo(files = listOf(FilePath.of("/tmp/lid.step"))), Offset.Zero), "the host opens it")
        assertTrue(carry.dropped(LetGo(files = listOf(FilePath.of("/tmp/plan.png"))), Offset.Zero))
        assertNull(shown)
    }

    @Test
    fun anImageThatCannotBeReadSaysSo() = runBlocking {
        files.perform(FileRequest.ImportImage(session, listOf(suspend { PickedFile("notes.png", byteArrayOf(1, 2, 3)) })))
        assertEquals("notes.png could not be read as an image", files.failure)
        assertTrue(session.part.features.none { it.definition is ImageFeature })
    }

    @Test
    fun aDocumentWithALargeImageIsWrittenOffTheWindowsThread() = runBlocking {
        val picture = checkNotNull(Picture.of(png + ByteArray(LARGE)))
        val part = session.part.adding("scan", ImageFeature(picture, width = "200 mm")).first
        val window = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        window.use { thread ->
            val writing = async(thread) { documentBytes(Document.of(part), "scan", FileForm.PART).first }
            // The window's thread is free again while the document is written.
            var steps = 0
            while (!writing.isCompleted) withContext(thread) { steps++ }
            val read = DocumentFormat.decode(writing.await().decodeToString())
            assertEquals(picture, assertIs<ImageFeature>(read.parts.single().features.last().definition).picture)
            assertTrue(steps > 1, "the window went on while it was written")
        }
    }

    @Test
    fun severalImagesLieBesideEachOther() = runBlocking {
        session.view.select(Selection.Empty)
        files.perform(FileRequest.ImportImage(session, listOf(suspend { PickedFile("a.png", png) }, suspend { PickedFile("b.png", png) })))
        val (one, other) = session.part.features.takeLast(2).map { lies(it) }
        assertTrue(one.frame.origin.distanceTo(other.frame.origin) > checkNotNull(one.image).width, "not over each other")
        session.undo()
        assertTrue(session.part.features.none { it.definition is ImageFeature }, "let go of together, one step to undo")
    }
}

private const val LARGE = 20_000_000

/** A black PNG file of [wide] by [high] pixels. */
internal fun pngOf(wide: Int, high: Int): ByteArray =
    ByteArrayOutputStream().also { ImageIO.write(BufferedImage(wide, high, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

/** A picture of one pixel. */
internal fun onePixel(): Picture = checkNotNull(Picture.of(pngOf(1, 1)))
