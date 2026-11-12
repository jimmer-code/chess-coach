package app.chessy.update

import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * 增量更新包的还原（生成端是 tools/apkdelta.py）。
 *
 * APK 是 zip：两个版本之间 Maia 模型、Stockfish、ONNX Runtime 这些大条目的压缩字节完全一样，
 * 变的通常只有 classes.dex 等几 MB。增量包 = 一串指令，把新 APK 从头到尾拼出来：
 * "从已安装的旧 APK 第 off 字节起抄 len 字节" 或 "下面这 len 字节照写"。
 *
 * 格式（整个文件再 gzip 一层；数字都是大端）：
 * ```
 * "CHDELTA1"  新APK大小:u64
 * 'C' off:u64 len:u64      从旧 APK 抄
 * 'D' len:u32 bytes[len]   字面数据
 * 'E'                      结束
 * ```
 * 还原出来的文件由调用方按清单里的 SHA-256 校验；对不上就改下完整包。
 */
object ApkDelta {
    private val MAGIC = "CHDELTA1".toByteArray(Charsets.US_ASCII)

    /** 读 [patch]（已解 gzip），从 [base] 抄字节，把新 APK 写到 [out]。返回写了多少字节（= 头里的新大小）。 */
    fun apply(patch: InputStream, base: RandomAccessFile, out: OutputStream, onProgress: (Long, Long) -> Unit = { _, _ -> }): Long {
        val inp = DataInputStream(patch)
        val magic = ByteArray(MAGIC.size).also { inp.readFully(it) }
        if (!magic.contentEquals(MAGIC)) throw IOException("增量包格式不对")
        val newSize = inp.readLong()
        val baseLen = base.length()
        val buf = ByteArray(256 * 1024)
        var written = 0L
        while (true) {
            when (val op = inp.readByte().toInt().toChar()) {
                'C' -> {
                    val off = inp.readLong()
                    var len = inp.readLong()
                    if (off < 0 || len < 0 || off + len > baseLen) throw IOException("增量包和已安装的版本对不上")
                    base.seek(off)
                    while (len > 0) {
                        val n = minOf(len, buf.size.toLong()).toInt()
                        base.readFully(buf, 0, n)
                        out.write(buf, 0, n)
                        len -= n; written += n
                        onProgress(written, newSize)
                    }
                }
                'D' -> {
                    var len = inp.readInt().toLong() and 0xFFFFFFFFL
                    while (len > 0) {
                        val n = minOf(len, buf.size.toLong()).toInt()
                        inp.readFully(buf, 0, n)
                        out.write(buf, 0, n)
                        len -= n; written += n
                        onProgress(written, newSize)
                    }
                }
                'E' -> break
                else -> throw IOException("增量包里有未知指令 ${op.code}")
            }
            if (written > newSize) throw IOException("增量包长度不对")
        }
        if (written != newSize) throw IOException("增量包长度不对")
        return written
    }
}
