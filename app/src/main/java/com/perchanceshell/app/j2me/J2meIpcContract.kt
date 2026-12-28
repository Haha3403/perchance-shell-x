// @version 1.0.2
package com.perchanceshell.app.j2me

import android.graphics.Bitmap
import java.io.File
import java.io.PrintWriter
import java.io.RandomAccessFile
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

/**
 * Giao thức IPC và vùng đệm khung hình chia sẻ giữa tiến trình chính và :j2me.
 */
object J2meIpcContract {
    const val HEADER_BYTES = 32
    const val MAX_PIXELS = 1024 * 1024
    const val FILE_SIZE = HEADER_BYTES + MAX_PIXELS * 4
    const val MAGIC = 0x4A324D45 // "J2ME"

    // Client -> HostService (:j2me)
    const val MSG_REGISTER_CLIENT = 1
    const val MSG_START_JAR = 2
    const val MSG_STOP_GAME = 3 // arg1 = 1 nếu muốn thoát hẳn tiến trình :j2me
    const val MSG_KEY_EVENT = 4
    const val MSG_POINTER_EVENT = 5
    const val MSG_FLUSH_FRAME = 6
    const val MSG_RESET_RAM = 7

    // HostService (:j2me) -> Client
    const val EVT_READY = 101
    const val EVT_STATE = 102
    const val EVT_FRAME = 103
    const val EVT_LOG = 104
    const val EVT_PROGRESS = 105

    // Pointer action types
    const val POINTER_DOWN = 0
    const val POINTER_MOVE = 1
    const val POINTER_UP = 2

    // Key action types
    const val KEY_DOWN = 0
    const val KEY_UP = 1
    const val KEY_REPEAT = 2

    fun stackTraceOf(t: Throwable, maxChars: Int = 4000): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString().trim().take(maxChars)
    }

    fun sharedFrameFile(filesDir: File): File {
        val dir = File(filesDir, "j2me_ipc").apply { mkdirs() }
        return File(dir, "framebuffer.bin")
    }

    fun mapFrameBuffer(file: File): MappedByteBuffer {
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { raf ->
            if (raf.length() < FILE_SIZE) {
                raf.setLength(FILE_SIZE.toLong())
            }
            return raf.channel.map(FileChannel.MapMode.READ_WRITE, 0, FILE_SIZE.toLong()).apply {
                order(ByteOrder.LITTLE_ENDIAN)
            }
        }
    }

    fun writeBitmap(mmap: MappedByteBuffer, seq: Int, bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0 || w.toLong() * h.toLong() > MAX_PIXELS) return false
        val argb = if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, false)
        val needBytes = w * h * 4
        val buf = ByteBuffer.allocate(needBytes)
        argb.copyPixelsToBuffer(buf)
        buf.flip()

        mmap.position(HEADER_BYTES)
        mmap.put(buf)

        mmap.putInt(0, MAGIC)
        mmap.putInt(8, w)
        mmap.putInt(12, h)
        mmap.putInt(16, needBytes)
        mmap.putInt(4, seq)
        if (argb !== bmp) argb.recycle()
        return true
    }

    fun readBitmap(mmap: MappedByteBuffer): Pair<Int, Bitmap>? {
        val magic = mmap.getInt(0)
        if (magic != MAGIC) return null
        val seq = mmap.getInt(4)
        val w = mmap.getInt(8)
        val h = mmap.getInt(12)
        val byteCount = mmap.getInt(16)
        if (w <= 0 || h <= 0 || byteCount != w * h * 4 || w.toLong() * h.toLong() > MAX_PIXELS) {
            return null
        }
        val arr = ByteArray(byteCount)
        mmap.position(HEADER_BYTES)
        mmap.get(arr)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(arr))
        return seq to bmp
    }
}
