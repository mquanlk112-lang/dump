package com.mquan.perfboost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class MiuiThemeTest {

    private fun backup(): File {
        val candidates = listOf(
            File("/tmp/theme_extract/Chủ đề(com.android.thememanager).bak"),
            File("/root/uploads/Chủ đề(com.android.thememanager).bak")
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    @Test
    fun extractsThemesFromRealBackup() {
        val f = backup()
        assumeTrue("backup file not available in this environment", f.exists())

        val out = File(System.getProperty("java.io.tmpdir"), "miui-test-out").apply {
            deleteRecursively()
            mkdirs()
        }
        val logs = mutableListOf<String>()
        val themes = MiuiTheme.extractBackup(f, out, logs)
        println(logs.joinToString("\n"))
        themes.forEach { t ->
            println("THEME ${t.title} | ${t.author} | codes=${t.codes}")
            println("  previews=${t.previews.size} first=${t.previews.take(3).map { it.substringAfterLast('/') }} wallpaper=${t.wallpaper} font=${t.font} icons=${t.icons}")
        }

        assertEquals(2, themes.size)
        val main = themes.first()
        assertEquals("超级Duo", main.title)
        assertTrue(main.codes.contains("lockstyle"))
        assertTrue(main.previews.isNotEmpty())
        assertNotNull(main.wallpaper)
        assertNotNull(main.icons)
        assertTrue(File(main.wallpaper!!).length() > 100_000)
        println("LIVE day=${main.liveDay} night=${main.liveNight} dock=${main.dock}")
        assertNotNull(main.liveDay)
        assertNotNull(main.liveNight)
        assertTrue(File(main.liveDay!!).length() > 100_000)
        assertTrue(File(main.liveNight!!).length() > 100_000)
        assertTrue(main.dock)

        val fontTheme = themes.first { it.title.contains("兰亭") }
        assertNotNull(fontTheme.font)
        assertTrue(File(fontTheme.font!!).length() > 1_000_000)
    }
}
