package com.mkm.frame.engine

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.WritableByteChannel

/** Random-access read source. On Android it wraps a FileChannel from a ParcelFileDescriptor. */
class ByteSource(val channel: FileChannel, private val closer: Closeable? = null) : Closeable {
    val size: Long get() = channel.size()

    fun read(pos: Long, len: Int): ByteArray {
        val buf = ByteBuffer.allocate(len)
        var p = pos
        while (buf.hasRemaining()) {
            val n = channel.read(buf, p)
            if (n < 0) throw Mp4Exception("نهاية الملف غير متوقعة عند $p")
            p += n
        }
        return buf.array()
    }

    /** Copy [len] bytes from [pos] to [out] using zero-copy transfer when possible. */
    fun copyTo(pos: Long, len: Long, out: WritableByteChannel) {
        var p = pos
        var left = len
        while (left > 0) {
            val n = channel.transferTo(p, left, out)
            if (n <= 0) {
                // Fallback for channels that refuse transferTo.
                val chunk = read(p, minOf(left, 4L shl 20).toInt())
                out.write(ByteBuffer.wrap(chunk))
                p += chunk.size; left -= chunk.size
            } else { p += n; left -= n }
        }
    }

    override fun close() { channel.close(); closer?.close() }

    companion object {
        fun open(file: File): ByteSource {
            val raf = RandomAccessFile(file, "r")
            return ByteSource(raf.channel, raf)
        }
    }
}

class Mp4Exception(msg: String) : Exception(msg)

internal fun ByteArray.u8(o: Int) = this[o].toInt() and 0xFF
internal fun ByteArray.u16(o: Int) = (u8(o) shl 8) or u8(o + 1)
internal fun ByteArray.u32(o: Int): Long =
    ((u8(o).toLong() shl 24) or (u8(o + 1).toLong() shl 16) or (u8(o + 2).toLong() shl 8) or u8(o + 3).toLong())
internal fun ByteArray.u64(o: Int): Long = (u32(o) shl 32) or u32(o + 4)
internal fun ByteArray.i32(o: Int): Int = u32(o).toInt()
internal fun ByteArray.fourcc(o: Int) = String(this, o, 4, Charsets.ISO_8859_1)

/** Growable big-endian writer used to build boxes. */
class ByteWriter(initial: Int = 256) {
    private var buf = ByteArray(initial)
    var size = 0; private set

    private fun ensure(n: Int) {
        if (size + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + n))
    }
    fun u8(v: Int) = apply { ensure(1); buf[size++] = v.toByte() }
    fun u16(v: Int) = apply { u8(v ushr 8); u8(v) }
    fun u32(v: Long) = apply { ensure(4); for (s in intArrayOf(24, 16, 8, 0)) buf[size++] = (v ushr s).toByte() }
    fun u32(v: Int) = u32(v.toLong() and 0xFFFFFFFFL)
    fun u64(v: Long) = apply { u32(v ushr 32); u32(v and 0xFFFFFFFFL) }
    fun bytes(b: ByteArray, off: Int = 0, len: Int = b.size - off) = apply { ensure(len); System.arraycopy(b, off, buf, size, len); size += len }
    fun fourcc(s: String) = bytes(s.toByteArray(Charsets.ISO_8859_1))
    fun zeros(n: Int) = apply { ensure(n); size += n }
    fun setU32(at: Int, v: Long) { for ((i, s) in intArrayOf(24, 16, 8, 0).withIndex()) buf[at + i] = (v ushr s).toByte() }
    fun toByteArray(): ByteArray = buf.copyOf(size)

    /** Writes a box: size placeholder, type, body produced by [body]. */
    inline fun box(type: String, body: ByteWriter.() -> Unit): ByteWriter {
        val start = size
        u32(0); fourcc(type); body()
        setU32(start, (size - start).toLong())
        return this
    }
    inline fun fullBox(type: String, version: Int, flags: Int, body: ByteWriter.() -> Unit) =
        box(type) { u8(version); u8(flags ushr 16); u8(flags ushr 8); u8(flags); body() }
}
