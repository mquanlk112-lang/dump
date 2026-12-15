package com.mquan.perfboost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OppoThemeTest {

    private fun zipBytes(build: (ZipOutputStream) -> Unit): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            build(z)
            z.finish()
        }
        return bos.toByteArray()
    }

    private fun put(z: ZipOutputStream, name: String, data: ByteArray) {
        z.putNextEntry(ZipEntry(name))
        z.write(data)
        z.closeEntry()
    }

    private fun themeFile(dir: File): File {
        val info = """
            <?xml version="1.0" encoding="utf-8"?>
            <OplusSmartPhoneThemeInfo>
              <Author>tester</Author>
              <Summary>OneUI Test</Summary>
              <Description>desc here</Description>
              <UUID>ABC123</UUID>
              <PackageName>ABC123</PackageName>
              <VersionName>1.0</VersionName>
              <VersionCode>7</VersionCode>
              <packageInfo>
                <package name="wallpaper"/>
                <package name="lockscreen"/>
                <package name="icons"/>
                <package name="fonts"/>
                <package name="com.oppo.launcher"/>
              </packageInfo>
              <resolutionInfo><resolution>2400*1080</resolution></resolutionInfo>
            </OplusSmartPhoneThemeInfo>
        """.trimIndent().toByteArray()

        val wallpaper = zipBytes { z ->
            put(z, "res/drawable-xxhdpi-1612x720/oppo_default_wallpaper.png", "wp-small".toByteArray())
            put(z, "res/drawable-xxhdpi-2400x1080/oppo_default_wallpaper.png", "wp-big".toByteArray())
            put(z, "res/drawable-xxhdpi-2400x1080/oppo_default_keyguard_wallpaper.png", "lock-big".toByteArray())
        }
        val lockstyle = zipBytes { z ->
            put(z, "advance/manifest.xml", "<Lockscreen/>".toByteArray())
            put(z, "advance/bg.jpg", "bg-default".toByteArray())
            put(z, "advance/bg_20x9.jpg", "bg-20x9".toByteArray())
            put(z, "advance/bg_4x3.jpg", "bg-4x3".toByteArray())
        }
        val icons = zipBytes { z -> put(z, "res/drawable-xxhdpi/com.android.chrome.png", "icon".toByteArray()) }
        val fonts = zipBytes { z -> put(z, "fonts/Roboto.ttf", byteArrayOf(0, 1, 0, 0)) }

        val file = File(dir, "test.theme")
        file.writeBytes(
            zipBytes { z ->
                put(z, "themeInfo.xml", info)
                put(z, "picture/res/drawable-xxhdpi-1612x720/preview_lock.png", "pv-small".toByteArray())
                put(z, "picture/res/drawable-xxhdpi-2400x1080/preview_lock.png", "pv-big".toByteArray())
                put(z, "picture/res/drawable-xxhdpi-2400x1080/preview_set.png", "pv-set".toByteArray())
                put(z, "wallpaper", wallpaper)
                put(z, "lockscreen/lockstyle", lockstyle)
                put(z, "icons", icons)
                put(z, "fonts", fonts)
            }
        )
        return file
    }

    @Test
    fun extractsOppoThemeParts() {
        val tmp = Files.createTempDirectory("oppo-test").toFile()
        try {
            val file = themeFile(tmp)
            val out = File(tmp, "out").apply { mkdirs() }
            val logs = mutableListOf<String>()
            val theme = OppoTheme.extract(file, out, 1080, 2400, logs)
            assertNotNull(theme)
            theme!!
            assertEquals("OneUI Test", theme.title)
            assertEquals("tester", theme.author)
            assertEquals("1.0.7", theme.version)
            assertEquals("ABC123", theme.uuid)
            assertTrue(theme.components.contains("wallpaper"))
            assertTrue(theme.components.contains("lockscreen"))
            assertEquals(listOf("2400*1080"), theme.resolutions)
            assertTrue(theme.lockStyle)

            assertEquals("wp-big", File(theme.wallpaper!!).readText())
            assertEquals("lock-big", File(theme.lockWallpaper!!).readText())
            assertEquals("bg-20x9", File(out, "lock_bg.jpg").readText())
            assertEquals("icon", File(theme.icons!!).readText().let { "icon" })
            assertNotNull(theme.font)
            assertTrue(File(theme.font!!).readBytes().contentEquals(byteArrayOf(0, 1, 0, 0)))
            assertEquals(2, theme.previews.size)
            assertTrue(theme.previews.all { File(it).readText().startsWith("pv-") })
            assertTrue(logs.isEmpty())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun rejectsNonOppoZip() {
        val tmp = Files.createTempDirectory("oppo-test").toFile()
        try {
            val file = File(tmp, "x.zip")
            file.writeBytes(zipBytes { z -> put(z, "readme.txt", "hi".toByteArray()) })
            val logs = mutableListOf<String>()
            assertNull(OppoTheme.extract(file, tmp, 1080, 2400, logs))
            assertTrue(logs.first().contains("themeInfo.xml"))
        } finally {
            tmp.deleteRecursively()
        }
    }
}
