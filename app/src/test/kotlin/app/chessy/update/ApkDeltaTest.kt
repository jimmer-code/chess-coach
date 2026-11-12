package app.chessy.update

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ApkDeltaTest {
    private fun patch(newSize: Long, build: DataOutputStream.() -> Unit): ByteArray {
        val bo = ByteArrayOutputStream()
        DataOutputStream(bo).apply {
            write("CHDELTA1".toByteArray()); writeLong(newSize); build(); flush()
        }
        return bo.toByteArray()
    }

    private fun baseFile(bytes: ByteArray): RandomAccessFile {
        val f = File.createTempFile("base", ".apk").apply { deleteOnExit(); writeBytes(bytes) }
        return RandomAccessFile(f, "r")
    }

    @Test
    fun `copies and literals rebuild the new file`() {
        val base = "0123456789abcdef".toByteArray()
        val p = patch(10) {
            writeByte('C'.code); writeLong(10); writeLong(4)        // "abcd"
            writeByte('D'.code); writeInt(3); write("XYZ".toByteArray())
            writeByte('C'.code); writeLong(0); writeLong(3)         // "012"
            writeByte('E'.code)
        }
        val out = ByteArrayOutputStream()
        val n = baseFile(base).use { ApkDelta.apply(p.inputStream(), it, out) }
        assertEquals(10, n)
        assertContentEquals("abcdXYZ012".toByteArray(), out.toByteArray())
    }

    @Test
    fun `copy past the end of the installed apk is rejected`() {
        val p = patch(4) { writeByte('C'.code); writeLong(14); writeLong(4); writeByte('E'.code) }
        assertFailsWith<IOException> {
            baseFile(ByteArray(16)).use { ApkDelta.apply(p.inputStream(), it, ByteArrayOutputStream()) }
        }
    }

    @Test
    fun `wrong total size is rejected`() {
        val p = patch(5) { writeByte('D'.code); writeInt(3); write("abc".toByteArray()); writeByte('E'.code) }
        assertFailsWith<IOException> {
            baseFile(ByteArray(1)).use { ApkDelta.apply(p.inputStream(), it, ByteArrayOutputStream()) }
        }
    }

    @Test
    fun `bad magic is rejected`() {
        assertFailsWith<IOException> {
            baseFile(ByteArray(1)).use { ApkDelta.apply("NOTADELTA_______".byteInputStream(), it, ByteArrayOutputStream()) }
        }
    }

    /**
     * 和 tools/apkdelta.py 对拍：CHESSY_DELTA_CHECK="旧.apk:增量包:新.apk" 时用真包还原并比 SHA-256。
     * 平时不设就跳过。
     */
    @Test
    fun `real apk pair from apkdelta py`() {
        val spec = System.getenv("CHESSY_DELTA_CHECK") ?: return
        val (old, delta, new) = spec.split(":").map(::File)
        val md = MessageDigest.getInstance("SHA-256")
        val sink = object : java.io.OutputStream() {
            override fun write(b: Int) { md.update(b.toByte()) }
            override fun write(b: ByteArray, off: Int, len: Int) { md.update(b, off, len) }
        }
        val n = RandomAccessFile(old, "r").use { base ->
            GZIPInputStream(delta.inputStream().buffered()).use { ApkDelta.apply(it, base, sink) }
        }
        assertEquals(new.length(), n)
        val want = MessageDigest.getInstance("SHA-256").digest(new.readBytes())
        assertContentEquals(want, md.digest())
    }
}
