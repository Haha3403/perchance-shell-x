// @version 1.0.0
package com.perchanceshell.app

import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

class PlaygroundView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    interface StateListener {
        fun onHumanAction(actionDescription: String)
        fun onAiWorkStateChanged(working: Boolean, taskLabel: String)
    }

    var stateListener: StateListener? = null

    private var isAiWorking = false
    private var aiTaskLabel = ""
    private var lastActor = "Người dùng"
    private var lastActionText = "Sẵn sàng kiểm tra kết nối"

    private var boxColorHex = "#0D9488"
    private var boxMessage = "Chạm nút màu hoặc nhờ AI Perchance điều khiển thử!"
    private var sliderLevel = 60

    private val buttonCounts = linkedMapOf(
        "btn_red" to 0,
        "btn_green" to 0,
        "btn_blue" to 0,
        "btn_amber" to 0
    )

    private val switchStates = linkedMapOf(
        "switch_power" to true,
        "switch_turbo" to false,
        "switch_alert" to false
    )

    private val buttonViews = linkedMapOf<String, LinearLayout>()
    private val buttonCountViews = linkedMapOf<String, TextView>()
    private val switchViews = linkedMapOf<String, SwitchCompat>()
    private val switchCardViews = linkedMapOf<String, LinearLayout>()
    private val switchStatusViews = linkedMapOf<String, TextView>()

    private lateinit var scrollContent: ScrollView
    private lateinit var colorBoxCard: LinearLayout
    private lateinit var colorBoxTitle: TextView
    private lateinit var colorBoxMessage: TextView
    private lateinit var colorBoxMeta: TextView
    private lateinit var levelSeekBar: SeekBar
    private lateinit var levelLabel: TextView
    private lateinit var lockOverlay: FrameLayout
    private lateinit var lockTitle: TextView
    private lateinit var lockSubtitle: TextView
    private lateinit var lockPulseBar: ProgressBar
    private lateinit var tapMarkerOverlay: TapMarkerOverlay

    private var suppressSwitchCallback = false

    init {
        setBackgroundColor(Color.parseColor("#0F172A"))
        buildLayout()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun roundedBg(fillColor: Int, strokeColor: Int, radiusDp: Int = 16): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }

    private fun buildLayout() {
        scrollContent = ScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            isFillViewport = true
        }

        val rootCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }

        // 1. Khung màu sắc & thông điệp trung tâm (color_box)
        colorBoxCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = roundedBg(Color.parseColor(boxColorHex), Color.parseColor("#33FFFFFF"), 20)
        }

        colorBoxTitle = TextView(context).apply {
            text = "VÙNG XEM TƯƠNG TÁC (color_box)"
            textSize = 11f
            setTextColor(Color.parseColor("#CCFBF1"))
            letterSpacing = 0.06f
        }

        colorBoxMessage = TextView(context).apply {
            text = boxMessage
            textSize = 17f
            setTextColor(Color.WHITE)
            setPadding(0, dp(6), 0, dp(6))
        }

        colorBoxMeta = TextView(context).apply {
            text = "Màu: $boxColorHex · Thao tác cuối: $lastActor ($lastActionText)"
            textSize = 12f
            setTextColor(Color.parseColor("#E2E8F0"))
        }

        colorBoxCard.addView(colorBoxTitle)
        colorBoxCard.addView(colorBoxMessage)
        colorBoxCard.addView(colorBoxMeta)
        rootCol.addView(colorBoxCard)

        // 2. Nhóm 4 nút màu bấm thử (btn_red, btn_green, btn_blue, btn_amber)
        val buttonsHeader = TextView(context).apply {
            text = "Bảng nút màu (bấm bằng ID hoặc tọa độ)"
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(2), dp(16), dp(2), dp(8))
        }
        rootCol.addView(buttonsHeader)

        val grid = GridLayout(context).apply {
            columnCount = 2
            rowCount = 2
            useDefaultMargins = false
        }

        data class BtnSpec(val id: String, val label: String, val bg: String, val border: String)
        val btnSpecs = listOf(
            BtnSpec("btn_red", "Nút Đỏ", "#DC2626", "#FCA5A5"),
            BtnSpec("btn_green", "Nút Xanh Lá", "#16A34A", "#86EFAC"),
            BtnSpec("btn_blue", "Nút Xanh Dương", "#2563EB", "#93C5FD"),
            BtnSpec("btn_amber", "Nút Vàng Cam", "#D97706", "#FCD34D")
        )

        btnSpecs.forEachIndexed { index, spec ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(14), dp(14), dp(14))
                minimumHeight = dp(82)
                background = roundedBg(Color.parseColor(spec.bg), Color.parseColor(spec.border), 16)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (isAiWorking) return@setOnClickListener
                    triggerButtonInternal(spec.id, "Người dùng")
                    stateListener?.onHumanAction("Bấm ${spec.label} (${spec.id})")
                }
            }

            val titleTv = TextView(context).apply {
                text = spec.label
                textSize = 15f
                setTextColor(Color.WHITE)
            }
            val idTv = TextView(context).apply {
                text = "ID: ${spec.id}"
                textSize = 11f
                setTextColor(Color.parseColor("#E2E8F0"))
                setPadding(0, dp(2), 0, dp(4))
            }
            val countTv = TextView(context).apply {
                text = "Đã bấm: 0"
                textSize = 12f
                setTextColor(Color.WHITE)
            }

            card.addView(titleTv)
            card.addView(idTv)
            card.addView(countTv)

            val lp = GridLayout.LayoutParams(
                GridLayout.spec(index / 2, 1f),
                GridLayout.spec(index % 2, 1f)
            ).apply {
                width = 0
                val leftM = if (index % 2 == 0) 0 else dp(5)
                val rightM = if (index % 2 == 0) dp(5) else 0
                setMargins(leftM, dp(4), rightM, dp(6))
            }
            grid.addView(card, lp)

            buttonViews[spec.id] = card
            buttonCountViews[spec.id] = countTv
        }
        rootCol.addView(grid)

        // 3. Nhóm 3 công tắc bật/tắt (switch_power, switch_turbo, switch_alert)
        val switchHeader = TextView(context).apply {
            text = "Công tắc bật / tắt"
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(2), dp(12), dp(2), dp(8))
        }
        rootCol.addView(switchHeader)

        data class SwitchSpec(val id: String, val label: String, val onColor: String)
        val switchSpecs = listOf(
            SwitchSpec("switch_power", "Đèn Nguồn chính", "#0F766E"),
            SwitchSpec("switch_turbo", "Chế độ Tăng tốc", "#7C3AED"),
            SwitchSpec("switch_alert", "Còi Cảnh báo", "#BE123C")
        )

        for (spec in switchSpecs) {
            val isOn = switchStates[spec.id] == true
            val rowCard = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                minimumHeight = dp(58)
                background = roundedBg(
                    if (isOn) Color.parseColor(spec.onColor) else Color.parseColor("#1E293B"),
                    Color.parseColor("#334155"),
                    14
                )
            }
            val rowLp = LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleTv = TextView(context).apply {
                text = spec.label
                textSize = 14f
                setTextColor(Color.WHITE)
            }
            val statusTv = TextView(context).apply {
                text = "ID: ${spec.id} · ${if (isOn) "ĐANG BẬT" else "ĐANG TẮT"}"
                textSize = 11f
                setTextColor(Color.parseColor("#CBD5E1"))
            }
            textCol.addView(titleTv)
            textCol.addView(statusTv)

            val sw = SwitchCompat(context).apply {
                isChecked = isOn
                setOnCheckedChangeListener { _, checked ->
                    if (suppressSwitchCallback) return@setOnCheckedChangeListener
                    if (isAiWorking) {
                        suppressSwitchCallback = true
                        isChecked = !checked
                        suppressSwitchCallback = false
                        return@setOnCheckedChangeListener
                    }
                    applySwitchState(spec.id, checked, spec.onColor, "Người dùng")
                    stateListener?.onHumanAction("${if (checked) "Bật" else "Tắt"} ${spec.label}")
                }
            }

            rowCard.setOnClickListener {
                if (!isAiWorking) {
                    sw.isChecked = !sw.isChecked
                }
            }

            rowCard.addView(textCol)
            rowCard.addView(sw)
            rootCol.addView(rowCard, rowLp)

            switchViews[spec.id] = sw
            switchCardViews[spec.id] = rowCard
            switchStatusViews[spec.id] = statusTv
        }

        // 4. Thanh mức độ (slider_level)
        val sliderCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#1E293B"), Color.parseColor("#334155"), 14)
        }
        levelLabel = TextView(context).apply {
            text = "Thanh cường độ (slider_level): $sliderLevel%"
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        levelSeekBar = SeekBar(context).apply {
            max = 100
            progress = sliderLevel
            setPadding(0, dp(8), 0, dp(4))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && !isAiWorking) {
                        sliderLevel = progress
                        levelLabel.text = "Thanh cường độ (slider_level): $progress%"
                        lastActor = "Người dùng"
                        lastActionText = "Kéo mức $progress%"
                        refreshMetaText()
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (!isAiWorking) {
                        stateListener?.onHumanAction("Đặt slider_level = $sliderLevel%")
                    }
                }
            })
        }
        sliderCard.addView(levelLabel)
        sliderCard.addView(levelSeekBar)
        rootCol.addView(sliderCard)

        scrollContent.addView(rootCol)
        addView(scrollContent)

        // 5. Lớp vẽ dấu chạm của AI (Tap Crosshair)
        tapMarkerOverlay = TapMarkerOverlay(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        addView(tapMarkerOverlay)

        // 6. Lớp khóa toàn bộ vùng xem khi AI đang làm việc
        lockOverlay = FrameLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.parseColor("#CC090D16"))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            setOnTouchListener { _, _ -> true } // Chặn tuyệt đối mọi chạm của người dùng
        }

        val lockBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(22), dp(24), dp(22))
            background = roundedBg(Color.parseColor("#1E293B"), Color.parseColor("#2DD4BF"), 22)
        }
        val boxLp = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
            leftMargin = dp(24)
            rightMargin = dp(24)
        }

        lockPulseBar = ProgressBar(context).apply {
            isIndeterminate = true
        }
        lockTitle = TextView(context).apply {
            text = "AI đang làm việc..."
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#5EEAD4"))
            setPadding(0, dp(12), 0, dp(6))
        }
        lockSubtitle = TextView(context).apply {
            text = "Tạm khóa thao tác người dùng cho tới khi AI khai báo hoàn tất (done_work)."
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#E2E8F0"))
        }

        lockBox.addView(lockPulseBar)
        lockBox.addView(lockTitle)
        lockBox.addView(lockSubtitle)
        lockOverlay.addView(lockBox, boxLp)
        addView(lockOverlay)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean {
        // Nếu AI đang làm việc, chặn toàn bộ chạm từ người dùng xuống các view con
        if (isAiWorking) return true
        return super.onInterceptTouchEvent(ev)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent?): Boolean {
        if (isAiWorking) return true
        return super.onTouchEvent(event)
    }

    fun setAiWorking(working: Boolean, taskLabel: String = "") {
        isAiWorking = working
        aiTaskLabel = taskLabel.ifBlank {
            if (working) "AI đang thực hiện chuỗi thao tác trên vùng xem..." else ""
        }

        if (working) {
            lockTitle.text = "AI đang làm việc..."
            lockSubtitle.text = "$aiTaskLabel\n\nBạn tạm thời không thể tương tác cho tới khi AI báo dừng (done_work)."
            lockOverlay.visibility = View.VISIBLE
            lockOverlay.bringToFront()
        } else {
            lockOverlay.visibility = View.GONE
            lastActor = "AI"
            lastActionText = "Đã hoàn tất & mở khóa"
            refreshMetaText()
        }
        stateListener?.onAiWorkStateChanged(working, aiTaskLabel)
    }

    fun isLockedByAi(): Boolean = isAiWorking

    private fun refreshMetaText() {
        colorBoxMeta.text = "Màu: $boxColorHex · Thao tác cuối: $lastActor ($lastActionText)"
    }

    private fun triggerButtonInternal(id: String, actor: String): Boolean {
        val card = buttonViews[id] ?: return false
        val newCount = (buttonCounts[id] ?: 0) + 1
        buttonCounts[id] = newCount
        buttonCountViews[id]?.text = "Đã bấm: $newCount"

        lastActor = actor
        lastActionText = "Bấm $id (#$newCount)"
        refreshMetaText()

        ObjectAnimator.ofFloat(card, "alpha", 0.55f, 1f).apply {
            duration = 220
            start()
        }

        if (actor == "AI") {
            val loc = IntArray(2)
            val myLoc = IntArray(2)
            card.getLocationOnScreen(loc)
            getLocationOnScreen(myLoc)
            val cx = (loc[0] - myLoc[0]) + card.width / 2f
            val cy = (loc[1] - myLoc[1]) + card.height / 2f
            if (cx > 0f && cy > 0f) {
                tapMarkerOverlay.showTap(cx, cy)
            }
        }
        return true
    }

    private fun applySwitchState(id: String, checked: Boolean, onColorHex: String, actor: String) {
        switchStates[id] = checked
        switchCardViews[id]?.background = roundedBg(
            if (checked) Color.parseColor(onColorHex) else Color.parseColor("#1E293B"),
            Color.parseColor("#334155"),
            14
        )
        switchStatusViews[id]?.text = "ID: $id · ${if (checked) "ĐANG BẬT" else "ĐANG TẮT"}"
        lastActor = actor
        lastActionText = "${if (checked) "Bật" else "Tắt"} $id"
        refreshMetaText()
    }

    private fun onColorHexForSwitch(id: String): String = when (id) {
        "switch_power" -> "#0F766E"
        "switch_turbo" -> "#7C3AED"
        "switch_alert" -> "#BE123C"
        else -> "#0F766E"
    }

    fun aiTapButton(id: String): JSONObject {
        val ok = triggerButtonInternal(id, "AI")
        return JSONObject().apply {
            put("ok", ok)
            put("target", id)
            put("count", buttonCounts[id] ?: 0)
            if (!ok) put("error", "Không tìm thấy nút '$id'. Hỗ trợ: btn_red, btn_green, btn_blue, btn_amber")
        }
    }

    fun aiTapCoordinates(xNormOrPx: Float, yNormOrPx: Float, normalized: Boolean): JSONObject {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val px = if (normalized) (xNormOrPx.coerceIn(0f, 1f) * w) else xNormOrPx.coerceIn(0f, w.toFloat())
        val py = if (normalized) (yNormOrPx.coerceIn(0f, 1f) * h) else yNormOrPx.coerceIn(0f, h.toFloat())

        tapMarkerOverlay.showTap(px, py)

        // Kiểm tra chạm trúng nút hay công tắc nào trong vùng xem
        var hitId: String? = null
        val myLoc = IntArray(2)
        getLocationOnScreen(myLoc)

        for ((id, view) in buttonViews) {
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            val left = (loc[0] - myLoc[0]).toFloat()
            val top = (loc[1] - myLoc[1]).toFloat()
            if (px in left..(left + view.width) && py in top..(top + view.height)) {
                triggerButtonInternal(id, "AI")
                hitId = id
                break
            }
        }

        if (hitId == null) {
            for ((id, rowCard) in switchCardViews) {
                val loc = IntArray(2)
                rowCard.getLocationOnScreen(loc)
                val left = (loc[0] - myLoc[0]).toFloat()
                val top = (loc[1] - myLoc[1]).toFloat()
                if (px in left..(left + rowCard.width) && py in top..(top + rowCard.height)) {
                    val next = !(switchStates[id] ?: false)
                    aiToggleSwitch(id, next)
                    hitId = id
                    break
                }
            }
        }

        if (hitId == null) {
            // Gửi MotionEvent thực lên scrollContent (nếu bấm trúng SeekBar)
            val downTime = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, px, py, 0)
            val up = MotionEvent.obtain(downTime, downTime + 40, MotionEvent.ACTION_UP, px, py, 0)
            scrollContent.dispatchTouchEvent(down)
            scrollContent.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
            lastActor = "AI"
            lastActionText = "Chạm (${px.roundToInt()}, ${py.roundToInt()})"
            refreshMetaText()
        }

        return JSONObject().apply {
            put("ok", true)
            put("x", px.roundToInt())
            put("y", py.roundToInt())
            put("hit", hitId ?: "canvas")
        }
    }

    fun aiToggleSwitch(id: String, desiredState: Boolean?): JSONObject {
        val sw = switchViews[id] ?: return JSONObject().apply {
            put("ok", false)
            put("error", "Không tìm thấy công tắc '$id'. Hỗ trợ: switch_power, switch_turbo, switch_alert")
        }
        val next = desiredState ?: !(switchStates[id] ?: false)
        suppressSwitchCallback = true
        sw.isChecked = next
        suppressSwitchCallback = false
        applySwitchState(id, next, onColorHexForSwitch(id), "AI")

        return JSONObject().apply {
            put("ok", true)
            put("id", id)
            put("state", next)
        }
    }

    fun aiSetColor(colorInput: String): JSONObject {
        val hex = when (colorInput.trim().lowercase()) {
            "red", "đỏ" -> "#DC2626"
            "green", "xanh lá" -> "#16A34A"
            "blue", "xanh dương" -> "#2563EB"
            "amber", "yellow", "vàng" -> "#D97706"
            "purple", "tím" -> "#7C3AED"
            "pink", "hồng" -> "#DB2777"
            "teal", "xanh ngọc" -> "#0D9488"
            else -> colorInput.trim()
        }
        return try {
            val parsed = Color.parseColor(hex)
            boxColorHex = hex
            colorBoxCard.background = roundedBg(parsed, Color.parseColor("#44FFFFFF"), 20)
            lastActor = "AI"
            lastActionText = "Đổi màu $hex"
            refreshMetaText()
            JSONObject().apply {
                put("ok", true)
                put("color", hex)
            }
        } catch (_: IllegalArgumentException) {
            JSONObject().apply {
                put("ok", false)
                put("error", "Mã màu không hợp lệ: $colorInput")
            }
        }
    }

    fun aiSetText(message: String): JSONObject {
        boxMessage = message
        colorBoxMessage.text = message
        lastActor = "AI"
        lastActionText = "Đổi chữ thông báo"
        refreshMetaText()
        return JSONObject().apply {
            put("ok", true)
            put("text", message)
        }
    }

    fun aiSetLevel(level: Int): JSONObject {
        val clamped = level.coerceIn(0, 100)
        sliderLevel = clamped
        levelSeekBar.progress = clamped
        levelLabel.text = "Thanh cường độ (slider_level): $clamped%"
        lastActor = "AI"
        lastActionText = "Đặt cường độ $clamped%"
        refreshMetaText()
        return JSONObject().apply {
            put("ok", true)
            put("level", clamped)
        }
    }

    fun exportStateJson(): JSONObject {
        val buttonsObj = JSONObject()
        buttonCounts.forEach { (k, v) -> buttonsObj.put(k, v) }

        val switchesObj = JSONObject()
        switchStates.forEach { (k, v) -> switchesObj.put(k, v) }

        return JSONObject().apply {
            put("aiWorking", isAiWorking)
            put("aiTaskLabel", aiTaskLabel)
            put("color", boxColorHex)
            put("message", boxMessage)
            put("slider_level", sliderLevel)
            put("buttons", buttonsObj)
            put("switches", switchesObj)
            put("width", width)
            put("height", height)
        }
    }

    fun captureScreenshotDataUrl(): String {
        val w = width.coerceAtLeast(360)
        val h = height.coerceAtLeast(640)
        val rawBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(rawBitmap)
        draw(canvas)

        // Thu nhỏ về tối đa chiều rộng 480px để gửi nhẹ qua Bridge
        val targetW = 480
        val targetH = ((h.toFloat() / w.toFloat()) * targetW).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(rawBitmap, targetW, targetH, true)
        if (scaled != rawBitmap) rawBitmap.recycle()

        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos)
        scaled.recycle()
        val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        return "data:image/jpeg;base64,$b64"
    }

    private class TapMarkerOverlay(context: Context) : View(context) {
        private var tapX = -1f
        private var tapY = -1f
        private var alphaProgress = 0f

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f
            color = Color.parseColor("#2DD4BF")
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#FDE047")
        }

        private val clearRunnable = Runnable {
            tapX = -1f
            tapY = -1f
            invalidate()
        }

        fun showTap(x: Float, y: Float) {
            tapX = x
            tapY = y
            alphaProgress = 1f
            removeCallbacks(clearRunnable)
            postDelayed(clearRunnable, 1800)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (tapX >= 0f && tapY >= 0f) {
                canvas.drawCircle(tapX, tapY, 34f, ringPaint)
                canvas.drawCircle(tapX, tapY, 10f, dotPaint)
            }
        }
    }
}
