package com.emberdeck.emu

import com.emberdeck.emu.core.ThreeDsSaves
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThreeDsSavesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val zeros = "0".repeat(32)

    private fun save(core: String, title: String = "001b5100") =
        File(tmp.root, "$core/sdmc/Nintendo 3DS/$zeros/$zeros/title/00040000/$title/data/00000001/main")

    private fun File.put(text: String, time: Long) = apply {
        parentFile!!.mkdirs()
        writeText(text)
        setLastModified(time)
    }

    @Test
    fun savesMoveToACoreThatHasNone() {
        save("Citra").put("progress", 5_000_000)
        ThreeDsSaves.sync(tmp.root, "azahar")
        assertEquals("progress", save("Azahar").readText())
        assertEquals("progress", save("Citra").readText())
    }

    @Test
    fun theNewestSaveWinsAndTheOldOneIsKept() {
        save("Citra").put("old", 5_000_000)
        save("Azahar").put("new", 9_000_000)
        ThreeDsSaves.sync(tmp.root, "azahar")
        assertEquals("new", save("Azahar").readText())
        ThreeDsSaves.sync(tmp.root, "citra")
        assertEquals("new", save("Citra").readText())
        assertEquals("old", save("3ds-replaced/Citra").readText())
    }

    @Test
    fun equalSavesAreLeftAlone() {
        save("Citra").put("progress", 5_000_000)
        ThreeDsSaves.sync(tmp.root, "azahar")
        ThreeDsSaves.sync(tmp.root, "citra")
        assertFalse(File(tmp.root, "3ds-replaced").exists())
    }
}
