package com.mquan.perfboost

import org.junit.Assert.assertTrue
import org.junit.Test

class Ios17Test {

    @Test
    fun lockManifestHasBigClockAndUnlock() {
        val m = Ios17.lockManifest(1234L)
        assertTrue(m.contains("<Lockscreen"))
        assertTrue(m.contains("<Wallpaper src=\"bg.jpg\"/>"))
        assertTrue(m.contains("format=\"HH:mm\""))
        assertTrue(m.contains("size=\"230\""))
        assertTrue(m.contains("ExternCommand command=\"unlock\""))
        assertTrue(m.contains("Vuốt lên để mở khóa"))
    }

    @Test
    fun themeInfoDeclaresAllIosModules() {
        val modules = listOf("icons", "lockscreen", "picture", "wallpaper")
        val xml = MtzToOppo.themeInfoXml(
            "iOS 17", "PerfBoost", "desc", "UUID123", "16000",
            modules, 2400, 1080, "2026-01-01 00:00:00"
        )
        assertTrue(xml.contains("<Summary>iOS 17</Summary>"))
        assertTrue(xml.contains("<resolution>2400*1080</resolution>"))
        for (m in modules) assertTrue(xml.contains("<package name=\"$m\""))
    }

    @Test
    fun ratiosForPortraitScreen() {
        val r = MtzToOppo.ratiosFor(2400, 1080)
        assertTrue(r.contains("20x9"))
        assertTrue(r.contains("16x9"))
    }
}
