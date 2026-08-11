package uk.co.tomwilkinson.mobvoiinspector.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class FtmsCommandsTest {
    @Test
    fun `request control packet is standard opcode`() {
        assertArrayEquals(hex("00"), FtmsCommands.requestControl())
    }

    @Test
    fun `start packet is standard opcode`() {
        assertArrayEquals(hex("07"), FtmsCommands.startOrResume())
    }

    @Test
    fun `stop includes mandatory stop parameter`() {
        assertArrayEquals(hex("08 01"), FtmsCommands.stop())
    }

    @Test
    fun `target speeds use uint16 little endian hundredths`() {
        assertArrayEquals(hex("02 64 00"), FtmsCommands.setTargetSpeed(1.0))
        assertArrayEquals(hex("02 FA 00"), FtmsCommands.setTargetSpeed(2.5))
        assertArrayEquals(hex("02 58 02"), FtmsCommands.setTargetSpeed(6.0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `speed below physical limit is rejected`() {
        FtmsCommands.setTargetSpeed(0.5)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `speed above physical limit is rejected`() {
        FtmsCommands.setTargetSpeed(6.5)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non half kilomet step is rejected`() {
        FtmsCommands.setTargetSpeed(2.2)
    }
}
