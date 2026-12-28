// @version 1.0.3
package com.perchanceshell.app.j2me

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.StatFs
import android.util.Base64
import com.perchanceshell.app.AppLogs
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.MappedByteBuffer
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Bộ điều khiển phía tiến trình chính giao tiếp với J2meHostService (:j2me),
 * tự động dự phòng chạy J2meEngine nội bộ nếu không gắn được tiến trình :j2me.
 */
class J2meClient(
    context: Context,
    private val workspaceRoot: File,
    private val appLogs: AppLogs
) {
    private val appContext = context.applicationContext

    data class StatusSnapshot(
        val state: String = "idle", // idle | starting | installing | running | stopped | error
        val step: String = "",
        val name: String = "",
        val midletClass: String = "",
        val jarPath: String = "",
        val width: Int = 240,
        val height: Int = 320,
        val error: String = "",
        val stack: String = "",
        val hostMode: String = "" // ipc_process | in_process
    ) {
        val isRunning: Boolean get() = state == "running" || state == "installing" || state == "starting"
    }

    data class AiActionMarker(
        val kind: String, // "key" | "tap" | "swipe"
        val label: String,
        val x: Float = -1f,
        val y: Float = -1f,
        val x2: Float = -1f,
        val y2: Float = -1f,
        val timestampMs: Long = System.currentTimeMillis()
    )

    interface Listener {
        fun onFrameUpdated(bitmap: Bitmap)
        fun onStatusChanged(status: StatusSnapshot)
        fun onAiAction(marker: AiActionMarker)
        fun onProgress(step: String, message: String, percent: Int) {}
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Listener>()
    private var frameMmap: MappedByteBuffer? = null

    @Volatile var status = StatusSnapshot()
        private set

    @Volatile var latestBitmap: Bitmap? = null
        private set

    @Volatile var lastActionMarker: AiActionMarker? = null
        private set

    @Volatile var userTookControl: Boolean = false

    @Volatile private var serviceMessenger: Messenger? = null
    @Volatile private var bound = false
    @Volatile private var remoteReady = false
    @Volatile private var remotePid = 0
    @Volatile private var pendingStartArgs: Bundle? = null
    @Volatile private var pendingStop = false
    @Volatile private var usingLocalEngine = false
    @Volatile private var lastSeq = -1
    @Volatile private var frameLatch: CountDownLatch? = null
    @Volatile private var readyLatch: CountDownLatch? = null
    @Volatile private var startupLatch: CountDownLatch? = null

    private val localEngine: J2meEngine by lazy {
        J2meEngine(
            filesDir = appContext.filesDir,
            parentClassLoader = J2meClient::class.java.classLoader ?: appContext.classLoader,
            callbacks = object : J2meEngine.Callbacks {
                override fun onFrame(bitmap: Bitmap) {
                    val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                    latestBitmap = copy
                    frameLatch?.countDown()
                    listeners.forEach { it.onFrameUpdated(copy) }
                }

                override fun onLog(step: String, message: String, isError: Boolean, stack: String) {
                    val full = if (stack.isNotBlank()) "$message\n$stack" else message
                    appLogs.game("J2ME/$step", full, isError)
                }

                override fun onProgress(step: String, message: String, percent: Int) {
                    notifyProgress(step, message, percent)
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
                    handleEngineState(state, step, name, midletClass, width, height, error, stack, "in_process")
                }
            }
        )
    }

    private val screenshotFile: File by lazy {
        File(appContext.filesDir, "j2me_ipc/last_screenshot.png").apply {
            parentFile?.mkdirs()
        }
    }

    private val replyMessenger = Messenger(Handler(Looper.getMainLooper()) { msg ->
        when (msg.what) {
            J2meIpcContract.EVT_READY -> {
                remotePid = msg.arg1
                remoteReady = true
                readyLatch?.countDown()
                pendingStartArgs?.let { b ->
                    pendingStartArgs = null
                    sendCommand(J2meIpcContract.MSG_START_JAR, data = b)
                }
            }
            J2meIpcContract.EVT_LOG -> {
                val step = msg.data.getString("step").orEmpty().ifBlank { "J2ME" }
                val text = msg.data.getString("msg").orEmpty()
                val stack = msg.data.getString("stack").orEmpty()
                val isErr = msg.arg1 == 1
                val full = if (stack.isNotBlank()) "$text\n$stack" else text
                appLogs.game("J2ME/$step", full, isErr)
            }
            J2meIpcContract.EVT_PROGRESS -> {
                val step = msg.data.getString("step").orEmpty()
                val text = msg.data.getString("msg").orEmpty()
                val percent = msg.arg1
                notifyProgress(step, text, percent)
            }
            J2meIpcContract.EVT_STATE -> {
                val b = msg.data
                handleEngineState(
                    nextState = b.getString("state", "idle"),
                    step = b.getString("step").orEmpty(),
                    name = b.getString("name").orEmpty(),
                    midletClass = b.getString("midletClass").orEmpty(),
                    width = b.getInt("width", status.width),
                    height = b.getInt("height", status.height),
                    error = b.getString("error").orEmpty(),
                    stack = b.getString("stack").orEmpty(),
                    hostMode = "ipc_process"
                )
            }
            J2meIpcContract.EVT_FRAME -> {
                refreshBitmapFromSharedMemory()
            }
        }
        true
    })

    private fun handleEngineState(
        nextState: String,
        step: String,
        name: String,
        midletClass: String,
        width: Int,
        height: Int,
        error: String,
        stack: String,
        hostMode: String
    ) {
        status = status.copy(
            state = nextState,
            step = step,
            name = name.ifEmpty { status.name },
            midletClass = midletClass.ifEmpty { status.midletClass },
            width = width,
            height = height,
            error = error,
            stack = stack,
            hostMode = hostMode
        )
        if (nextState == "error" && error.isNotEmpty()) {
            val detail = if (stack.isNotBlank()) "$error\n$stack" else error
            appLogs.game("J2ME/$step", detail, true)
        }
        notifyStatus()
        if (nextState == "running" || nextState == "error" || nextState == "stopped") {
            startupLatch?.countDown()
        }
    }

    private val serviceConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            serviceMessenger = Messenger(service)
            bound = true
            sendCommand(J2meIpcContract.MSG_REGISTER_CLIENT, replyTo = replyMessenger)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceMessenger = null
            bound = false
            remoteReady = false
            val expectedStop = pendingStop
            pendingStop = false
            if (!expectedStop && status.isRunning) {
                val err = "Tiến trình game (:j2me) đã bị ngắt đột ngột"
                val st = Throwable(err).let { J2meIpcContract.stackTraceOf(it) }
                status = status.copy(
                    state = "error",
                    step = "runtime",
                    error = err,
                    stack = st
                )
                appLogs.game("J2ME/runtime", "$err — app chính vẫn an toàn", true)
                notifyStatus()
                startupLatch?.countDown()
            }
        }
    }

    private fun ensureMmap(): MappedByteBuffer? {
        if (frameMmap == null) {
            frameMmap = try {
                J2meIpcContract.mapFrameBuffer(J2meIpcContract.sharedFrameFile(appContext.filesDir))
            } catch (e: Exception) {
                appLogs.game("J2ME/attach_frame", "Lỗi map framebuffer: ${e.message}\n${J2meIpcContract.stackTraceOf(e)}", true)
                null
            }
        }
        return frameMmap
    }

    private fun refreshBitmapFromSharedMemory() {
        val mmap = ensureMmap() ?: return
        val read = try {
            J2meIpcContract.readBitmap(mmap)
        } catch (_: Exception) {
            null
        } ?: return
        val (seq, bmp) = read
        lastSeq = seq
        latestBitmap = bmp
        frameLatch?.countDown()
        listeners.forEach { it.onFrameUpdated(bmp) }
    }

    fun addListener(l: Listener) {
        listeners.addIfAbsent(l)
        latestBitmap?.let { l.onFrameUpdated(it) }
        l.onStatusChanged(status)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    private fun notifyStatus() {
        val snap = status
        listeners.forEach { it.onStatusChanged(snap) }
    }

    private fun notifyProgress(step: String, message: String, percent: Int) {
        listeners.forEach { it.onProgress(step, message, percent) }
    }

    private fun notifyAiAction(marker: AiActionMarker) {
        lastActionMarker = marker
        listeners.forEach { it.onAiAction(marker) }
    }

    private fun sendCommand(what: Int, arg1: Int = 0, arg2: Int = 0, data: Bundle? = null, replyTo: Messenger? = null): Boolean {
        val target = serviceMessenger ?: return false
        return try {
            val m = Message.obtain(null, what, arg1, arg2)
            if (data != null) m.data = data
            if (replyTo != null) m.replyTo = replyTo
            target.send(m)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun inspectServiceManifest(): String {
        return try {
            val comp = ComponentName(appContext, J2meHostService::class.java)
            val pm = appContext.packageManager
            val info = if (Build.VERSION.SDK_INT >= 33) {
                pm.getServiceInfo(comp, PackageManager.ComponentInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getServiceInfo(comp, 0)
            }
            "Service có trong Manifest (process=${info.processName}, enabled=${info.enabled}, exported=${info.exported})"
        } catch (t: Throwable) {
            "Service KHÔNG có trong APK Manifest (${t.javaClass.simpleName}: ${t.message})"
        }
    }

    fun runJar(
        relPath: String,
        width: Int = 240,
        height: Int = 320,
        waitForStartup: Boolean = false,
        companionJarRelPath: String = ""
    ): JSONObject {
        val clean = relPath.trim().trimStart('/')
        val rootPath = workspaceRoot.canonicalPath
        val targetFile = try {
            if (clean.isEmpty() || clean == ".") {
                workspaceRoot.canonicalFile
            } else {
                File(workspaceRoot, clean).canonicalFile
            }
        } catch (e: Exception) {
            return buildFailureJson("validate_jar", "Đường dẫn JAR/DEX không hợp lệ '$relPath': ${e.message}", e)
        }
        if ((targetFile.path != rootPath && !targetFile.path.startsWith(rootPath + File.separator)) || !targetFile.exists()) {
            val ex = IllegalStateException("Không tìm thấy tệp/thư mục '$relPath' trong dự án")
            return buildFailureJson("validate_jar", ex.message!!, ex)
        }
        val isSupported = targetFile.isDirectory ||
            targetFile.extension.equals("jar", ignoreCase = true) ||
            targetFile.extension.equals("dex", ignoreCase = true)
        if (!isSupported) {
            val ex = IllegalArgumentException("Tệp '$relPath' phải là .jar, .dex hoặc thư mục chứa game J2ME")
            return buildFailureJson("validate_jar", ex.message!!, ex)
        }

        val companionAbs = if (companionJarRelPath.isNotBlank()) {
            val cf = File(workspaceRoot, companionJarRelPath.trim().trimStart('/')).canonicalFile
            if (cf.path.startsWith(rootPath + File.separator) && cf.isFile) cf.absolutePath else ""
        } else ""

        val w = width.coerceIn(128, 720)
        val h = height.coerceIn(128, 1024)

        // Dừng MIDlet cũ sạch sẽ nhưng giữ nguyên kết nối :j2me nếu đang bound (tránh race killProcess)
        if (usingLocalEngine) {
            localEngine.stopCurrentMidletInternal()
        } else if (bound && serviceMessenger != null) {
            sendCommand(J2meIpcContract.MSG_STOP_GAME, arg1 = 0)
        }

        latestBitmap = null
        lastActionMarker = null
        lastSeq = -1
        ensureMmap()

        val rmsName = targetFile.nameWithoutExtension.ifBlank { targetFile.name }.ifBlank { "game" }
        val rmsDir = File(appContext.filesDir, "j2me_rms/$rmsName")
        val startBundle = Bundle().apply {
            putString("jarPath", targetFile.absolutePath)
            putString("companionJarPath", companionAbs)
            putString("rmsDir", rmsDir.absolutePath)
            putInt("width", w)
            putInt("height", h)
        }

        status = StatusSnapshot(
            state = "starting",
            step = "bind_service",
            name = rmsName,
            midletClass = "",
            jarPath = clean,
            width = w,
            height = h,
            error = "",
            stack = "",
            hostMode = if (usingLocalEngine) "in_process" else "ipc_process"
        )
        notifyStatus()
        appLogs.game("J2ME", "Yêu cầu chạy: $clean (${w}x${h})", false)

        pendingStop = false
        val startWaitLatch = CountDownLatch(1)
        startupLatch = startWaitLatch

        if (usingLocalEngine) {
            localEngine.startJarAsync(targetFile.absolutePath, rmsDir.absolutePath, w, h, companionAbs)
        } else if (bound && remoteReady && serviceMessenger != null) {
            val sent = sendCommand(J2meIpcContract.MSG_START_JAR, data = startBundle)
            if (!sent) {
                appLogs.game("J2ME/bind_service", "Gửi MSG_START_JAR qua Binder thất bại, chuyển sang chạy nội bộ", true)
                startInProcessFallback(targetFile.absolutePath, rmsDir.absolutePath, w, h, companionAbs)
            }
        } else {
            val rLatch = CountDownLatch(1)
            readyLatch = rLatch
            pendingStartArgs = startBundle

            val intent = Intent(appContext, J2meHostService::class.java)
            val ok = try {
                appContext.bindService(intent, serviceConn, Context.BIND_AUTO_CREATE)
            } catch (t: Throwable) {
                val stack = J2meIpcContract.stackTraceOf(t)
                appLogs.game("J2ME/bind_service", "bindService ném ngoại lệ: ${t.message}\n$stack", true)
                false
            }

            if (!ok) {
                pendingStartArgs = null
                val diag = inspectServiceManifest()
                val errEx = IllegalStateException("bindService(J2meHostService) trả về false · $diag")
                appLogs.game(
                    "J2ME/bind_service",
                    "${errEx.message}. Tự chuyển sang chạy trực tiếp (in-process)!\n${J2meIpcContract.stackTraceOf(errEx)}",
                    true
                )
                startInProcessFallback(targetFile.absolutePath, rmsDir.absolutePath, w, h, companionAbs)
            } else if (waitForStartup && Looper.myLooper() != Looper.getMainLooper()) {
                val gotReady = rLatch.await(4_500, TimeUnit.MILLISECONDS)
                if (!gotReady && !remoteReady) {
                    pendingStartArgs = null
                    val diag = inspectServiceManifest()
                    val timeoutEx = IllegalStateException("Timeout 4.5s chờ J2meHostService (:j2me) phản hồi EVT_READY · $diag")
                    appLogs.game(
                        "J2ME/bind_service",
                        "${timeoutEx.message}. Chuyển sang chạy trực tiếp (in-process)!\n${J2meIpcContract.stackTraceOf(timeoutEx)}",
                        true
                    )
                    try {
                        appContext.unbindService(serviceConn)
                    } catch (_: Exception) {
                    }
                    bound = false
                    serviceMessenger = null
                    startInProcessFallback(targetFile.absolutePath, rmsDir.absolutePath, w, h, companionAbs)
                }
            }
        }

        if (waitForStartup && Looper.myLooper() != Looper.getMainLooper()) {
            val finished = startWaitLatch.await(75_000, TimeUnit.MILLISECONDS)
            if (!finished && status.state != "running") {
                val timeoutEx = IllegalStateException(
                    "Timeout 75s tại bước [${status.step.ifBlank { "unknown" }}] khi khởi chạy $clean (state=${status.state})"
                )
                val stack = J2meIpcContract.stackTraceOf(timeoutEx)
                status = status.copy(
                    state = "error",
                    error = timeoutEx.message ?: "Timeout khởi chạy JAR/DEX",
                    stack = stack
                )
                appLogs.game("J2ME/${status.step.ifBlank { "timeout" }}", "${timeoutEx.message}\n$stack", true)
                notifyStatus()
                return JSONObject().apply {
                    put("ok", false)
                    put("step", status.step.ifBlank { "timeout" })
                    put("error", status.error)
                    put("stack", stack)
                    put("jar", clean)
                }
            }
        }

        if (status.state == "error") {
            return JSONObject().apply {
                put("ok", false)
                put("step", status.step)
                put("error", status.error)
                put("stack", status.stack)
                put("jar", clean)
                put("mode", status.hostMode)
            }
        }

        return JSONObject().apply {
            put("ok", true)
            put("jar", clean)
            put("name", status.name)
            put("midletClass", status.midletClass)
            put("width", w)
            put("height", h)
            put("state", status.state)
            put("mode", status.hostMode)
            put("hasFrame", latestBitmap != null)
        }
    }

    private fun startInProcessFallback(
        jarAbsPath: String,
        rmsAbsPath: String,
        w: Int,
        h: Int,
        companionJarAbs: String = ""
    ) {
        usingLocalEngine = true
        status = status.copy(hostMode = "in_process")
        localEngine.startJarAsync(jarAbsPath, rmsAbsPath, w, h, companionJarAbs)
    }

    private fun buildFailureJson(step: String, message: String, t: Throwable): JSONObject {
        val stack = J2meIpcContract.stackTraceOf(t)
        status = status.copy(
            state = "error",
            step = step,
            error = message,
            stack = stack
        )
        appLogs.game("J2ME/$step", "$message\n$stack", true)
        notifyStatus()
        return JSONObject().apply {
            put("ok", false)
            put("step", step)
            put("error", message)
            put("stack", stack)
        }
    }

    fun restartLast(): JSONObject {
        val last = status.jarPath
        if (last.isBlank()) {
            val ex = IllegalStateException("Chưa có game nào chạy gần đây")
            return JSONObject()
                .put("ok", false)
                .put("step", "validate_jar")
                .put("error", ex.message)
                .put("stack", J2meIpcContract.stackTraceOf(ex))
        }
        return runJar(last, status.width, status.height, waitForStartup = Looper.myLooper() != Looper.getMainLooper())
    }

    fun stopGame(killRemoteProcess: Boolean = false): JSONObject {
        if (status.jarPath.isBlank() && !status.isRunning && !bound && !usingLocalEngine) {
            return JSONObject().put("ok", true).put("state", "idle").put("note", "Không có game đang chạy")
        }
        stopGameInternal(silent = false, killRemoteProcess = killRemoteProcess)
        return JSONObject().apply {
            put("ok", true)
            put("state", status.state)
            put("stopped", status.jarPath)
        }
    }

    private fun stopGameInternal(silent: Boolean, killRemoteProcess: Boolean = false) {
        pendingStop = true
        pendingStartArgs = null
        if (usingLocalEngine) {
            localEngine.stopCurrentMidletInternal()
        } else if (bound) {
            sendCommand(J2meIpcContract.MSG_STOP_GAME, arg1 = if (killRemoteProcess) 1 else 0)
            if (killRemoteProcess) {
                try {
                    appContext.unbindService(serviceConn)
                } catch (_: Exception) {
                }
                bound = false
                remoteReady = false
                serviceMessenger = null
                remotePid = 0
            }
        }
        if (!silent) {
            status = status.copy(state = "stopped", step = "stop_game", error = "", stack = "")
            appLogs.game("J2ME/stop_game", "Đã dừng game ${status.name}", false)
            notifyStatus()
        }
    }

    fun statusJson(): JSONObject {
        val s = status
        return JSONObject().apply {
            put("ok", true)
            put("running", s.isRunning)
            put("state", s.state)
            if (s.step.isNotEmpty()) put("step", s.step)
            put("name", s.name)
            put("midletClass", s.midletClass)
            put("jarPath", s.jarPath)
            put("width", s.width)
            put("height", s.height)
            put("hasFrame", latestBitmap != null)
            put("userControlled", userTookControl)
            if (s.hostMode.isNotEmpty()) put("mode", s.hostMode)
            if (s.error.isNotEmpty()) put("error", s.error)
            if (s.stack.isNotEmpty()) put("stack", s.stack)
        }
    }

    fun parseKeyCode(rawCode: String): Int? {
        val trimmed = rawCode.trim()
        trimmed.toIntOrNull()?.let { return it }
        return when (trimmed.uppercase(Locale.ROOT)) {
            "UP", "KEY_UP", "KEY_UP_ARROW" -> -1
            "DOWN", "KEY_DOWN", "KEY_DOWN_ARROW" -> -2
            "LEFT", "KEY_LEFT", "KEY_LEFT_ARROW" -> -3
            "RIGHT", "KEY_RIGHT", "KEY_RIGHT_ARROW" -> -4
            "FIRE", "KEY_FIRE", "OK", "SELECT", "ENTER", "CENTER" -> -5
            "SOFT_LEFT", "SOFT1", "LSK", "MENU", "KEY_SOFT_LEFT" -> -6
            "SOFT_RIGHT", "SOFT2", "RSK", "BACK", "KEY_SOFT_RIGHT" -> -7
            "CLEAR", "DEL", "KEY_CLEAR" -> -8
            "STAR", "KEY_STAR", "*" -> 42
            "POUND", "HASH", "KEY_POUND", "#" -> 35
            "NUM0", "KEY_NUM0" -> 48
            "NUM1", "KEY_NUM1" -> 49
            "NUM2", "KEY_NUM2" -> 50
            "NUM3", "KEY_NUM3" -> 51
            "NUM4", "KEY_NUM4" -> 52
            "NUM5", "KEY_NUM5" -> 53
            "NUM6", "KEY_NUM6" -> 54
            "NUM7", "KEY_NUM7" -> 55
            "NUM8", "KEY_NUM8" -> 56
            "NUM9", "KEY_NUM9" -> 57
            else -> if (trimmed.length == 1 && trimmed[0] in '0'..'9') trimmed[0].code else null
        }
    }

    private fun notRunningError(actionLabel: String): JSONObject {
        val msg = "Chưa có game J2ME đang chạy để $actionLabel (state=${status.state}" +
            (if (status.error.isNotBlank()) ", error=${status.error}" else "") + ")"
        val stack = status.stack.ifBlank { J2meIpcContract.stackTraceOf(IllegalStateException(msg)) }
        appLogs.game("J2ME/input", msg, true)
        return JSONObject().apply {
            put("ok", false)
            put("step", "game_input")
            put("error", msg)
            put("stack", stack)
        }
    }

    private fun dispatchKeyLowLevel(keyCode: Int, action: Int) {
        if (usingLocalEngine) {
            localEngine.dispatchKey(keyCode, action)
        } else {
            sendCommand(J2meIpcContract.MSG_KEY_EVENT, keyCode, action)
        }
    }

    fun sendKey(rawCode: String, action: String = "press", fromAi: Boolean = true): JSONObject {
        if (!status.isRunning) {
            return notRunningError("gửi phím '$rawCode'")
        }
        val keyCode = parseKeyCode(rawCode) ?: run {
            val err = "Mã phím không hợp lệ: '$rawCode'"
            val stack = J2meIpcContract.stackTraceOf(IllegalArgumentException(err))
            appLogs.game("J2ME/input", err, true)
            return JSONObject().put("ok", false).put("step", "game_input").put("error", err).put("stack", stack)
        }
        val act = action.trim().lowercase(Locale.ROOT).ifEmpty { "press" }

        when (act) {
            "down" -> dispatchKeyLowLevel(keyCode, J2meIpcContract.KEY_DOWN)
            "up" -> dispatchKeyLowLevel(keyCode, J2meIpcContract.KEY_UP)
            "repeat" -> dispatchKeyLowLevel(keyCode, J2meIpcContract.KEY_REPEAT)
            "press" -> {
                dispatchKeyLowLevel(keyCode, J2meIpcContract.KEY_DOWN)
                mainHandler.postDelayed({
                    if (status.isRunning) {
                        dispatchKeyLowLevel(keyCode, J2meIpcContract.KEY_UP)
                    }
                }, 90L)
            }
            else -> {
                val err = "action phải là press | down | up (nhận '$action')"
                val stack = J2meIpcContract.stackTraceOf(IllegalArgumentException(err))
                return JSONObject().put("ok", false).put("step", "game_input").put("error", err).put("stack", stack)
            }
        }

        if (fromAi) {
            notifyAiAction(AiActionMarker(kind = "key", label = "${rawCode.uppercase(Locale.ROOT)} ($act)"))
        }
        return JSONObject().apply {
            put("ok", true)
            put("code", keyCode)
            put("rawCode", rawCode)
            put("action", act)
        }
    }

    private fun toGameCoords(x: Float, y: Float, normalized: Boolean?): Pair<Int, Int> {
        val w = status.width.coerceAtLeast(1)
        val h = status.height.coerceAtLeast(1)
        val isNorm = normalized ?: (
            x in 0f..1f && y in 0f..1f &&
                (x != x.roundToInt().toFloat() || y != y.roundToInt().toFloat() || (x in 0.01f..0.99f && y in 0.01f..0.99f))
            )
        val gx = if (isNorm) (x.coerceIn(0f, 1f) * (w - 1)).roundToInt() else x.roundToInt().coerceIn(0, w - 1)
        val gy = if (isNorm) (y.coerceIn(0f, 1f) * (h - 1)).roundToInt() else y.roundToInt().coerceIn(0, h - 1)
        return gx to gy
    }

    fun sendTap(x: Float, y: Float, normalized: Boolean? = null, fromAi: Boolean = true): JSONObject {
        if (!status.isRunning) {
            return notRunningError("chạm ($x, $y)")
        }
        val (gx, gy) = toGameCoords(x, y, normalized)
        sendPointerRaw(J2meIpcContract.POINTER_DOWN, gx, gy)
        mainHandler.postDelayed({
            if (status.isRunning) {
                sendPointerRaw(J2meIpcContract.POINTER_UP, gx, gy)
            }
        }, 65L)

        if (fromAi) {
            notifyAiAction(AiActionMarker(kind = "tap", label = "Tap ($gx,$gy)", x = gx.toFloat(), y = gy.toFloat()))
        }
        return JSONObject().apply {
            put("ok", true)
            put("x", gx)
            put("y", gy)
        }
    }

    fun sendPointerRaw(action: Int, gx: Int, gy: Int) {
        if (!status.isRunning) return
        val cx = gx.coerceIn(0, status.width.coerceAtLeast(1) - 1)
        val cy = gy.coerceIn(0, status.height.coerceAtLeast(1) - 1)
        if (usingLocalEngine) {
            localEngine.dispatchPointer(action, cx, cy)
        } else {
            val packed = (cx shl 16) or (cy and 0xFFFF)
            sendCommand(J2meIpcContract.MSG_POINTER_EVENT, action, packed)
        }
    }

    fun sendSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 220L, normalized: Boolean? = null, fromAi: Boolean = true): JSONObject {
        if (!status.isRunning) {
            return notRunningError("vuốt ($x1,$y1 -> $x2,$y2)")
        }
        val (sx, sy) = toGameCoords(x1, y1, normalized)
        val (ex, ey) = toGameCoords(x2, y2, normalized)
        val ms = durationMs.coerceIn(60L, 2000L)
        val steps = 6
        val stepDelay = ms / steps

        sendPointerRaw(J2meIpcContract.POINTER_DOWN, sx, sy)
        for (i in 1 until steps) {
            val t = i.toFloat() / steps.toFloat()
            val ix = (sx + (ex - sx) * t).roundToInt()
            val iy = (sy + (ey - sy) * t).roundToInt()
            mainHandler.postDelayed({
                sendPointerRaw(J2meIpcContract.POINTER_MOVE, ix, iy)
            }, stepDelay * i)
        }
        mainHandler.postDelayed({
            sendPointerRaw(J2meIpcContract.POINTER_UP, ex, ey)
        }, ms)

        if (fromAi) {
            notifyAiAction(
                AiActionMarker(
                    kind = "swipe",
                    label = "Swipe ($sx,$sy)->($ex,$ey)",
                    x = sx.toFloat(),
                    y = sy.toFloat(),
                    x2 = ex.toFloat(),
                    y2 = ey.toFloat()
                )
            )
        }
        return JSONObject().apply {
            put("ok", true)
            put("x1", sx)
            put("y1", sy)
            put("x2", ex)
            put("y2", ey)
            put("ms", ms)
        }
    }

    fun saveAndEncodePng(bitmap: Bitmap): Pair<String, File> {
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
        val bytes = baos.toByteArray()
        screenshotFile.writeBytes(bytes)
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        return "data:image/png;base64,$b64" to screenshotFile
    }

    fun getLastScreenshotFile(): File? = if (screenshotFile.isFile) screenshotFile else null

    fun flushAndCaptureGameBitmap(waitMs: Long = 400L): Bitmap? {
        if (!status.isRunning) return latestBitmap
        val latch = CountDownLatch(1)
        frameLatch = latch
        if (usingLocalEngine) {
            localEngine.flushRender()
        } else {
            sendCommand(J2meIpcContract.MSG_FLUSH_FRAME)
        }
        try {
            latch.await(waitMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        frameLatch = null
        if (!usingLocalEngine) {
            refreshBitmapFromSharedMemory()
        }
        return latestBitmap
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }

    private fun round1(bytes: Long): Double = ((bytes.toDouble() / (1024.0 * 1024.0)) * 10.0).roundToInt() / 10.0

    fun memoryStatusJson(): JSONObject {
        val rt = Runtime.getRuntime()
        val maxHeap = rt.maxMemory()
        val totalHeap = rt.totalMemory()
        val freeHeap = rt.freeMemory()
        val usedHeap = (totalHeap - freeHeap).coerceAtLeast(0L)
        val freeHeadroom = (maxHeap - usedHeap).coerceAtLeast(0L)
        val usedPct = if (maxHeap > 0L) ((usedHeap * 100.0) / maxHeap).roundToInt() else 0

        val nativeAllocated = Debug.getNativeHeapAllocatedSize()
        val nativeTotal = Debug.getNativeHeapSize()

        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)

        val stat = StatFs(appContext.filesDir.absolutePath)
        val diskAvailBytes = stat.availableBytes
        val diskTotalBytes = stat.totalBytes

        val filesDir = appContext.filesDir
        val dexDir = File(filesDir, "j2me_dex_cache")
        val buildCacheDir = File(filesDir, "j2me_build_cache")
        val logsDir = File(filesDir, "app_logs")

        return JSONObject().apply {
            put("ok", true)
            put("heap", JSONObject().apply {
                put("usedMb", round1(usedHeap))
                put("allocatedMb", round1(totalHeap))
                put("maxMb", round1(maxHeap))
                put("freeHeadroomMb", round1(freeHeadroom))
                put("usedPercent", usedPct)
            })
            put("nativeHeap", JSONObject().apply {
                put("allocatedMb", round1(nativeAllocated))
                put("sizeMb", round1(nativeTotal))
            })
            put("deviceRam", JSONObject().apply {
                put("availableMb", round1(mi.availMem))
                put("totalMb", round1(mi.totalMem))
                put("lowMemory", mi.lowMemory)
                put("thresholdMb", round1(mi.threshold))
            })
            put("storage", JSONObject().apply {
                put("availableMb", round1(diskAvailBytes))
                put("totalMb", round1(diskTotalBytes))
                put("workspaceMb", round1(dirSizeBytes(workspaceRoot)))
                put("dexCacheMb", round1(dirSizeBytes(dexDir)))
                put("buildCacheMb", round1(dirSizeBytes(buildCacheDir)))
                put("logsMb", round1(dirSizeBytes(logsDir)))
            })
            put("process", JSONObject().apply {
                put("hostMode", status.hostMode.ifBlank { if (usingLocalEngine) "in_process" else "ipc_process" })
                put("remoteBound", bound)
                put("remotePid", remotePid)
                put("gameRunning", status.isRunning)
                put("gameState", status.state)
            })
        }
    }

    fun resetRamJson(args: JSONObject): JSONObject {
        val stopGame = args.optBoolean("stopGame", false)
        val killRemote = args.optBoolean("killRemote", stopGame)
        val clearTemp = args.optBoolean("clearTemp", true)
        val clearDexCache = args.optBoolean("clearDexCache", false)

        val before = memoryStatusJson()
        var removedFiles = 0

        if (stopGame && (status.isRunning || bound || usingLocalEngine)) {
            stopGameInternal(silent = false, killRemoteProcess = killRemote)
        } else if (bound && !usingLocalEngine) {
            sendCommand(J2meIpcContract.MSG_RESET_RAM)
        }

        if (!status.isRunning) {
            latestBitmap?.let {
                if (!it.isRecycled) {
                    // Không recycle trực tiếp nếu view đang vẽ; chỉ thả tham chiếu để GC thu hồi
                }
            }
            latestBitmap = null
        }

        val filesDir = appContext.filesDir
        val dexDir = File(filesDir, "j2me_dex_cache")
        val buildCacheDir = File(filesDir, "j2me_build_cache")

        if (clearTemp) {
            buildCacheDir.listFiles()?.forEach { f ->
                if (f.isDirectory && f.name.startsWith("classes_")) {
                    if (f.deleteRecursively()) removedFiles++
                }
            }
            dexDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".tmp.dex")) {
                    f.setWritable(true)
                    if (f.delete()) removedFiles++
                }
            }
        }
        if (clearDexCache && dexDir.isDirectory) {
            dexDir.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".dex")) {
                    f.setWritable(true)
                    if (f.delete()) removedFiles++
                }
            }
        }

        System.gc()
        System.runFinalization()
        System.gc()

        val after = memoryStatusJson()
        val beforeUsed = before.optJSONObject("heap")?.optDouble("usedMb", 0.0) ?: 0.0
        val afterUsed = after.optJSONObject("heap")?.optDouble("usedMb", 0.0) ?: 0.0
        val freedMb = (((beforeUsed - afterUsed) * 10.0).roundToInt() / 10.0)

        appLogs.app(
            "Memory",
            "reset_ram: heap ${beforeUsed}MB -> ${afterUsed}MB (giải phóng ${freedMb}MB), dọn $removedFiles mục tạm",
            false
        )

        return JSONObject().apply {
            put("ok", true)
            put("freedHeapMb", freedMb)
            put("clearedTempCount", removedFiles)
            put("stoppedGame", stopGame)
            put("clearDexCache", clearDexCache)
            put("before", before)
            put("after", after)
        }
    }
}
