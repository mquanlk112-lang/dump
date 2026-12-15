package com.mquan.powerfiles

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Minimal ustar/GNU/pax tar reader + ustar writer (no external dependency, works offline). */
internal object Tar {

    class Entry(val name: String, val size: Long, val type: Char, val link: String, val mode: Int)

    private class Counting(val ins: InputStream) : InputStream() {
        var count = 0L

        override fun read(): Int {
            val b = ins.read()
            if (b >= 0) count++
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = ins.read(b, off, len)
            if (n > 0) count += n
            return n
        }

        fun skipExact(n: Long) {
            var left = n
            val buf = ByteArray(8192)
            while (left > 0) {
                val want = minOf(buf.size.toLong(), left).toInt()
                val r = read(buf, 0, want)
                if (r < 0) break
                left -= r
            }
        }
    }

    private fun readFully(ins: InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = ins.read(buf, off, buf.size - off)
            if (n < 0) return false
            off += n
        }
        return true
    }

    private fun cstr(b: ByteArray, off: Int, len: Int): String {
        var end = off
        val max = minOf(off + len, b.size)
        while (end < max && b[end].toInt() != 0) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }

    private fun octal(b: ByteArray, off: Int, len: Int): Long {
        var v = 0L
        var started = false
        for (i in off until minOf(off + len, b.size)) {
            val c = b[i].toInt() and 0xff
            if (c == 0) {
                if (started) break else continue
            }
            if (c == ' '.code) continue
            val d = c - '0'.code
            if (d !in 0..7) break
            v = v * 8 + d
            started = true
        }
        return v
    }

    private fun paxValue(txt: String, key: String): String? {
        for (line in txt.split('\n')) {
            val sp = line.indexOf(' ')
            if (sp <= 0) continue
            val kv = line.substring(sp + 1)
            if (kv.startsWith("$key=")) return kv.substring(key.length + 1)
        }
        return null
    }

    private fun pad(size: Long): Long = (512 - (size % 512)) % 512

    fun forEach(input: InputStream, onEntry: (Entry, InputStream) -> Unit): Boolean {
        val c = Counting(input)
        val hdr = ByteArray(512)
        var longName: String? = null
        var paxPath: String? = null
        var paxSize: Long? = null
        try {
            while (true) {
                if (!readFully(c, hdr)) return true
                if (hdr.all { it == 0.toByte() }) return true
                val type = hdr[156].toInt().toChar()
                val size0 = octal(hdr, 124, 12)
                val name0 = cstr(hdr, 0, 100)
                val prefix = if (String(hdr, 257, 5, Charsets.US_ASCII) == "ustar") cstr(hdr, 345, 155) else ""
                val baseName = if (prefix.isNotEmpty()) "$prefix/$name0" else name0
                val mode = octal(hdr, 100, 8).toInt()

                if (type == 'L' || type == 'x' || type == 'g') {
                    val cap = minOf(size0, 1L shl 20).toInt()
                    val data = ByteArray(cap)
                    if (!readFully(c, data)) return true
                    val skip = (size0 - cap) + pad(size0)
                    if (skip > 0) c.skipExact(skip)
                    if (type == 'L') {
                        longName = String(data, Charsets.UTF_8).trimEnd('\u0000')
                    } else if (type == 'x') {
                        val txt = String(data, Charsets.UTF_8)
                        paxValue(txt, "path")?.let { paxPath = it }
                        paxValue(txt, "size")?.toLongOrNull()?.let { paxSize = it }
                    }
                    continue
                }

                val name = paxPath ?: longName ?: baseName
                val size = paxSize ?: size0
                paxPath = null
                longName = null
                paxSize = null
                val entry = Entry(name, size, type, cstr(hdr, 157, 100), mode)
                val before = c.count
                onEntry(entry, c)
                val consumed = c.count - before
                val rest = size - consumed
                if (rest > 0) c.skipExact(rest)
                val padLen = pad(size)
                if (padLen > 0) c.skipExact(padLen)
            }
        } catch (t: Throwable) {
            return false
        }
    }

    private fun put(b: ByteArray, off: Int, len: Int, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        val n = minOf(bytes.size, len - 1)
        System.arraycopy(bytes, 0, b, off, n)
    }

    private fun putOctal(b: ByteArray, off: Int, len: Int, v: Long) {
        val s = java.lang.Long.toOctalString(v).padStart(len - 1, '0')
        val bytes = s.toByteArray(Charsets.US_ASCII)
        val n = minOf(bytes.size, len - 1)
        System.arraycopy(bytes, bytes.size - n, b, off, n)
        b[off + len - 1] = 0
    }

    fun write(entries: List<Pair<File, String>>, out: OutputStream) {
        for ((f, name) in entries) writeOne(f, name, out)
        out.write(ByteArray(1024))
    }

    private fun writeOne(f: File, rawName: String, out: OutputStream) {
        val dir = f.isDirectory
        val size = if (dir) 0L else f.length()
        val h = ByteArray(512)
        var name = rawName.trimStart('/')
        var prefix = ""
        if (name.toByteArray(Charsets.UTF_8).size > 100) {
            val idx = name.lastIndexOf('/', minOf(name.length - 1, 155))
            if (idx > 0) {
                prefix = name.substring(0, idx)
                name = name.substring(idx + 1)
            }
        }
        put(h, 0, 100, name)
        putOctal(h, 100, 8, if (dir) 493 else 420)
        putOctal(h, 108, 8, 0)
        putOctal(h, 116, 8, 0)
        putOctal(h, 124, 12, size)
        putOctal(h, 136, 12, f.lastModified() / 1000)
        h[156] = (if (dir) '5' else '0').code.toByte()
        put(h, 257, 6, "ustar")
        h[263] = '0'.code.toByte()
        h[264] = '0'.code.toByte()
        put(h, 345, 155, prefix)
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        var sum = 0
        for (b in h) sum += b.toInt() and 0xff
        val cs = String.format("%06o", sum) + "\u0000 "
        for (i in 0 until 8) h[148 + i] = cs[i].code.toByte()
        out.write(h)
        if (!dir) {
            f.inputStream().use { it.copyTo(out, 1 shl 16) }
            val padLen = ((512 - (size % 512)) % 512).toInt()
            if (padLen > 0) out.write(ByteArray(padLen))
        }
    }
}

/** Archive engine: zip (also apk/jar/mtz/theme), tar, tar.gz/tgz and single .gz. */
object Archive {

    data class Item(val path: String, val size: Long, val dir: Boolean, val packed: Long = -1)
    data class Listing(val format: String, val items: List<Item>, val error: String? = null)

    fun isArchive(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".zip") || n.endsWith(".tar") || n.endsWith(".tar.gz") || n.endsWith(".tgz") ||
            n.endsWith(".gz") || n.endsWith(".apk") || n.endsWith(".jar") || n.endsWith(".mtz") ||
            n.endsWith(".theme") || n.endsWith(".itz")
    }

    fun detectFormat(file: File): String? {
        val head = ByteArray(512)
        val n = try {
            file.inputStream().use { it.read(head) }
        } catch (t: Throwable) {
            -1
        }
        if (n < 0) return null
        if (n >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return "zip"
        val name = file.name.lowercase()
        if (n >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()) {
            if (name.endsWith(".tar.gz") || name.endsWith(".tgz")) return "tar.gz"
            return try {
                GZIPInputStream(FileInputStream(file)).use { ins ->
                    val b = ByteArray(512)
                    var r = 0
                    while (r < 512) {
                        val x = ins.read(b, r, 512 - r)
                        if (x < 0) break
                        r += x
                    }
                    if (r >= 262 && String(b, 257, 5, Charsets.US_ASCII) == "ustar") "tar.gz" else "gz"
                }
            } catch (t: Throwable) {
                "gz"
            }
        }
        if (n >= 262 && String(head, 257, 5, Charsets.US_ASCII) == "ustar") return "tar"
        return when {
            name.endsWith(".tar") -> "tar"
            name.endsWith(".zip") || name.endsWith(".apk") || name.endsWith(".jar") ||
                name.endsWith(".mtz") || name.endsWith(".theme") || name.endsWith(".itz") -> "zip"
            name.endsWith(".gz") -> "gz"
            else -> null
        }
    }

    private fun openTar(file: File, gz: Boolean): InputStream {
        val base = FileInputStream(file)
        return if (gz) GZIPInputStream(BufferedInputStream(base, 1 shl 16)) else BufferedInputStream(base, 1 shl 16)
    }

    internal fun cleanName(raw: String): String {
        var s = raw.replace('\\', '/')
        while (s.startsWith("./")) s = s.substring(2)
        return s.trimStart('/').trimEnd('/')
    }

    internal fun safeChild(dest: File, name: String): File? {
        val clean = cleanName(name)
        if (clean.isEmpty()) return null
        if (clean.split('/').any { it == ".." }) return null
        val base = try { dest.canonicalFile } catch (t: Throwable) { dest.absoluteFile }
        val target = try { File(dest, clean).canonicalFile } catch (t: Throwable) { return null }
        return if (target.path == base.path || target.path.startsWith(base.path + File.separator)) target else null
    }

    private fun gzOutName(name: String): String {
        val lower = name.lowercase()
        val out = if (lower.endsWith(".gz")) name.substring(0, name.length - 3) else "$name.out"
        return out.ifBlank { "output" }
    }

    fun list(file: File): Listing {
        val fmt = detectFormat(file) ?: return Listing("", emptyList(), "Không nhận dạng được định dạng nén")
        return try {
            when (fmt) {
                "zip" -> ZipFile(file).use { z ->
                    val items = z.entries().asSequence().map {
                        Item(cleanName(it.name), if (it.isDirectory) 0 else it.size, it.isDirectory, it.compressedSize)
                    }.filter { it.path.isNotEmpty() }
                        .sortedWith(compareBy({ !it.dir }, { it.path.lowercase() })).toList()
                    Listing(fmt, items)
                }
                "tar", "tar.gz" -> {
                    val items = mutableListOf<Item>()
                    openTar(file, fmt == "tar.gz").use { ins ->
                        Tar.forEach(ins) { e, _ ->
                            when (e.type) {
                                '5' -> items += Item(cleanName(e.name), 0, true)
                                '0', '\u0000', '7' -> items += Item(cleanName(e.name), e.size, false)
                                else -> {}
                            }
                        }
                    }
                    Listing(fmt, items.sortedWith(compareBy({ !it.dir }, { it.path.lowercase() })))
                }
                "gz" -> Listing(fmt, listOf(Item(gzOutName(file.name), 0, false)))
                else -> Listing(fmt, emptyList(), "Chưa hỗ trợ định dạng $fmt")
            }
        } catch (t: Throwable) {
            Listing(fmt, emptyList(), "Lỗi đọc file nén: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun extract(file: File, dest: File, onlyPath: String? = null, onProgress: (String) -> Unit = {}): String? {
        val fmt = detectFormat(file) ?: return "Không nhận dạng được định dạng nén"
        return try {
            when (fmt) {
                "zip" -> extractZip(file, dest, onlyPath, onProgress)
                "tar", "tar.gz" -> extractTar(file, fmt == "tar.gz", dest, onlyPath, onProgress)
                "gz" -> extractGz(file, dest, onProgress)
                else -> "Chưa hỗ trợ giải nén $fmt"
            }
        } catch (t: Throwable) {
            "Lỗi giải nén: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun copyN(ins: InputStream, out: OutputStream, n: Long) {
        var left = n
        val buf = ByteArray(1 shl 16)
        while (left > 0) {
            val want = minOf(buf.size.toLong(), left).toInt()
            val r = ins.read(buf, 0, want)
            if (r < 0) break
            out.write(buf, 0, r)
            left -= r
        }
    }

    private fun extractZip(file: File, dest: File, onlyPath: String?, onProgress: (String) -> Unit): String? {
        dest.mkdirs()
        ZipFile(file).use { z ->
            var n = 0
            for (e in z.entries()) {
                val name = cleanName(e.name)
                if (name.isEmpty()) continue
                if (onlyPath != null && name != onlyPath && !name.startsWith("$onlyPath/")) continue
                val out = safeChild(dest, name) ?: return "Đường dẫn không an toàn trong file nén: ${e.name}"
                if (e.isDirectory) {
                    out.mkdirs()
                    continue
                }
                out.parentFile?.mkdirs()
                z.getInputStream(e).use { ins -> out.outputStream().use { os -> ins.copyTo(os, 1 shl 16) } }
                n++
                if (n % 25 == 0) onProgress("Đã giải nén $n file…")
            }
            onProgress("Xong: $n file")
        }
        return null
    }

    private fun extractTar(
        file: File,
        gz: Boolean,
        dest: File,
        onlyPath: String?,
        onProgress: (String) -> Unit
    ): String? {
        dest.mkdirs()
        var n = 0
        var bad: String? = null
        openTar(file, gz).use { ins ->
            Tar.forEach(ins) { e, data ->
                val name = cleanName(e.name)
                if (name.isEmpty()) return@forEach
                if (onlyPath != null && name != onlyPath && !name.startsWith("$onlyPath/")) return@forEach
                if (e.type == '5') {
                    safeChild(dest, name)?.mkdirs()
                    return@forEach
                }
                if (e.type != '0' && e.type != '\u0000' && e.type != '7') return@forEach
                val out = safeChild(dest, name)
                if (out == null) {
                    bad = "Đường dẫn không an toàn: ${e.name}"
                    return@forEach
                }
                out.parentFile?.mkdirs()
                out.outputStream().use { os -> copyN(data, os, e.size) }
                n++
                if (n % 25 == 0) onProgress("Đã giải nén $n file…")
            }
        }
        bad?.let { return it }
        onProgress("Xong: $n file")
        return null
    }

    private fun extractGz(file: File, dest: File, onProgress: (String) -> Unit): String? {
        dest.mkdirs()
        val out = File(dest, gzOutName(file.name))
        GZIPInputStream(BufferedInputStream(FileInputStream(file), 1 shl 16)).use { ins ->
            out.outputStream().use { os -> ins.copyTo(os, 1 shl 16) }
        }
        onProgress("Xong: ${out.name}")
        return null
    }

    fun createZip(sources: List<File>, base: File, out: File, onProgress: (String) -> Unit = {}): String? {
        return try {
            out.parentFile?.mkdirs()
            ZipOutputStream(BufferedOutputStream(FileOutputStream(out))).use { zos ->
                for (f in sources) addZip(zos, f, relPath(f, base), onProgress)
            }
            null
        } catch (t: Throwable) {
            "Lỗi nén zip: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    private fun addZip(zos: ZipOutputStream, f: File, name: String, onProgress: (String) -> Unit) {
        if (f.isDirectory) {
            zos.putNextEntry(ZipEntry("$name/"))
            zos.closeEntry()
            f.listFiles()?.sortedBy { it.name }?.forEach { addZip(zos, it, "$name/${it.name}", onProgress) }
        } else {
            zos.putNextEntry(ZipEntry(name))
            f.inputStream().use { it.copyTo(zos, 1 shl 16) }
            zos.closeEntry()
            onProgress("+ $name")
        }
    }

    private fun relPath(f: File, base: File): String {
        val bp = base.absolutePath.trimEnd('/') + "/"
        val fp = f.absolutePath
        return if (fp.startsWith(bp)) fp.substring(bp.length) else f.name
    }

    private fun collect(f: File, base: File, list: MutableList<Pair<File, String>>) {
        list += f to relPath(f, base)
        if (f.isDirectory) f.listFiles()?.sortedBy { it.name }?.forEach { collect(it, base, list) }
    }

    fun createTarGz(sources: List<File>, base: File, out: File, onProgress: (String) -> Unit = {}): String? {
        return try {
            out.parentFile?.mkdirs()
            val entries = mutableListOf<Pair<File, String>>()
            for (f in sources) collect(f, base, entries)
            GZIPOutputStream(BufferedOutputStream(FileOutputStream(out))).use { gz -> Tar.write(entries, gz) }
            null
        } catch (t: Throwable) {
            "Lỗi nén tar.gz: ${t.message ?: t.javaClass.simpleName}"
        }
    }

    /**
     * Extracts [file] into [destPath]. If the app cannot write there directly (e.g. /data/local/tmp,
     * /data/data/…), extracts into [tmpDir] first and copies the tree through the shell.
     */
    fun extractTo(
        file: File,
        destPath: String,
        tmpDir: File,
        onlyPath: String? = null,
        onLog: (String) -> Unit = {}
    ): Boolean {
        val dest = File(destPath)
        if (dest.isDirectory && dest.canWrite()) {
            val err = extract(file, dest, onlyPath, onLog)
            if (err != null) {
                onLog("✗ $err")
                return false
            }
            onLog("✓ Đã giải nén vào $destPath")
            return true
        }
        if (!Fs.privileged()) {
            onLog("✗ Không ghi được vào $destPath (cần Shizuku hoặc Root)")
            return false
        }
        val tmp = File(tmpDir, "x" + System.currentTimeMillis())
        tmp.mkdirs()
        val err = extract(file, tmp, onlyPath, onLog)
        if (err != null) {
            tmp.deleteRecursively()
            onLog("✗ $err")
            return false
        }
        val ok = Fs.copyTreePriv(tmp, destPath)
        tmp.deleteRecursively()
        if (!ok) {
            onLog("✗ Không chép được vào $destPath")
            return false
        }
        onLog("✓ Đã giải nén vào $destPath")
        return true
    }
}
