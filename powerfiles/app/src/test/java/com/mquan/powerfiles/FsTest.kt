package com.mquan.powerfiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FsTest {

    @Test
    fun parsesLsLineWithSpacesAndLink() {
        val line = "drwxrwx--x 2 10123 10123 4096 2024-05-01 10:20 My Folder"
        val e = Fs.parseLsLine(line, "/sdcard")
        assertNotNull(e)
        assertEquals("My Folder", e!!.name)
        assertEquals("/sdcard/My Folder", e.path)
        assertTrue(e.isDir)
        assertEquals("771", e.permOctal)
        assertEquals(10123, e.uid)
        assertEquals(4096, e.size)
    }

    @Test
    fun parsesSymlink() {
        val line = "lrwxrwxrwx 1 0 0 21 2024-05-01 10:20 sdcard -> /storage/self/primary"
        val e = Fs.parseLsLine(line, "/")
        assertNotNull(e)
        assertEquals("sdcard", e!!.name)
        assertEquals("/sdcard", e.path)
        assertTrue(e.isLink)
        assertEquals("/storage/self/primary", e.linkTarget)
    }

    @Test
    fun rejectsGarbage() {
        assertNull(Fs.parseLsLine("total 12", "/x"))
        assertNull(Fs.parseLsLine("", "/x"))
        assertNull(Fs.parseLsLine("ls: /data: Permission denied", "/x"))
    }

    @Test
    fun octalConversion() {
        assertEquals("644", Fs.modeToOctal("-rw-r--r--"))
        assertEquals("755", Fs.modeToOctal("drwxr-xr-x"))
        assertEquals("771", Fs.modeToOctal("drwxrwx--x"))
        assertEquals("000", Fs.modeToOctal("----------"))
    }

    @Test
    fun paths() {
        assertEquals("/", Fs.parent("/sdcard"))
        assertEquals("/sdcard", Fs.parent("/sdcard/Download"))
        assertEquals("/sdcard/Download", Fs.join("/sdcard", "Download"))
        assertEquals("/a", Fs.join("/", "a"))
    }

    @Test
    fun sizesAndOwners() {
        assertEquals("512 B", fmtSize(512))
        assertEquals("1.0 KB", fmtSize(1024))
        assertEquals("1.5 MB", fmtSize(1536 * 1024))
        assertEquals("root", ownerLabel(0, 0))
        assertEquals("shell", ownerLabel(2000, 2000))
        assertEquals("u0_a123", ownerLabel(10123, 10123))
    }

    @Test
    fun ownerNamesAndLocked() {
        val app = Fs.parseLsLine("drwx------ 2 u0_a123 u0_a123 4096 2024-05-01 10:20 com.example", "/data/data", null, 2000)
        assertNotNull(app)
        assertEquals(10123, app!!.uid)
        assertTrue(app.locked)

        val data = Fs.parseLsLine("drwxrwx--x 2 system system 4096 2024-05-01 10:20 data", "/", null, 2000)
        assertTrue(data!!.locked)

        val open = Fs.parseLsLine("drwxr-xr-x 2 root root 4096 2024-05-01 10:20 app", "/", null, 2000)
        assertFalse(open!!.locked)

        val asRoot = Fs.parseLsLine("drwx------ 2 u0_a123 u0_a123 4096 2024-05-01 10:20 x", "/data/data", null, 0)
        assertFalse(asRoot!!.locked)
    }

    @Test
    fun ownerParsing() {
        assertEquals(0, Fs.parseOwner("root"))
        assertEquals(2000, Fs.parseOwner("shell"))
        assertEquals(10123, Fs.parseOwner("u0_a123"))
        assertEquals(1000, Fs.parseOwner("system"))
        assertEquals(1023, Fs.parseOwner("media_rw"))
        assertEquals(5555, Fs.parseOwner("5555"))
    }
}
