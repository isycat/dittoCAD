package dittocad.model

import dittocad.kernel.topology.FaceName
import dittocad.model.evaluation.MakersRead
import dittocad.model.evaluation.makerOf
import kotlin.test.Test
import kotlin.test.assertEquals

/** Makers read one face after another are those [makerOf] reads from each face alone, each read once. */
class MakersReadTest {
    private val names = listOf(
        "F1.top", "F1.side0", "F1/2.side1", "F12.top", "F1", "B3[F1.top|F1.side0]", "B3[F1.top|F1.side1]", "F1.top~2",
        "F1.top#1", "S10.wall", "S1.wall", "", "F1.", ".top", "F1[", "P0.side3", "F1.top",
    ).map(::FaceName)

    @Test
    fun eachFaceIsGivenTheMakerItsNameAloneGives() {
        val read = MakersRead()
        names.forEach { assertEquals(makerOf(it), read.of(it), "the maker of '${it.value}'") }
        assertEquals(names.map(::makerOf).distinct(), read.makers, "each maker once, in the order first read")
    }
}
