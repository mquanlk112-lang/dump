package com.mquan.powerfiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveTest {

    private fun tmp(): File = Files.createTempDirectory("pf").toFile()

    private fun tree(): File {
        val root = tmp()
        File(root, "dir/sub").mkdirs()
        File(root, "a.txt").writeText("hello")
        File(root, "dir/b.txt").writeText("world")
        File(root, "dir/sub/c.bin").writeBytes(ByteArray(2000) { it.toByte() })
        return root
    }

    @Test
    fun zipRoundTrip() {
        val root = tree()
        val out = File(tmp(), "test.zip")
        assertNull(Archive.createZip(listOf(File(root, "a.txt"), File(root, "dir")), root, out))
        assertTrue(out.length() > 0)
        assertEquals("zip", Archive.detectFormat(out))

        val listing = Archive.list(out)
        assertNull(listing.error)
        assertEquals("zip", listing.format)
        val names = listing.items.map { it.path }.toSet()
        assertTrue(names.contains("a.txt"))
        assertTrue(names.contains("dir/b.txt"))
        assertTrue(names.contains("dir/sub/c.bin"))

        val dest = File(tmp(), "out")
        assertNull(Archive.extract(out, dest))
        assertEquals("hello", File(dest, "a.txt").readText())
        assertEquals("world", File(dest, "dir/b.txt").readText())
        assertEquals(2000, File(dest, "dir/sub/c.bin").length())
    }

    @Test
    fun zipOnlySingleEntry() {
        val root = tree()
        val out = File(tmp(), "one.zip")
        assertNull(Archive.createZip(listOf(File(root, "dir")), root, out))
        val dest = File(tmp(), "out")
        assertNull(Archive.extract(out, dest, "dir/b.txt"))
        assertTrue(File(dest, "dir/b.txt").exists())
        assertFalse(File(dest, "dir/sub/c.bin").exists())
    }

    @Test
    fun tarGzRoundTripAndLongNames() {
        val root = tmp()
        val deep = "dir/" + (1..12).joinToString("/") { "segment$it" }
        File(root, deep).mkdirs()
        File(root, "a.txt").writeText("tar")
        File(root, "$deep/long.txt").writeText("long name works")
        val out = File(tmp(), "test.tar.gz")
        assertNull(Archive.createTarGz(listOf(File(root, "a.txt"), File(root, "dir")), root, out))
        assertEquals("tar.gz", Archive.detectFormat(out))

        val listing = Archive.list(out)
        assertNull(listing.error)
        val names = listing.items.map { it.path }.toSet()
        assertTrue(names.contains("a.txt"))
        assertTrue(names.contains("$deep/long.txt"))

        val dest = File(tmp(), "out")
        assertNull(Archive.extract(out, dest))
        assertEquals("tar", File(dest, "a.txt").readText())
        assertEquals("long name works", File(dest, "$deep/long.txt").readText())
    }

    @Test
    fun plainTarDetectedByMagic() {
        val root = tree()
        val out = File(tmp(), "raw.bin")
        val entries = mutableListOf<Pair<File, String>>()
        entries += File(root, "a.txt") to "a.txt"
        GZIPOutputStream(out.outputStream()).use { gz -> Tar.write(entries, gz) }
        // gz with a non .gz name must still sniff the ustar magic
        assertEquals("tar.gz", Archive.detectFormat(out))
        val listing = Archive.list(out)
        assertEquals(listOf("a.txt"), listing.items.map { it.path })
    }

    @Test
    fun singleGzExtracts() {
        val dir = tmp()
        val gz = File(dir, "note.txt.gz")
        GZIPOutputStream(gz.outputStream()).use { it.write("compressed text".toByteArray()) }
        assertEquals("gz", Archive.detectFormat(gz))
        val dest = File(dir, "out")
        assertNull(Archive.extract(gz, dest))
        assertEquals("compressed text", File(dest, "note.txt").readText())
    }

    @Test
    fun zipSlipIsRejected() {
        val dir = tmp()
        val evil = File(dir, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("../escape.txt"))
            z.write("bad".toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("ok.txt"))
            z.write("good".toByteArray())
            z.closeEntry()
        }
        val dest = File(dir, "out")
        val err = Archive.extract(evil, dest)
        assertNotNull(err)
        assertTrue(err!!.contains("không an toàn"))
        assertFalse(File(dir, "escape.txt").exists())
    }

    @Test
    fun tarSlipIsRejected() {
        val dir = tmp()
        val src = File(dir, "src")
        src.mkdirs()
        File(src, "x.txt").writeText("x")
        val tar = File(dir, "t.tar.gz")
        // hand-written tar with ../ entry
        GZIPOutputStream(tar.outputStream()).use { gz ->
            val h = ByteArray(512)
            val n = "../../escape.txt".toByteArray()
            System.arraycopy(n, 0, h, 0, n.size)
            val mode = "0000644".toByteArray(); System.arraycopy(mode, 0, h, 100, mode.size)
            val size = "00000000003".toByteArray(); System.arraycopy(size, 0, h, 124, size.size)
            h[156] = '0'.code.toByte()
            for (i in 148 until 156) h[i] = ' '.code.toByte()
            var sum = 0
            for (b in h) sum += b.toInt() and 0xff
            val cs = String.format("%06o", sum) + "\u0000 "
            for (i in 0 until 8) h[148 + i] = cs[i].code.toByte()
            gz.write(h)
            gz.write("bad".toByteArray())
            gz.write(ByteArray(509))
            gz.write(ByteArray(1024))
        }
        val dest = File(dir, "out")
        val err = Archive.extract(tar, dest)
        assertNotNull(err)
        assertFalse(File(dir, "escape.txt").exists())
    }

    @Test
    fun isArchiveByExtension() {
        assertTrue(Archive.isArchive("a.zip"))
        assertTrue(Archive.isArchive("Theme.MTZ"))
        assertTrue(Archive.isArchive("x.tar.gz"))
        assertFalse(Archive.isArchive("photo.png"))
        assertFalse(Archive.isArchive("notes.txt"))
    }
}
