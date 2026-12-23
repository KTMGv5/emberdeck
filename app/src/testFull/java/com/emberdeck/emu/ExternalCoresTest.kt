package com.emberdeck.emu

import com.emberdeck.emu.core.ExternalCores
import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalCoresTest {
    @Test
    fun coreManagerBuildUrlFormat() {
        val url = ExternalCores.downloadUrl("arm64-v8a", "dolphin")
        assertEquals(
            "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/dolphin_libretro_android.so.zip",
            url
        )
        val x86Url = ExternalCores.downloadUrl("x86_64", "melondsds")
        assertEquals(
            "https://buildbot.libretro.com/nightly/android/latest/x86_64/melondsds_libretro_android.so.zip",
            x86Url
        )
    }
}
