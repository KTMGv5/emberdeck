package com.emberdeck.emu

import com.emberdeck.emu.backup.SaveArchive
import com.emberdeck.emu.model.Mii
import com.emberdeck.emu.model.MiiArt
import com.emberdeck.emu.model.MiiList
import com.emberdeck.emu.model.MiiPart
import com.emberdeck.emu.model.MiiRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

class MiiTest {
    @get:Rule val folder = TemporaryFolder()

    /** The one the core gives games by itself, which came out of a real console's selector. */
    private val real = ("03001030" + "D285B6B300C8850A" + "98391EE4" + "40F407B73710" + "0000" + "A600" +
        "4300690074007200610000000000000000000000" + "4040" + "00002101" + "02684418" + "26344614" + "8112" + "1768" + "0D00" + "0029" + "0052" + "4850" +
        "66006C0054006F00620069000000000000000000").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun readsAMiiFromARealConsole() {
        assertEquals(Mii.SIZE, real.size)
        val mii = Mii(real)
        assertTrue(mii.isValid)
        assertEquals("Citra", mii.name)
        assertEquals("flTobi", mii.author)
        assertEquals(0x98391EE4.toInt(), mii.id)
        // Where the console puts the parts of a new Mii
        val usual = mapOf(
            MiiPart.HAIR to 33, MiiPart.EYE to 2, MiiPart.EYE_SIZE to 4, MiiPart.EYE_STRETCH to 3, MiiPart.EYE_TURN to 4, MiiPart.EYE_X to 2, MiiPart.EYE_Y to 12,
            MiiPart.BROW to 6, MiiPart.BROW_SIZE to 4, MiiPart.BROW_STRETCH to 3, MiiPart.BROW_TURN to 6, MiiPart.BROW_X to 2, MiiPart.BROW_Y to 10,
            MiiPart.NOSE to 1, MiiPart.NOSE_SIZE to 4, MiiPart.NOSE_Y to 9, MiiPart.MOUTH to 23, MiiPart.MOUTH_SIZE to 4, MiiPart.MOUTH_STRETCH to 3, MiiPart.MOUTH_Y to 13,
            MiiPart.MUSTACHE_SIZE to 4, MiiPart.MUSTACHE_Y to 10, MiiPart.GLASSES_SIZE to 4, MiiPart.GLASSES_Y to 10, MiiPart.MOLE_SIZE to 4, MiiPart.MOLE_X to 2, MiiPart.MOLE_Y to 20
        )
        for ((part, value) in usual) assertEquals(part.name, value, mii[part])
        assertArrayEquals(real, mii.bytes)
    }

    @Test
    fun partsDontDisturbEachOther() {
        val mii = Mii.plain()
        val values = MiiPart.entries.associateWith { Random(it.ordinal).nextInt(it.min, it.max + 1) }
        for ((part, value) in values) mii[part] = value
        mii.name = "Ember\uD83D\uDD25 and more"
        for ((part, value) in values) assertEquals(part.name, value, mii[part])
        assertEquals("Ember and ", mii.name)
        assertEquals("Emberdeck", mii.author)
        mii[MiiPart.HAIR] = 200
        assertEquals(131, mii[MiiPart.HAIR])
    }

    @Test
    fun keepsMiisWhereGamesLook() {
        val list = MiiList(folder.root)
        assertTrue(list.all().isEmpty())
        val first = list.put(Mii.plain().apply { name = "One" })!!
        val second = list.put(Mii.random().apply { name = "Two" })!!
        assertEquals(listOf(0, 1), listOf(first, second))
        assertEquals(2, list.all().values.map { it.id }.toSet().size)
        assertArrayEquals(list.all()[0]!!.maker, list.all()[1]!!.maker)
        assertTrue(list.all().values.all { it.isValid })

        val data = File(folder.root, MiiList.PATH).readBytes()
        assertEquals(MiiList.SIZE, data.size)
        // A checksum over data and its own checksum gives 0
        assertEquals(0, MiiList.checksum(data, 0, 0xC820))
        assertEquals(0, MiiList.checksum(data, 0xC820, 0xE4C0))

        // Changing one keeps who it is, and removing one moves nobody
        val before = list.all()[1]!!
        list.put(before.copy().apply { name = "Zwei" }, 1)
        assertEquals(before.id, list.all()[1]!!.id)
        list.remove(0)
        assertEquals(setOf(1), list.all().keys)
        assertEquals("Zwei", list.all()[1]!!.name)
        assertEquals(0, list.put(Mii.plain()))
        repeat(98) { list.put(Mii.plain()) }
        assertNull(list.put(Mii.plain()))
    }

    @Test
    fun neverLosesAListItCantRead() {
        val file = File(folder.root, MiiList.PATH)
        file.parentFile!!.mkdirs()
        file.writeText("something else")
        MiiList(folder.root).put(Mii.plain())
        assertEquals("something else", File(file.parentFile, "CFL_DB.old.dat").readText())
        assertEquals(1, MiiList(folder.root).all().size)
    }

    @Test
    fun miisAreInTheBackups() {
        MiiList(File(folder.root, "saves")).put(Mii.plain())
        assertEquals(listOf("saves/${MiiList.PATH}"), SaveArchive.collect(folder.root))
    }

    @Test
    fun knownChecksum() = assertEquals(0x31C3, MiiList.checksum("123456789".encodeToByteArray(), 0, 9))

    @Test
    fun readsWhatAGameWants() {
        val some = MiiRequest.read(("1\n3\n" + "0110" + "0".repeat(96) + "\nWho plays?\nPick one").encodeToByteArray())!!
        assertTrue(some.canCancel)
        assertEquals(3, some.start)
        assertEquals("Who plays?\nPick one", some.title)
        assertEquals(listOf(1, 2), (0 until 100).filter(some::takes))
        val any = MiiRequest.read(("0\n4294967295\n" + "0".repeat(100) + "\n").encodeToByteArray())!!
        assertFalse(any.canCancel)
        assertEquals(0, any.start)
        assertTrue(any.takes(7)) // a game that filled in nothing wants no limit
        assertNull(MiiRequest.read(ByteArray(0)))
    }

    @Test
    fun drawsEveryPart() {
        for (part in MiiPart.entries) for (value in part.min..part.max) {
            val mii = Mii.plain().apply { this[MiiPart.GLASSES] = 1; this[MiiPart.MOLE] = 1; this[MiiPart.BEARD] = 1; this[MiiPart.MUSTACHE] = 1; this[part] = value }
            for (shape in MiiArt.draw(mii)) {
                assertTrue("$part $value", shape.points.size >= 4 && shape.points.size % 2 == 0 && shape.points.all { it in -40f..190f })
            }
        }
        // Whatever is in a broken file
        repeat(200) { MiiArt.draw(Mii(Random(it).nextBytes(Mii.SIZE))) }
        // For looking at them: MII_SHEET=<file> writes the shapes of a few Miis
        System.getenv("MII_SHEET")?.let { File(it).writeText(sheet()) }
    }

    private fun sheet(): String {
        val dice = Random(7)
        val all = List(24) { Mii.random(dice) } + listOf(false, true).map(Mii::plain) + Mii(real) +
            (0..131 step 1).map { hair -> Mii.plain().apply { this[MiiPart.HAIR] = hair } } +
            (0..59).map { eye -> Mii.plain().apply { this[MiiPart.EYE] = eye } } +
            (0..35).map { mouth -> Mii.plain().apply { this[MiiPart.MOUTH] = mouth } } +
            (0..11).map { i -> Mii.plain().apply { this[MiiPart.FACE] = i; this[MiiPart.MAKEUP] = i; this[MiiPart.WRINKLES] = i; this[MiiPart.NOSE] = i; this[MiiPart.BROW] = i } } +
            (1..8).map { i -> Mii.plain().apply { this[MiiPart.GLASSES] = i; this[MiiPart.BEARD] = i % 6; this[MiiPart.MUSTACHE] = i % 6 } }
        return all.joinToString("\n") { mii -> MiiArt.draw(mii).joinToString(";") { "${it.color},${it.width},${it.points.joinToString(",")}" } }
    }
}
