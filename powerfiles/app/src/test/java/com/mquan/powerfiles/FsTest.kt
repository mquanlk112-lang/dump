package com.mquan.powerfiles

import org.junit.Assert.assertEquals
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
}
