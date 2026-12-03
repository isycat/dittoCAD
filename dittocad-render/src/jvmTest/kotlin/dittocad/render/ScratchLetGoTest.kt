package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.mesh.Tessellator
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What working out a body's lines works in is let go once its pack or run is made: kept for each thread that made one,
 * it held the room of the RC buggy's largest face on every such thread, 14 MB at rest (2026-12-03).
 */
class ScratchLetGoTest {
    private val mesh = Solids.cylinder(RADIUS, HEIGHT, "rod").orThrow().let { Tessellator(CHORD).mesh(it).orThrow() }

    @Test
    fun runsMadeAheadKeepNothingTheyWorkedIn() {
        val packs = RunsAhead()
        thread(name = "packing aside") { packs.prepareRun(listOf(mesh)) }.join()
        packs.runOf(listOf(mesh))
        packs.packOf(mesh)
        assertEquals(0, scratchesHeld(packs), "rooms worked in kept")
    }

    @Test
    fun packsMadeHereKeepNothingTheyWorkedIn() {
        val packs = PacksMadeHere()
        packs.runOf(listOf(mesh))
        packs.packOf(mesh)
        assertEquals(0, scratchesHeld(packs), "rooms worked in kept")
    }

    /** How many rooms to work outlines in [root] reaches through its fields, a thread's own values included. */
    private fun scratchesHeld(root: Any): Int {
        val seen = IdentityHashMap<Any, Unit>()
        val pending = ArrayDeque(listOf(root))
        var found = 0
        while (pending.isNotEmpty()) {
            val at = pending.removeFirst()
            if (seen.put(at, Unit) != null) continue
            when {
                at is OutlineScratch -> found++
                at is ThreadLocal<*> -> at.get()?.let(pending::addLast)
                at.javaClass.name.startsWith("dittocad.") -> fieldsOf(at).forEach(pending::addLast)
            }
        }
        return found
    }

    private fun fieldsOf(at: Any): List<Any> = generateSequence<Class<*>>(at.javaClass) { it.superclass }
        .flatMap { it.declaredFields.asSequence() }
        .filter { !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive }
        .mapNotNull { field ->
            field.isAccessible = true
            field.get(at)
        }
        .toList()

    private companion object {
        const val RADIUS = 6.0
        const val HEIGHT = 20.0
        const val CHORD = 0.05
    }
}
