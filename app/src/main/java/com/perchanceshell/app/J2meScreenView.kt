// @version 1.0.0
package com.perchanceshell.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.perchanceshell.app.j2me.J2meClient
import com.perchanceshell.app.j2me.J2meIpcContract
import kotlin.math.roundToInt

/**
 * Màn hình chạy game J2ME trong tab Màn hình:
 * - Giữ đúng tỉ lệ khung hình (fitCenter)
 * - Mặc định chỉ xem; nút Giành quyền / Trả cho AI, Dừng game, Chạy lại
 * - Hiển thị phím và điểm chạm / vuốt AI vừa dùng
 */
class J2meScreenView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private var client: J2meClient? = null
    private lateinit var statusTv: TextView
    private lateinit var badgeTv: TextView
    private lateinit var takeControlBtn: Button
    private lateinit var restartBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var dpadContainer: LinearLayout
    private lateinit var canvasView: GameSurfaceView

    private val listener = object : J2meClient.Listener {
        override fun onFrameUpdated(bitmap: Bitmap) {
            post { canvasView.updateFrame(bitmap) }
        }

        override fun onStatusChanged(status: J2meClient.StatusSnapshot) {
            post { syncUi(status) }
        }

        override fun onAiAction(marker: J2meClient.AiActionMarker) {
            post {
                badgeTv.text = "AI vừa dùng: ${marker.label}"
                badgeTv.visibility = View.VISIBLE
                canvasView.showAiMarker(marker)
            }
        }
    }

    init {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.parseColor("#0B1120"))
        buildUi()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun pill(fill: String, stroke: String, radiusDp: Int = 10): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fill))
            setStroke(dp(1), Color.parseColor(stroke))
        }

    private fun makeSmallBtn(label: String, fill: String, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            textSize = 11.5f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = pill(fill, "#44FFFFFF", 8)
            minHeight = dp(34)
            minimumHeight = dp(34)
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { onClick() }
        }

    private fun buildUi() {
        // 1. Thanh điều khiển trạng thái & quyền
        val headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        statusTv = TextView(context).apply {
            text = "J2ME: Chưa chạy game"
            textSize = 12.5f
            setTextColor(Color.WHITE)
        }
        badgeTv = TextView(context).apply {
            text = "AI đang chơi · Chế độ chỉ xem"
            textSize = 11f
            setTextColor(Color.parseColor("#5EEAD4"))
        }
        infoCol.addView(statusTv)
        infoCol.addView(badgeTv)

        takeControlBtn = makeSmallBtn("Giành quyền", "#7C3AED") {
            val c = client ?: return@makeSmallBtn
            c.userTookControl = !c.userTookControl
            syncUi(c.status)
        }
        restartBtn = makeSmallBtn("Chạy lại", "#0D9488") {
            client?.restartLast()
        }
        stopBtn = makeSmallBtn("Dừng game", "#DC2626") {
            client?.stopGame()
        }

        val lpBtn = LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { leftMargin = dp(6) }
        headerBar.addView(infoCol)
        headerBar.addView(takeControlBtn, lpBtn)
        headerBar.addView(restartBtn, lpBtn)
        headerBar.addView(stopBtn, lpBtn)
        addView(headerBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        // 2. Vùng vẽ khung hình J2ME giữ nguyên tỉ lệ
        canvasView = GameSurfaceView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        addView(canvasView)

        // 3. Bàn phím ảo cho người dùng (chỉ hiện khi Giành quyền)
        dpadContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#111827"))
            setPadding(dp(8), dp(6), dp(8), dp(6))
            visibility = View.GONE
        }
        val keys = listOf(
            "LSK" to "SOFT_LEFT",
            "◀" to "LEFT",
            "▲" to "UP",
            "OK" to "FIRE",
            "▼" to "DOWN",
            "▶" to "RIGHT",
            "RSK" to "SOFT_RIGHT"
        )
        for ((lbl, code) in keys) {
            val btn = makeSmallBtn(lbl, "#1E293B") {
                client?.sendKey(code, "press", fromAi = false)
            }
            dpadContainer.addView(
                btn,
                LayoutParams(0, dp(38), 1f).apply {
                    leftMargin = dp(2)
                    rightMargin = dp(2)
                }
            )
        }
        addView(dpadContainer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun attachClient(j2meClient: J2meClient) {
        if (client === j2meClient) return
        client?.removeListener(listener)
        client = j2meClient
        canvasView.clientRef = j2meClient
        j2meClient.addListener(listener)
    }

    override fun onDetachedFromWindow() {
        client?.removeListener(listener)
        super.onDetachedFromWindow()
    }

    private fun syncUi(status: J2meClient.StatusSnapshot) {
        val labelName = status.name.ifBlank { "J2ME" }
        val stateLabel = when (status.state) {
            "installing" -> "Đang chuyển DEX..."
            "starting" -> "Đang khởi chạy..."
            "running" -> "Đang chạy (${status.width}×${status.height})"
            "stopped" -> "Đã dừng"
            "error" -> "Lỗi: ${status.error}"
            else -> "Chờ chạy JAR"
        }
        statusTv.text = "$labelName · $stateLabel"
        statusTv.setTextColor(if (status.state == "error") Color.parseColor("#FDA4AF") else Color.WHITE)

        val userActive = client?.userTookControl == true
        takeControlBtn.text = if (userActive) "Trả cho AI" else "Giành quyền"
        takeControlBtn.background = pill(if (userActive) "#2563EB" else "#7C3AED", "#44FFFFFF", 8)
        dpadContainer.visibility = if (userActive && status.isRunning) View.VISIBLE else View.GONE
        badgeTv.text = if (userActive) {
            "Bạn đang điều khiển game"
        } else {
            client?.lastActionMarker?.let { "AI vừa dùng: ${it.label} · Chỉ xem" }
                ?: "Mặc định chỉ xem · AI tự thao tác"
        }

        restartBtn.isEnabled = status.jarPath.isNotBlank()
        stopBtn.isEnabled = status.isRunning
        canvasView.invalidate()
    }

    private inner class GameSurfaceView(context: Context) : View(context) {
        var clientRef: J2meClient? = null
        private var currentFrame: Bitmap? = null
        private val destRect = RectF()
        private val srcRect = Rect()
        private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            color = Color.parseColor("#1E293B")
        }
        private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = dp(14).toFloat()
            textAlign = Paint.Align.CENTER
        }
        private val markerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            color = Color.parseColor("#2DD4BF")
        }
        private val markerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#FDE047")
        }
        private val markerTextBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#CC0F172A")
        }
        private val markerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5EEAD4")
            textSize = dp(12).toFloat()
        }

        private var activeMarker: J2meClient.AiActionMarker? = null
        private val clearMarkerRunnable = Runnable {
            activeMarker = null
            invalidate()
        }

        fun updateFrame(bmp: Bitmap) {
            currentFrame = bmp
            invalidate()
        }

        fun showAiMarker(marker: J2meClient.AiActionMarker) {
            activeMarker = marker
            removeCallbacks(clearMarkerRunnable)
            postDelayed(clearMarkerRunnable, 2200)
            invalidate()
        }

        private fun computeDestRect(gw: Int, gh: Int) {
            val vw = width.toFloat().coerceAtLeast(1f)
            val vh = height.toFloat().coerceAtLeast(1f)
            val scale = minOf(vw / gw.toFloat(), vh / gh.toFloat())
            val dw = gw * scale
            val dh = gh * scale
            val left = (vw - dw) / 2f
            val top = (vh - dh) / 2f
            destRect.set(left, top, left + dw, top + dh)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawColor(Color.parseColor("#0B1120"))

            val c = clientRef
            val bmp = currentFrame
            val gw = (bmp?.width ?: c?.status?.width ?: 240).coerceAtLeast(1)
            val gh = (bmp?.height ?: c?.status?.height ?: 320).coerceAtLeast(1)
            computeDestRect(gw, gh)

            if (bmp != null && !bmp.isRecycled) {
                srcRect.set(0, 0, bmp.width, bmp.height)
                canvas.drawBitmap(bmp, srcRect, destRect, bmpPaint)
            } else {
                val msg = when (c?.status?.state) {
                    "installing" -> "Đang chuyển đổi JAR sang DEX..."
                    "starting" -> "Đang khởi động MIDlet..."
                    "error" -> c.status.error.ifBlank { "Lỗi khởi chạy game" }
                    else -> "Chưa có khung hình game J2ME"
                }
                canvas.drawText(msg, width / 2f, height / 2f, emptyPaint)
            }
            canvas.drawRect(destRect, borderPaint)

            val m = activeMarker
            if (m != null) {
                if (m.x >= 0f && m.y >= 0f) {
                    val sx = destRect.left + (m.x / gw.toFloat()) * destRect.width()
                    val sy = destRect.top + (m.y / gh.toFloat()) * destRect.height()
                    canvas.drawCircle(sx, sy, dp(14).toFloat(), markerRingPaint)
                    canvas.drawCircle(sx, sy, dp(4).toFloat(), markerDotPaint)
                    if (m.kind == "swipe" && m.x2 >= 0f && m.y2 >= 0f) {
                        val ex = destRect.left + (m.x2 / gw.toFloat()) * destRect.width()
                        val ey = destRect.top + (m.y2 / gh.toFloat()) * destRect.height()
                        canvas.drawLine(sx, sy, ex, ey, markerRingPaint)
                        canvas.drawCircle(ex, ey, dp(5).toFloat(), markerDotPaint)
                    }
                }
                val tw = markerTextPaint.measureText(m.label) + dp(16)
                val bx = destRect.left + dp(8)
                val by = destRect.top + dp(8)
                canvas.drawRoundRect(bx, by, bx + tw, by + dp(22), dp(6).toFloat(), dp(6).toFloat(), markerTextBg)
                canvas.drawText(m.label, bx + dp(8), by + dp(15), markerTextPaint)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val c = clientRef ?: return super.onTouchEvent(event)
            if (!c.userTookControl || !c.status.isRunning) {
                // Chế độ chỉ xem: không truyền chạm người dùng vào game
                return true
            }
            val gw = c.status.width.coerceAtLeast(1)
            val gh = c.status.height.coerceAtLeast(1)
            computeDestRect(gw, gh)
            if (destRect.width() <= 0f || destRect.height() <= 0f) return true
            val gx = (((event.x - destRect.left) / destRect.width()) * gw).roundToInt().coerceIn(0, gw - 1)
            val gy = (((event.y - destRect.top) / destRect.height()) * gh).roundToInt().coerceIn(0, gh - 1)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> c.sendPointerRaw(J2meIpcContract.POINTER_DOWN, gx, gy)
                MotionEvent.ACTION_MOVE -> c.sendPointerRaw(J2meIpcContract.POINTER_MOVE, gx, gy)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> c.sendPointerRaw(J2meIpcContract.POINTER_UP, gx, gy)
            }
            return true
        }
    }
}
