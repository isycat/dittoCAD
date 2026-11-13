package dittocad.viewport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MotionReportsTest {
    // A 3Dconnexion Universal Receiver's (256f:c652) multi-axis collection, as hidapi reads it on Windows with 3DxWare
    // running (2026-11-13): report 1 holds all six axes, 16 bits each from -350 to 350.
    private val universalReceiver = hex(
        "05010908a1010900a100850109300931093209330934093516a2fe265e013688fa467805550c6511751095068102c00900a1028503" +
            "050919012902150025017501950235004500550065008102750695018103c00900a10285040508094b1500250175019501910275" +
            "0795019103c00900a10285170506092015002564350045017508950181020600ff0927150025017501950145008102750795018103" +
            "c00901a102093aa102850609211580257f3500450175089501b102c00900a102850709221580257f75089501b102c00900a1028508" +
            "09231580257f75089507b102c00900a102850909241580257f75089507b102c00900a102850a09251580257f75089507b102c00900" +
            "a102850b09261580257f75089501b102c00900a1028513092e1580257f75089501b102c00900a102851909311580257f7508950" +
            "4b102c0c0c0",
    )

    @Test
    fun theUniversalReceiversDescriptorPutsSixAxesInReportOne() {
        val layout = assertNotNull(MotionLayout.parse(universalReceiver))
        assertEquals(true, layout.numbered)
        assertEquals(
            MotionAxis.entries.mapIndexed { i, axis -> AxisField(axis, 1, i * 16, 16, -350, 350) },
            layout.fields,
        )
    }

    @Test
    fun aReportUpdatesTheAxesItCarries() {
        val layout = assertNotNull(MotionLayout.parse(universalReceiver))
        // tx = 350, ty = -175, tz = 0, rx = 35, ry = -350, rz = 1
        val motion = layout.decode(report(1, 350, -175, 0, 35, -350, 1), SixAxis.STILL)
        assertEquals(SixAxis(1.0, -0.5, 0.0, 0.1, -1.0, 1.0 / 350), motion)
    }

    @Test
    fun separateReportsKeepTheOtherAxes() {
        // An older device's descriptor: translation in report 1, rotation in report 2, each three 16-bit axes.
        val descriptor = hex(
            "05010908a1010900a1008501" + "16a2fe265e017510950309300931093281 02".replace(" ", "") + "c0" +
                "a1008502" + "16a2fe265e01751095030933093409358102" + "c0" + "c0",
        )
        val layout = assertNotNull(MotionLayout.parse(descriptor))
        val translated = layout.decode(report(1, 70, 0, -70), SixAxis.STILL)
        val both = layout.decode(report(2, 0, 0, 175), translated)
        assertEquals(SixAxis(tx = 0.2, tz = -0.2, rz = 0.5), both)
        assertEquals(SixAxis(rz = 0.5), layout.decode(report(1, 0, 0, 0), both))
    }

    @Test
    fun theBuiltInLayoutReadsThreeOrSixAxesInReportOne() {
        val layout = MotionLayout.THREE_D_CONNEXION
        val held = SixAxis(rx = 0.5, ry = 0.5, rz = 0.5)
        assertEquals(held.copy(tx = 1.0, ty = -1.0), layout.decode(report(1, 350, -350, 0), held))
        assertEquals(SixAxis(rz = -0.5), layout.decode(report(1, 0, 0, 0, 0, 0, -175), held))
        assertEquals(SixAxis(rx = 1.0, ry = 0.0, rz = -1.0), layout.decode(report(2, 350, 0, -350), SixAxis.STILL))
    }

    @Test
    fun unsignedRangesAndUnnumberedReportsMapAcrossMinusOneToOne() {
        // One report without an id: X and Y as unsigned bytes from 0 to 254, behind a constant byte of padding.
        val descriptor = hex("05010908a1010501750895018101" + "150026fe00750895020930093181 02".replace(" ", "") + "c0")
        val layout = assertNotNull(MotionLayout.parse(descriptor))
        assertEquals(false, layout.numbered)
        assertEquals(SixAxis(tx = -1.0, ty = 1.0), layout.decode(byteArrayOf(0x55, 0, 254.toByte()), SixAxis.STILL))
    }

    @Test
    fun aDescriptorWithoutAMultiAxisControllerGivesNoLayout() {
        // A mouse: X and Y under Generic Desktop's Mouse (0x02), not a multi-axis controller.
        assertNull(MotionLayout.parse(hex("05010902a1010901a1001581257f75089502093009318106c0c0")))
        assertNull(MotionLayout.parse(ByteArray(0)))
    }

    @Test
    fun aShortReportLeavesTheAxesItCannotHold() {
        val layout = MotionLayout.THREE_D_CONNEXION
        assertEquals(SixAxis(tx = 0.5, rz = 0.25), layout.decode(byteArrayOf(1, 175.toByte(), 0, 0), SixAxis(rz = 0.25)))
    }

    private fun report(id: Int, vararg axes: Int): ByteArray =
        byteArrayOf(id.toByte()) + axes.flatMap { listOf((it and 0xff).toByte(), (it shr 8 and 0xff).toByte()) }

    private fun hex(text: String): ByteArray = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
