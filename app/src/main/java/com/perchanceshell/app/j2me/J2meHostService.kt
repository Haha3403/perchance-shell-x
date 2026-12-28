// @version 1.0.3
package com.perchanceshell.app.j2me

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import java.nio.MappedByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import javax.microedition.shell.J2meRuntimeBridge

/**
 * Tiến trình cô lập (:j2me) chuyên chuyển đổi DEX, chạy MIDlet và đẩy khung hình về UI chính.
 */
class J2meHostService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val frameSeq = AtomicInteger(0)

    private var clientMessenger: Messenger? = null
    private var frameMmap: MappedByteBuffer? = null
    private lateinit var engine: J2meEngine

    private val incomingHandler = Handler(Looper.getMainLooper()) { msg ->
        when (msg.what) {
            J2meIpcContract.MSG_REGISTER_CLIENT -> {
                clientMessenger = msg.replyTo
                sendReady()
            }
            J2meIpcContract.MSG_START_JAR -> {
                val b = msg.data
                val jarPath = b.getString("jarPath").orEmpty()
                val companionJarPath = b.getString("companionJarPath").orEmpty()
                val width = b.getInt("width", 240)
                val height = b.getInt("height", 320)
                val rmsPath = b.getString("rmsDir").orEmpty()
                engine.startJarAsync(jarPath, rmsPath, width, height, companionJarPath)
            }
            J2meIpcContract.MSG_STOP_GAME -> {
                val exitProcess = msg.arg1 == 1
                engine.stopCurrentMidletInternal()
                sendState(
                    state = "stopped",
                    step = "stop_game",
                    name = "",
                    midletClass = "",
                    width = J2meRuntimeBridge.getScreenWidth(),
                    height = J2meRuntimeBridge.getScreenHeight()
                )
                if (exitProcess) {
                    mainHandler.postDelayed({
                        stopSelf()
                        Process.killProcess(Process.myPid())
                    }, 80)
                }
            }
            J2meIpcContract.MSG_KEY_EVENT -> {
                engine.dispatchKey(msg.arg1, msg.arg2)
            }
            J2meIpcContract.MSG_POINTER_EVENT -> {
                val act = msg.arg1
                val packed = msg.arg2
                val x = packed shr 16
                val y = packed and 0xFFFF
                engine.dispatchPointer(act, x, y)
            }
            J2meIpcContract.MSG_FLUSH_FRAME -> {
                engine.flushRender()
            }
            J2meIpcContract.MSG_RESET_RAM -> {
                System.gc()
                System.runFinalization()
                System.gc()
                val rt = Runtime.getRuntime()
                val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
                val maxMb = rt.maxMemory() / (1024L * 1024L)
                sendLog("memory", "Tiến trình :j2me đã GC (heap ${usedMb}/${maxMb}MB)", false)
            }
        }
        true
    }

    private val messenger = Messenger(incomingHandler)

    override fun onCreate() {
        super.onCreate()
        installHostCrashRelay()
        try {
            frameMmap = J2meIpcContract.mapFrameBuffer(J2meIpcContract.sharedFrameFile(filesDir))
        } catch (e: Exception) {
            sendLog("attach_frame", "Không mở được bộ đệm hình ảnh: ${e.message}", true, J2meIpcContract.stackTraceOf(e))
        }
        engine = J2meEngine(
            filesDir = filesDir,
            parentClassLoader = J2meHostService::class.java.classLoader ?: classLoader,
            callbacks = object : J2meEngine.Callbacks {
                override fun onFrame(bitmap: Bitmap) {
                    emitFrameToClient(bitmap)
                }

                override fun onLog(step: String, message: String, isError: Boolean, stack: String) {
                    sendLog(step, message, isError, stack)
                }

                override fun onProgress(step: String, message: String, percent: Int) {
                    sendProgress(step, message, percent)
                }

                override fun onState(
                    state: String,
                    step: String,
                    name: String,
                    midletClass: String,
                    width: Int,
                    height: Int,
                    error: String,
                    stack: String
                ) {
                    sendState(state, step, name, midletClass, width, height, error, stack)
                }
            }
        )
    }

    private fun installHostCrashRelay() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val stack = J2meIpcContract.stackTraceOf(throwable)
                val errMsg = "Crash trên luồng ${thread.name}: ${throwable.javaClass.simpleName}: ${throwable.message}"
                sendLog("runtime", errMsg, true, stack)
                sendState(
                    state = "error",
                    step = "runtime",
                    name = "",
                    midletClass = "",
                    width = J2meRuntimeBridge.getScreenWidth(),
                    height = J2meRuntimeBridge.getScreenHeight(),
                    error = errMsg,
                    stack = stack
                )
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(thread, throwable)
        }
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private fun sendToClient(msg: Message) {
        val c = clientMessenger ?: return
        try {
            c.send(msg)
        } catch (_: Exception) {
        }
    }

    private fun sendReady() {
        sendToClient(Message.obtain(null, J2meIpcContract.EVT_READY, Process.myPid(), 0))
    }

    private fun sendState(
        state: String,
        step: String,
        name: String,
        midletClass: String,
        width: Int,
        height: Int,
        error: String = "",
        stack: String = ""
    ) {
        val m = Message.obtain(null, J2meIpcContract.EVT_STATE, Process.myPid(), 0)
        m.data = Bundle().apply {
            putString("state", state)
            putString("step", step)
            putString("name", name)
            putString("midletClass", midletClass)
            putInt("width", width)
            putInt("height", height)
            if (error.isNotEmpty()) putString("error", error)
            if (stack.isNotEmpty()) putString("stack", stack)
        }
        sendToClient(m)
    }

    private fun sendLog(step: String, text: String, isError: Boolean, stack: String = "") {
        val m = Message.obtain(null, J2meIpcContract.EVT_LOG, if (isError) 1 else 0, 0)
        m.data = Bundle().apply {
            putString("step", step)
            putString("msg", text)
            if (stack.isNotEmpty()) putString("stack", stack)
        }
        sendToClient(m)
    }

    private fun sendProgress(step: String, text: String, percent: Int) {
        val m = Message.obtain(null, J2meIpcContract.EVT_PROGRESS, percent, 0)
        m.data = Bundle().apply {
            putString("step", step)
            putString("msg", text)
        }
        sendToClient(m)
    }

    private fun emitFrameToClient(bmp: Bitmap) {
        val mmap = frameMmap ?: run {
            sendLog("attach_frame", "frameMmap đang null, không thể ghi khung hình", true)
            return
        }
        val seq = frameSeq.incrementAndGet()
        if (J2meIpcContract.writeBitmap(mmap, seq, bmp)) {
            sendToClient(Message.obtain(null, J2meIpcContract.EVT_FRAME, seq, 0))
        } else {
            sendLog("attach_frame", "Không ghi được bitmap ${bmp.width}x${bmp.height} vào framebuffer", true)
        }
    }

    override fun onDestroy() {
        if (::engine.isInitialized) {
            engine.shutdown()
        }
        super.onDestroy()
    }
}
