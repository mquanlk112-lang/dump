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
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class MtzToOppoTest {

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((n, b) in entries) {
                z.putNextEntry(ZipEntry(n))
                z.write(b)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private fun mtz(entries: List<Pair<String, ByteArray>>): File {
        val f = File(Files.createTempDirectory("mtz").toFile(), "test.mtz")
        f.writeBytes(zip(*entries.toTypedArray()))
        return f
    }

    private fun entry(z: ZipFile, name: String): ByteArray? =
        z.getEntry(name)?.let { z.getInputStream(it).readBytes() }

    private val desc = """
        <theme>
        <title><![CDATA[Neon Night]]></title>
        <author><![CDATA[Tester]]></author>
        <description><![CDATA[Demo theme]]></description>
        </theme>
    """.trimIndent().toByteArray()

    @Test
    fun convertsWallpaperIconsPreviewsAndComplexLockscreen() {
        val icons = zip(
            "res/drawable-xxhdpi/com.android.chrome.png" to byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 1, 2),
            "res/drawable-xxhdpi/com.foo.bar.png" to byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 3, 4),
            ".DS_Store" to byteArrayOf(1, 2, 3)
        )
        val lock = zip(
            "advance/manifest.xml" to "<Lockscreen version=\"2\"><BinderCommand name=\"MiSteps\"/></Lockscreen>".toByteArray(),
            "advance/bg.jpg" to "LOCKBG".toByteArray(),
            "advance/time_0.png" to byteArrayOf(1, 2)
        )
        val src = mtz(
            listOf(
                "description.xml" to desc,
                "wallpaper/default_wallpaper.jpg" to "HOMEBG".toByteArray(),
                "wallpaper/default_lock_wallpaper.jpg" to "LOCKBG2".toByteArray(),
                "icons" to icons,
                "lockscreen" to lock,
                "preview/preview_lockscreen_0.jpg" to "P1".toByteArray(),
                "preview/preview_launcher_0.jpg" to "P2".toByteArray(),
                "preview/preview_icons_0.jpg" to "P3".toByteArray(),
                "preview/preview_clock_2x4_0.png" to "CLOCK".toByteArray()
            )
        )

        val out = Files.createTempDirectory("conv").toFile()
        val logs = mutableListOf<String>()
        val res = MtzToOppo.convert(src, out, 2400, 1080, "16000", logs)
        assertNotNull(logs.toString(), res)
        res!!
        assertEquals("Neon Night", res.title)
        assertEquals(listOf("icons", "lockscreen", "picture", "wallpaper"), res.modules)
        assertEquals(32, res.uuid.length)
        assertTrue(logs.any { it.contains("engine OPPO không có") })

        ZipFile(res.file).use { z ->
            val info = entry(z, "themeInfo.xml")!!.toString(Charsets.UTF_8)
            assertTrue(info.contains("<EditorVersion>16000</EditorVersion>"))
            // partial theme (wallpaper/lock/icons/picture only) -> not a global theme
            assertTrue(info.contains("<IsGlobalTheme>0</IsGlobalTheme>"))
            assertTrue(info.contains("<AutoGenerate>0</AutoGenerate>"))
            assertTrue(info.contains("<UUID>${res.uuid}</UUID>"))
            assertTrue(info.contains("<Author>Tester</Author>"))
            assertTrue(info.contains("<package name=\"wallpaper\" version=\"001\"/>"))
            assertTrue(info.contains("<package name=\"icons\" version=\"001\"/>"))
            assertTrue(info.contains("<package name=\"lockscreen\" version=\"001\"/>"))
            assertTrue(info.contains("<resolution>2400*1080</resolution>"))
            assertTrue(info.contains("<Summary>Neon Night</Summary>"))

            // wallpaper package: home + keyguard for this screen size and the generic folder
            val wpFile = File(out, "wp.zip")
            z.getInputStream(z.getEntry("wallpaper")).use { ins -> wpFile.outputStream().use { ins.copyTo(it) } }
            ZipFile(wpFile).use { w ->
                assertEquals("HOMEBG", entry(w, "res/drawable-xxhdpi-2400x1080/oppo_default_wallpaper.jpg")?.toString(Charsets.UTF_8))
                assertEquals("LOCKBG2", entry(w, "res/drawable-xxhdpi-2400x1080/oppo_default_keyguard_wallpaper.jpg")?.toString(Charsets.UTF_8))
                assertNotNull(entry(w, "res/drawable-xxhdpi/oppo_default_wallpaper.jpg"))
            }

            // icons package: PNGs kept, junk dropped
            val icFile = File(out, "ic.zip")
            z.getInputStream(z.getEntry("icons")).use { ins -> icFile.outputStream().use { ins.copyTo(it) } }
            ZipFile(icFile).use { ic ->
                assertNotNull(entry(ic, "res/drawable-xxhdpi/com.android.chrome.png"))
                assertNotNull(entry(ic, "res/drawable-xxhdpi/com.foo.bar.png"))
                assertNull(entry(ic, ".DS_Store"))
                val apps = entry(ic, "allApps.xml")!!.toString(Charsets.UTF_8)
                assertTrue(apps.contains("<icon name=\"com.android.chrome.png\" package=\"com.android.chrome\"/>"))
                assertTrue(apps.contains("<icon name=\"com.foo.bar.png\" package=\"com.foo.bar\"/>"))
            }

            // lockscreen: MIUI binder script replaced by a ColorOS lock screen on the lock wallpaper
            val lsFile = File(out, "ls.zip")
            z.getInputStream(z.getEntry("lockscreen/lockstyle")).use { ins -> lsFile.outputStream().use { ins.copyTo(it) } }
            ZipFile(lsFile).use { lz ->
                val m = entry(lz, "advance/manifest.xml")!!.toString(Charsets.UTF_8)
                assertTrue(m.contains("<Lockscreen displayDesktop=\"true\""))
                assertTrue(m.contains("src=\"bg.jpg\""))
                assertTrue(m.contains("<Unlocker"))
                assertTrue(!m.contains("BinderCommand"))
                assertEquals("LOCKBG", entry(lz, "advance/bg.jpg")?.toString(Charsets.UTF_8))
                assertNotNull(entry(lz, "advance/20x9/manifest.xml"))
                assertNotNull(entry(lz, "advance/16x9/manifest.xml"))
            }

            // previews: mapped by category, clock preview ignored, jpeg bytes stored as .png
            assertEquals("P1", entry(z, "picture/res/drawable-xxhdpi-2400x1080/preview_lock.png")?.toString(Charsets.UTF_8))
            assertEquals("P2", entry(z, "picture/res/drawable-xxhdpi-2400x1080/preview_menu.png")?.toString(Charsets.UTF_8))
            assertEquals("P3", entry(z, "picture/res/drawable-xxhdpi-2400x1080/preview_third.png")?.toString(Charsets.UTF_8))
            assertNull(entry(z, "picture/res/drawable-xxhdpi-2400x1080/preview_clock.png"))
        }

        // round trip: the OPPO parser must read the converted package
        val dir = Files.createTempDirectory("oppo").toFile()
        val l2 = mutableListOf<String>()
        val t = OppoTheme.extract(res.file, dir, 2400, 1080, l2, "MTZ → OPPO")
        assertNotNull(l2.toString(), t)
        t!!
        assertEquals("Neon Night", t.title)
        assertEquals("MTZ → OPPO", t.source)
        assertTrue(t.lockStyle)
        assertNotNull(t.wallpaper)
        assertNotNull(t.lockWallpaper)
        assertNotNull(t.icons)
        assertEquals(3, t.previews.size)
        assertEquals(listOf("icons", "lockscreen", "picture", "wallpaper"), t.components)
    }

    @Test
    fun mapsFancyIconsDirectoryLayoutToColorOsPackageIcons() {
        val icons = zip(
            "fancy_icons/com.android.camera/h.png" to "CAMERA_ICON".toByteArray(),
            "fancy_icons/com.android.settings/h.png" to "SETTINGS_ICON".toByteArray(),
            "res/drawable-xxhdpi/com.android.chrome.png" to "CHROME_ICON".toByteArray(),
            "fancy_icons/not-a-package/h.png" to "IGNORED_MAP".toByteArray()
        )
        val src = mtz(
            listOf(
                "description.xml" to desc,
                "wallpaper/default_wallpaper.jpg" to "HOME".toByteArray(),
                "Icons" to icons
            )
        )
        val out = Files.createTempDirectory("fancy-icons").toFile()
        val logs = mutableListOf<String>()
        val result = MtzToOppo.convert(src, out, 2400, 1080, "16000", logs)
        assertNotNull(logs.toString(), result)
        result!!

        ZipFile(result.file).use { theme ->
            val iconsFile = File(out, "icons-result.zip")
            theme.getInputStream(theme.getEntry("icons")).use { input ->
                iconsFile.outputStream().use { input.copyTo(it) }
            }
            ZipFile(iconsFile).use { converted ->
                assertEquals("CAMERA_ICON", entry(converted, "res/drawable-xxhdpi/com.android.camera.png")?.toString(Charsets.UTF_8))
                assertEquals("SETTINGS_ICON", entry(converted, "res/drawable-xxhdpi/com.android.settings.png")?.toString(Charsets.UTF_8))
                assertEquals("CHROME_ICON", entry(converted, "res/drawable-xxhdpi/com.android.chrome.png")?.toString(Charsets.UTF_8))
                val allApps = entry(converted, "allApps.xml")!!.toString(Charsets.UTF_8)
                assertTrue(allApps.contains("package=\"com.android.camera\""))
                assertTrue(allApps.contains("package=\"com.android.settings\""))
                assertTrue(allApps.contains("package=\"com.android.chrome\""))
                assertTrue(!allApps.contains("not-a-package"))
            }
        }
    }

    @Test
    fun keepsSimpleMamlLockscreen() {
        val simple = "<Lockscreen version=\"1\" screenWidth=\"1080\"><Wallpaper src=\"bg.jpg\"/>" +
            "<Text x=\"10\" y=\"10\" text=\"HELLO\"/><Image src=\"time_0.png\" x=\"0\" y=\"0\"/></Lockscreen>"
        val lock = zip(
            "advance/manifest.xml" to simple.toByteArray(),
            "advance/bg.jpg" to "BG".toByteArray(),
            "advance/time_0.png" to byteArrayOf(9)
        )
        val src = mtz(
            listOf(
                "description.xml" to desc,
                "wallpaper/default_wallpaper.jpg" to "HOME".toByteArray(),
                "lockscreen" to lock
            )
        )
        val out = Files.createTempDirectory("conv").toFile()
        val logs = mutableListOf<String>()
        val res = MtzToOppo.convert(src, out, 1080, 2400, "16000", logs)
        assertNotNull(logs.toString(), res)
        assertTrue(logs.any { it.contains("giữ MAML của theme") })

        ZipFile(res!!.file).use { z ->
            val lsFile = File(out, "ls2.zip")
            z.getInputStream(z.getEntry("lockscreen/lockstyle")).use { ins -> lsFile.outputStream().use { ins.copyTo(it) } }
            ZipFile(lsFile).use { lz ->
                val m = entry(lz, "advance/manifest.xml")!!.toString(Charsets.UTF_8)
                assertTrue(m.contains("HELLO"))
                assertNotNull(entry(lz, "advance/time_0.png"))
                assertNotNull(entry(lz, "advance/20x9/manifest.xml"))
                assertNotNull(entry(lz, "advance/bg.jpg"))
            }
        }
    }

    @Test
    fun portMamlAddsSrcAndUnlockerOrBailsOut() {
        val assets = setOf("bg.jpg", "bj.png")
        val simple = "<Lockscreen version=\"1\" screenWidth=\"1080\">" +
            "<Wallpaper name=\"wp\" x=\"0\" y=\"0\"></Wallpaper>" +
            "<DateTime x=\"800\" y=\"1356\" color=\"#000000\" size=\"200\" align=\"center\" format=\"H:mm\"/>" +
            "</Lockscreen>"
        val ported = MtzToOppo.portMaml(simple, "bg.jpg", assets)
        assertNotNull(ported)
        assertTrue(ported!!.contains("src=\"bg.jpg\""))
        assertTrue(ported.contains("displayDesktop=\"true\""))
        assertTrue(ported.contains("<Unlocker"))
        assertTrue(ported.contains("format=\"H:mm\""))

        val withProvider = "<Lockscreen version=\"1\"><VariableBinders><ContentProviderBinder name=\"weather\"/></VariableBinders>" +
            "<Wallpaper src=\"bg.jpg\"/></Lockscreen>"
        assertNull(MtzToOppo.portMaml(withProvider, "bg.jpg", assets))

        val gen = MtzToOppo.generatedLockscreen(simple, "bg.jpg")
        assertTrue(gen.contains("<Unlocker"))
        assertTrue(gen.contains("format=\"H:mm\""))
        assertTrue(gen.contains("size=\"200\""))
        assertTrue(ThemePatch.wellFormed(gen))
    }

    @Test
    fun fancyClockAndCalendarBecomeOppoDynamicIcons() {
        val icons = zip(
            "res/drawable-xxhdpi/com.android.deskclock.png" to "STATIC_CLOCK".toByteArray(),
            "res/drawable-xxhdpi/com.android.calendar.png" to "STATIC_CAL".toByteArray(),
            "res/drawable-xxhdpi/com.miui.gallery.png" to "GALLERY_ICON".toByteArray(),
            "fancy_icons/com.android.deskclock/bg.png" to "FANCY_BG".toByteArray(),
            "fancy_icons/com.android.deskclock/hour.png" to "HOUR_HAND".toByteArray(),
            "fancy_icons/com.android.deskclock/minute.png" to "MINUTE_HAND".toByteArray(),
            "fancy_icons/com.android.deskclock/den440/clock_bg.png" to "DENSE_BG".toByteArray(),
            "fancy_icons/com.android.calendar/Calendar_1.png" to "DAY1".toByteArray(),
            "fancy_icons/com.android.calendar/Calendar_15.png" to "DAY15".toByteArray(),
            "fancy_icons/com.android.calendar/manifest.xml" to
                ("<Icon><Image srcExp=\"'Calendar_'+#date+'.png'\"/>" +
                "<DateTime x=\"120\" y=\"58\" color=\"#ff0081ff\" size=\"39\" format=\"E\" fontFamily=\"mipro-bold\"/></Icon>").toByteArray()
        )
        val src = mtz(
            listOf(
                "description.xml" to desc,
                "wallpaper/default_wallpaper.jpg" to "HOME".toByteArray(),
                "icons" to icons
            )
        )
        val out = Files.createTempDirectory("fancy-dyn").toFile()
        val logs = mutableListOf<String>()
        val result = MtzToOppo.convert(src, out, 2400, 1080, "16000", logs)
        assertNotNull(logs.toString(), result)
        result!!

        ZipFile(result.file).use { theme ->
            val iconsFile = File(out, "icons-dyn.zip")
            theme.getInputStream(theme.getEntry("icons")).use { input ->
                iconsFile.outputStream().use { input.copyTo(it) }
            }
            ZipFile(iconsFile).use { converted ->
                // real static icons win over fancy artwork tiles
                assertEquals("STATIC_CLOCK", entry(converted, "res/drawable-xxhdpi/com.android.deskclock.png")?.toString(Charsets.UTF_8))
                assertEquals("STATIC_CLOCK", entry(converted, "res/drawable-xxhdpi/com.coloros.alarmclock.png")?.toString(Charsets.UTF_8))
                assertEquals("STATIC_CAL", entry(converted, "res/drawable-xxhdpi/com.coloros.calendar.png")?.toString(Charsets.UTF_8))
                // MIUI gallery aliased to the ColorOS gallery package
                assertEquals("GALLERY_ICON", entry(converted, "res/drawable-xxhdpi/com.coloros.gallery3d.png")?.toString(Charsets.UTF_8))
                // dynamic clock under OPPO's ic_launcher_clock fancy folder
                assertEquals("FANCY_BG", entry(converted, "fancy_icons/ic_launcher_clock/images/drawable-xxhdpi/clock_day_bg.png")?.toString(Charsets.UTF_8))
                assertEquals("HOUR_HAND", entry(converted, "fancy_icons/ic_launcher_clock/images/drawable-xxhdpi/clock_day_hour.png")?.toString(Charsets.UTF_8))
                assertEquals("MINUTE_HAND", entry(converted, "fancy_icons/ic_launcher_clock/images/drawable-xxhdpi/clock_day_minute.png")?.toString(Charsets.UTF_8))
                assertNotNull(entry(converted, "fancy_icons/ic_launcher_clock/manifest.xml"))
                assertEquals("STATIC_CLOCK", entry(converted, "res/drawable-xxhdpi/ic_launcher_clock.png")?.toString(Charsets.UTF_8))
                // dynamic calendar under OPPO's ic_launcher_calender fancy folder
                assertEquals("DAY1", entry(converted, "fancy_icons/ic_launcher_calender/images/drawable-xxhdpi/Calendar_1.png")?.toString(Charsets.UTF_8))
                assertEquals("DAY15", entry(converted, "fancy_icons/ic_launcher_calender/images/drawable-xxhdpi/Calendar_15.png")?.toString(Charsets.UTF_8))
                val calManifest = entry(converted, "fancy_icons/ic_launcher_calender/manifest.xml")!!.toString(Charsets.UTF_8)
                assertTrue(calManifest.contains("srcExp=\"'Calendar_'+#date+'.png'\""))
                assertTrue(calManifest.contains("format=\"E\""))
                assertTrue(!calManifest.contains("fontFamily"))
                assertEquals("STATIC_CAL", entry(converted, "res/drawable-xxhdpi/ic_launcher_calender.png")?.toString(Charsets.UTF_8))
                // allApps: named dynamic entries first, then package entries
                val allApps = entry(converted, "allApps.xml")!!.toString(Charsets.UTF_8)
                assertTrue(allApps.contains("<icon name=\"ic_launcher_clock.png\" package=\"com.coloros.alarmclock\"/>"))
                assertTrue(allApps.contains("<icon name=\"ic_launcher_calender.png\" package=\"com.coloros.calendar\"/>"))
                assertTrue(allApps.contains("<icon name=\"com.coloros.gallery3d.png\" package=\"com.coloros.gallery3d\"/>"))
                assertTrue(allApps.indexOf("ic_launcher_clock.png") < allApps.indexOf("com.coloros.gallery3d.png"))
            }
        }
    }

    @Test
    fun textFormatIsRewrittenToTextInPortedAndGeneratedMaml() {
        val assets = setOf("bg.jpg")
        val source = "<Lockscreen version=\"1\"><Wallpaper src=\"bg.jpg\"/>" +
            "<Text x=\"10\" y=\"20\" size=\"30\" format=\"HELLO\"/>" +
            "<DateTime x=\"100\" y=\"200\" size=\"60\" format=\"HH:mm\"/></Lockscreen>"
        val ported = MtzToOppo.portMaml(source, "bg.jpg", assets)
        assertNotNull(ported)
        assertTrue(ported!!.contains("text=\"HELLO\""))
        assertTrue(!ported.contains("<Text x=\"10\" y=\"20\" size=\"30\" format="))
        assertTrue(ported.contains("format=\"HH:mm\""))
        // native-style Unlocker, no MIUI swipe var
        assertTrue(ported.contains("<Unlocker name=\"unlocker\">"))
        assertTrue(ported.contains("-#unlocker.move_y"))
        assertTrue(!ported.contains("unlock_pan"))

        val generated = MtzToOppo.generatedLockscreen(source, "bg.jpg")
        assertTrue(generated.contains("text=\"Vuốt lên để mở khóa\""))
        assertTrue(!generated.contains("format=\"Vuốt"))
        assertTrue(ThemePatch.wellFormed(generated))
    }

    @Test
    fun fontOnlyThemeIsSkipped() {
        val src = mtz(
            listOf(
                "description.xml" to desc,
                "fonts/MyFont.ttf" to byteArrayOf(0, 1, 0, 0),
                "preview/preview_fonts_0.png" to "P".toByteArray()
            )
        )
        val out = Files.createTempDirectory("conv").toFile()
        val logs = mutableListOf<String>()
        assertNull(MtzToOppo.convert(src, out, 2400, 1080, "16000", logs))
        assertTrue(logs.any { it.contains("không có gì để tạo theme OPPO") })
    }
}
