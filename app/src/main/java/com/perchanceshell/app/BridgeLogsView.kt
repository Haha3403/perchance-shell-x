// @version 1.0.10
package com.perchanceshell.app

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import kotlin.math.roundToInt

class BridgeLogsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ScrollView(context, attrs) {

    var onSimulateCommand: ((cmd: String, args: JSONObject) -> JSONObject)? = null
    var onSwitchToPlayground: (() -> Unit)? = null
    var onSwitchToGame: (() -> Unit)? = null
    var onPushPromptToChat: ((prompt: String, autoSend: Boolean) -> Unit)? = null
    var onCopyPromptArmed: (() -> Unit)? = null
    var onPermissionsChangedByUser: (() -> Unit)? = null
    var onBindPermissions: BridgePermissions? = null

    private var appLogsRef: AppLogs? = null
    private var workspaceRef: Workspace? = null
    private var activeFilter: String = "all"
    private val filterButtons = linkedMapOf<String, Button>()

    private lateinit var logContainer: LinearLayout
    private lateinit var pendingBannerBtn: Button
    private lateinit var swControl: SwitchCompat
    private lateinit var swAutoLock: SwitchCompat
    private lateinit var swOneShot: SwitchCompat
    private lateinit var swAutoReply: SwitchCompat
    private lateinit var autoReplyStatusTv: TextView
    private var isSyncingPermissions = false

    private val logs = mutableListOf<BridgeLogItem>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingRefresh = false
    private var activeDetailDialog: AlertDialog? = null

    init {
        setBackgroundColor(Color.parseColor("#0F172A"))
        isFillViewport = true
        buildUi()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun cardBg(fillHex: String = "#1E293B", strokeHex: String = "#334155"): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }

    private fun smallBg(fillHex: String, strokeHex: String): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(8).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }

    private fun makeActionButton(label: String, bgHex: String, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            textSize = 12.5f
            isAllCaps = false
            setTextColor(Color.WHITE)
            minimumHeight = dp(44)
            background = cardBg(bgHex, "#33FFFFFF")
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onClick() }
        }

    private fun makeCompactButton(label: String, bgHex: String, strokeHex: String, onClick: () -> Unit): Button =
        Button(context).apply {
            text = label
            textSize = 11.5f
            isAllCaps = false
            setTextColor(Color.WHITE)
            minHeight = dp(34)
            minimumHeight = dp(34)
            minWidth = 0
            minimumWidth = 0
            background = smallBg(bgHex, strokeHex)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener { onClick() }
        }

    private fun buildUi() {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }

        // 1. Thẻ hướng dẫn & Copy Prompt cho Perchance.org
        val promptCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = cardBg("#112233", "#0D9488")
        }
        val promptTitle = TextView(context).apply {
            text = "Kết nối AI & J2ME IDE (Perchance.org)"
            textSize = 15f
            setTextColor(Color.parseColor("#5EEAD4"))
        }
        val promptDesc = TextView(context).apply {
            text = "Mặc định ĐANG KHÓA mỗi khi mở app để tránh tự nhắn tin. Bấm 1 trong 2 nút dưới sẽ mở khóa cho AI tự trả [APP_RESULT] đúng 1 lượt duy nhất rồi tự khóa lại. Prompt đã kèm lệnh giải nén ZIP, convert DEX và dọn RAM."
            textSize = 12.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, dp(6), 0, dp(10))
        }
        val pushAndSendBtn = makeActionButton("Đẩy Prompt vào chat AI & Gửi", "#0D9488") {
            val prompt = buildSamplePrompt()
            onBindPermissions?.armSingleTurn()
            onBindPermissions?.let { syncPermissions(it) }
            onCopyPromptArmed?.invoke()
            copyPlainText("Perchance Bridge Prompt", prompt, "Đã đẩy Prompt & mở khóa tự nhắn 1 lượt!")
            onPushPromptToChat?.invoke(prompt, true)
        }
        val copyOnlyBtn = makeActionButton("Chỉ sao chép Prompt (mở khóa 1 lượt tự trả)", "#334155") {
            copySamplePrompt()
        }
        val pushLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        promptCard.addView(promptTitle)
        promptCard.addView(promptDesc)
        promptCard.addView(pushAndSendBtn, pushLp)
        promptCard.addView(copyOnlyBtn)
        root.addView(promptCard)

        // 2. Thử nhanh tại chỗ (không cần đợi AI)
        val simCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = cardBg()
        }
        val simLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) }

        val simTitle = TextView(context).apply {
            text = "Kiểm tra nhanh toàn bộ chức năng tại chỗ"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(8))
        }
        simCard.addView(simTitle)

        val btnBuildRunHello = makeActionButton(
            "1. Test Build + Chạy Hello MIDlet (.java -> .jar -> tab Màn hình)",
            "#0F766E"
        ) {
            runLocalHelloBuildAndRun()
        }
        val btnBrokenBuild = makeActionButton(
            "2. Test Build lỗi cú pháp (kiểm tra báo file:dòng & log build)",
            "#B45309"
        ) {
            runLocalBrokenBuildTest()
        }
        val btnGameActionTest = makeActionButton(
            "3. Test bấm FIRE + Chụp ảnh game (screenshot)",
            "#7C3AED"
        ) {
            runLocalGameActionAndShot()
        }
        val btnDemoSequence = makeActionButton(
            "4. Test Vùng thử (Khóa -> Bấm nút màu -> Đổi màu -> Mở khóa)",
            "#2563EB"
        ) {
            runDemoSequence()
        }
        val btnTestLogs = makeActionButton("5. Ghi thử 3 kênh log (app / game / build)", "#334155") {
            val store = appLogsRef
            if (store != null) {
                store.app("Test", "Kiểm tra ghi log kênh app thành công", false)
                store.game("Test", "Kiểm tra ghi log kênh game thành công", false)
                store.build("Test", "Kiểm tra ghi log kênh build thành công", false)
                forceRefreshLogs()
                Toast.makeText(context, "Đã ghi mẫu vào app / game / build", Toast.LENGTH_SHORT).show()
            }
        }
        val btnMemoryResetTest = makeActionButton("6. Xem RAM/Bộ nhớ & Thử Reset RAM", "#0F766E") {
            runLocalMemoryAndResetTest()
        }

        val btnLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }

        simCard.addView(btnBuildRunHello, btnLp)
        simCard.addView(btnBrokenBuild, btnLp)
        simCard.addView(btnGameActionTest, btnLp)
        simCard.addView(btnDemoSequence, btnLp)
        simCard.addView(btnTestLogs, btnLp)
        simCard.addView(btnMemoryResetTest, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(simCard, simLp)

        // 3. Quyền cầu nối
        val permCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = cardBg()
        }
        val permTitle = TextView(context).apply {
            text = "Quyền Cầu nối & Khóa tự động hóa"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(4))
        }
        autoReplyStatusTv = TextView(context).apply {
            text = "🔒 Đang khóa tự trả [APP_RESULT] (mở app luôn khóa)"
            textSize = 12f
            setTextColor(Color.parseColor("#FCD34D"))
            setPadding(0, 0, 0, dp(8))
        }
        permCard.addView(permTitle)
        permCard.addView(autoReplyStatusTv)

        swControl = addPermissionRow(permCard, "Cho phép AI điều khiển Màn hình / Game", true) { v ->
            if (!isSyncingPermissions) {
                onBindPermissions?.allowControlPlayground = v
                onPermissionsChangedByUser?.invoke()
            }
        }
        swAutoLock = addPermissionRow(permCard, "Tự khóa Vùng thử khi AI bấm nút/đổi màu", true) { v ->
            if (!isSyncingPermissions) {
                onBindPermissions?.allowAutoLockOnAction = v
                onPermissionsChangedByUser?.invoke()
            }
        }
        swOneShot = addPermissionRow(permCard, "Chỉ tự nhắn [APP_RESULT] 1 lượt rồi tự khóa lại", true) { v ->
            if (!isSyncingPermissions) {
                onBindPermissions?.oneShotAutoReplyOnly = v
                onBindPermissions?.let { updateAutoReplyStatusText(it) }
                onPermissionsChangedByUser?.invoke()
            }
        }
        swAutoReply = addPermissionRow(permCard, "Mở khóa tự điền & gửi [APP_RESULT] (mặc định khóa)", false) { v ->
            if (!isSyncingPermissions) {
                val perms = onBindPermissions
                if (perms != null) {
                    if (v) perms.armSingleTurn() else perms.lockAutoReply()
                    updateAutoReplyStatusText(perms)
                }
                onPermissionsChangedByUser?.invoke()
            }
        }
        root.addView(permCard, simLp)

        // 4. Nhật ký cầu nối
        val logCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = cardBg()
        }
        val logHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logTitle = TextView(context).apply {
            text = "Nhật ký (cũ -> mới)"
            textSize = 14f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val clearBtn = Button(context).apply {
            text = "Xóa log"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#94A3B8"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener {
                appLogsRef?.clear(activeFilter)
                logs.clear()
                pendingRefresh = false
                pendingBannerBtn.visibility = View.GONE
                renderLogs()
            }
        }
        logHeaderRow.addView(logTitle)
        logHeaderRow.addView(clearBtn)
        logCard.addView(logHeaderRow)

        val filterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val channels = listOf(
            "all" to "Tất cả",
            "build" to "build",
            "game" to "game",
            "app" to "app"
        )
        for ((key, label) in channels) {
            val fBtn = Button(context).apply {
                text = label
                textSize = 11.5f
                isAllCaps = false
                setPadding(dp(8), dp(4), dp(8), dp(4))
                minimumHeight = dp(36)
                setOnClickListener {
                    activeFilter = key
                    updateFilterStyles()
                    forceRefreshLogs()
                }
            }
            filterButtons[key] = fBtn
            filterRow.addView(
                fBtn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    rightMargin = dp(4)
                }
            )
        }
        updateFilterStyles()
        logCard.addView(filterRow)

        // Hàng nút Copy tất cả / Copy lỗi / Chia sẻ file
        val toolsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        val toolLp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(4)
        }
        toolsRow.addView(makeCompactButton("Copy tất cả", "#1E3A8A", "#60A5FA") {
            copyLogs(onlyErrors = false)
        }, toolLp)
        toolsRow.addView(makeCompactButton("Copy lỗi", "#7F1D1D", "#F87171") {
            copyLogs(onlyErrors = true)
        }, toolLp)
        toolsRow.addView(makeCompactButton("Chia sẻ file", "#0F766E", "#2DD4BF") {
            shareLogsFile()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        logCard.addView(toolsRow)

        pendingBannerBtn = Button(context).apply {
            text = "Có log mới (tạm dừng để giữ vùng chọn) · Bấm để cập nhật"
            textSize = 11.5f
            isAllCaps = false
            setTextColor(Color.parseColor("#5EEAD4"))
            background = smallBg("#0F292E", "#14B8A6")
            setPadding(dp(10), dp(6), dp(10), dp(6))
            visibility = View.GONE
            setOnClickListener {
                forceRefreshLogs()
            }
        }
        logCard.addView(
            pendingBannerBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        )

        logContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        logCard.addView(logContainer)
        root.addView(logCard, simLp)

        addView(root)
        renderLogs()
    }

    private fun addPermissionRow(
        parent: LinearLayout,
        label: String,
        initial: Boolean,
        onToggle: (Boolean) -> Unit
    ): SwitchCompat {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
        }
        val tv = TextView(context).apply {
            text = label
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val sw = SwitchCompat(context).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        }
        row.addView(tv)
        row.addView(sw)
        parent.addView(row)
        return sw
    }

    fun bindLogs(appLogs: AppLogs) {
        appLogsRef = appLogs
        forceRefreshLogs()
    }

    fun bindWorkspace(ws: Workspace) {
        workspaceRef = ws
    }

    private fun hasActiveSelectionInView(view: View): Boolean {
        if (view is TextView) {
            if (view.hasSelection() || (view.selectionStart >= 0 && view.selectionEnd >= 0 && view.selectionStart != view.selectionEnd)) {
                return true
            }
        }
        if (view is LinearLayout) {
            for (i in 0 until view.childCount) {
                if (hasActiveSelectionInView(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun isSelectionOrModalActive(): Boolean {
        if (activeDetailDialog?.isShowing == true) return true
        return hasActiveSelectionInView(logContainer)
    }

    fun refreshLogsFromStore() {
        val store = appLogsRef ?: return
        if (isSelectionOrModalActive()) {
            pendingRefresh = true
            pendingBannerBtn.visibility = View.VISIBLE
            return
        }
        applyStoreLogs(store)
    }

    private fun forceRefreshLogs() {
        val store = appLogsRef ?: return
        applyStoreLogs(store)
    }

    private fun applyStoreLogs(store: AppLogs) {
        val savedScrollY = this.scrollY
        pendingRefresh = false
        pendingBannerBtn.visibility = View.GONE
        // Thứ tự thời gian tăng dần (cũ -> mới)
        val recent = store.listRecent(activeFilter, 120)
        logs.clear()
        recent.forEach { logs.add(it.toBridgeLogItem()) }
        renderLogs()
        post {
            if (!isSelectionOrModalActive() && savedScrollY > 0) {
                scrollTo(0, savedScrollY)
            }
        }
    }

    private fun updateFilterStyles() {
        filterButtons.forEach { (key, btn) ->
            val selected = key == activeFilter
            btn.background = smallBg(
                if (selected) "#0F766E" else "#0F172A",
                if (selected) "#2DD4BF" else "#334155"
            )
            btn.setTextColor(if (selected) Color.WHITE else Color.parseColor("#94A3B8"))
        }
    }

    private fun updateAutoReplyStatusText(perms: BridgePermissions) {
        if (!::autoReplyStatusTv.isInitialized) return
        when {
            !perms.isAutoReplyArmed() -> {
                autoReplyStatusTv.text = "🔒 Đang khóa tự trả [APP_RESULT] (mở app luôn khóa)"
                autoReplyStatusTv.setTextColor(Color.parseColor("#FCD34D"))
            }
            perms.oneShotAutoReplyOnly -> {
                autoReplyStatusTv.text = "🔓 Đã mở 1 lượt tự trả [APP_RESULT] (gửi xong sẽ tự khóa)"
                autoReplyStatusTv.setTextColor(Color.parseColor("#5EEAD4"))
            }
            else -> {
                autoReplyStatusTv.text = "🔓 Đang mở tự trả [APP_RESULT] liên tục"
                autoReplyStatusTv.setTextColor(Color.parseColor("#93C5FD"))
            }
        }
    }

    fun syncPermissions(perms: BridgePermissions) {
        onBindPermissions = perms
        isSyncingPermissions = true
        try {
            swControl.isChecked = perms.allowControlPlayground
            swAutoLock.isChecked = perms.allowAutoLockOnAction
            swOneShot.isChecked = perms.oneShotAutoReplyOnly
            swAutoReply.isChecked = perms.isAutoReplyArmed()
            updateAutoReplyStatusText(perms)
        } finally {
            isSyncingPermissions = false
        }
    }

    fun appendLog(item: BridgeLogItem) {
        if (appLogsRef != null) {
            refreshLogsFromStore()
            return
        }
        if (isSelectionOrModalActive()) {
            pendingRefresh = true
            pendingBannerBtn.visibility = View.VISIBLE
            return
        }
        logs.add(item)
        if (logs.size > 120) logs.removeAt(0)
        renderLogs()
    }

    private fun isLongLogEntry(entry: BridgeLogItem): Boolean {
        val raw = entry.summary
        return raw.length > 150 || raw.indexOf('\n') >= 0
    }

    private fun collapsedPreviewText(entry: BridgeLogItem): String {
        val raw = entry.summary
        val lines = raw.split('\n')
        val firstLine = lines.firstOrNull().orEmpty()
        val clipped = if (firstLine.length > 140) firstLine.take(140) + "…" else firstLine
        val meta = if (lines.size > 1) "${lines.size} dòng · ${raw.length} ký tự" else "${raw.length} ký tự"
        return "[${entry.timestamp}] (${entry.source}) $clipped\n▸ Đã thu gọn ($meta) — chạm 'Mở' để xem đủ"
    }

    private fun openLogDetailDialog(entry: BridgeLogItem) {
        val fullText = "[${entry.timestamp}] (${entry.source})\n\n${entry.summary}"
        val scroll = ScrollView(context).apply {
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        val tv = TextView(context).apply {
            text = fullText
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(if (entry.isError) Color.parseColor("#FDA4AF") else Color.parseColor("#E2E8F0"))
            setTextIsSelectable(true)
        }
        scroll.addView(tv)

        val dlg = AlertDialog.Builder(context)
            .setTitle(if (entry.isError) "Chi tiết lỗi (${entry.source})" else "Chi tiết log (${entry.source})")
            .setView(scroll)
            .setPositiveButton("Đóng", null)
            .setNeutralButton("Copy mục này") { _, _ ->
                copyPlainText("Log Entry", fullText, "Đã copy mục log!")
            }
            .create()
        dlg.setOnDismissListener {
            if (activeDetailDialog === dlg) {
                activeDetailDialog = null
                if (pendingRefresh) {
                    forceRefreshLogs()
                }
            }
        }
        activeDetailDialog = dlg
        dlg.show()
    }

    private fun renderLogs() {
        logContainer.removeAllViews()
        if (logs.isEmpty()) {
            val emptyTv = TextView(context).apply {
                text = "Chưa có lệnh nào. Hãy bấm nút test ở trên hoặc kết nối AI Perchance."
                textSize = 12f
                setTextColor(Color.parseColor("#64748B"))
                setTextIsSelectable(true)
            }
            logContainer.addView(emptyTv)
            return
        }

        for (entry in logs) {
            val isLong = isLongLogEntry(entry)
            val textColor = if (entry.isError) Color.parseColor("#FDA4AF") else Color.parseColor("#A7F3D0")

            if (isLong) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = smallBg(
                        if (entry.isError) "#1F1218" else "#0F1E2E",
                        if (entry.isError) "#7F1D1D" else "#334155"
                    )
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                }
                val previewTv = TextView(context).apply {
                    text = collapsedPreviewText(entry)
                    textSize = 12f
                    setTextColor(textColor)
                    setTextIsSelectable(true)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        if (!hasSelection()) {
                            openLogDetailDialog(entry)
                        }
                    }
                }
                val openBtn = makeCompactButton("Mở", "#1E293B", "#475569") {
                    openLogDetailDialog(entry)
                }
                row.addView(previewTv)
                row.addView(openBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply {
                    leftMargin = dp(6)
                })
                logContainer.addView(
                    row,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(5)
                    }
                )
            } else {
                val line = TextView(context).apply {
                    text = "[${entry.timestamp}] (${entry.source}) ${entry.summary}"
                    textSize = 12f
                    setTextColor(textColor)
                    setTextIsSelectable(true)
                    setPadding(dp(2), dp(4), dp(2), dp(4))
                    setOnClickListener {
                        if (!hasSelection()) {
                            openLogDetailDialog(entry)
                        }
                    }
                }
                logContainer.addView(line)
            }
        }
    }

    private fun copyPlainText(label: String, content: String, okToast: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, content))
        Toast.makeText(context, okToast, Toast.LENGTH_SHORT).show()
    }

    private fun copyLogs(onlyErrors: Boolean) {
        val store = appLogsRef
        val content = if (store != null) {
            store.exportText(activeFilter, onlyErrors = onlyErrors)
        } else {
            logs.filter { !onlyErrors || it.isError }
                .joinToString("\n") { "[${it.timestamp}] (${it.source}) ${it.summary}" }
        }
        if (content.isBlank()) {
            val msg = if (onlyErrors) "Không có log lỗi nào ($activeFilter)" else "Không có log nào để copy"
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            return
        }
        val lineCount = content.split('\n').size
        val toastMsg = if (onlyErrors) {
            "Đã copy log lỗi ($lineCount dòng · $activeFilter)"
        } else {
            "Đã copy toàn bộ log ($lineCount dòng · $activeFilter)"
        }
        copyPlainText("Perchance Shell Logs ($activeFilter)", content, toastMsg)
    }

    private fun shareLogsFile() {
        val store = appLogsRef
        if (store == null) {
            Toast.makeText(context, "Chưa gắn bộ nhớ log để xuất file", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val exportFile = store.exportToShareFile(activeFilter)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", exportFile)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Perchance Shell Logs ($activeFilter)")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(sendIntent, "Chia sẻ file log (${exportFile.name})"))
        } catch (t: Throwable) {
            Toast.makeText(context, "Không chia sẻ được file log: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun runLocalHelloBuildAndRun() {
        val ws = workspaceRef ?: return
        val sim = onSimulateCommand ?: return
        val helloJava = """
package hello;

import javax.microedition.lcdui.Canvas;
import javax.microedition.lcdui.Command;
import javax.microedition.lcdui.CommandListener;
import javax.microedition.lcdui.Display;
import javax.microedition.lcdui.Displayable;
import javax.microedition.lcdui.Graphics;
import javax.microedition.midlet.MIDlet;

public class HelloMidlet extends MIDlet implements CommandListener {
    private HelloCanvas canvas;
    private Command exitCmd = new Command("Thoat", Command.EXIT, 1);

    protected void startApp() {
        if (canvas == null) {
            canvas = new HelloCanvas();
            canvas.addCommand(exitCmd);
            canvas.setCommandListener(this);
        }
        Display.getDisplay(this).setCurrent(canvas);
    }

    protected void pauseApp() {}
    protected void destroyApp(boolean u) {}

    public void commandAction(Command c, Displayable d) {
        if (c == exitCmd) {
            destroyApp(false);
            notifyDestroyed();
        }
    }

    private static class HelloCanvas extends Canvas {
        private int count = 0;
        private int px = 120;
        private int py = 160;

        protected void paint(Graphics g) {
            int w = getWidth();
            int h = getHeight();
            g.setColor(0x0F172A);
            g.fillRect(0, 0, w, h);
            g.setColor(0x14B8A6);
            g.fillRoundRect(16, 16, w - 32, 54, 10, 10);
            g.setColor(0xFFFFFF);
            g.drawString("HELLO J2ME SHELL!", w / 2, 34, Graphics.TOP | Graphics.HCENTER);
            g.setColor(0xFDE047);
            g.fillArc(px - 18, py - 18, 36, 36, 0, 360);
            g.setColor(0xE2E8F0);
            g.drawString("Phim/Cham: " + count, w / 2, h - 62, Graphics.TOP | Graphics.HCENTER);
            g.drawString("(" + px + "," + py + ")", w / 2, h - 42, Graphics.TOP | Graphics.HCENTER);
        }

        protected void keyPressed(int keyCode) {
            count++;
            int act = getGameAction(keyCode);
            if (act == UP) py = Math.max(84, py - 16);
            else if (act == DOWN) py = Math.min(getHeight() - 74, py + 16);
            else if (act == LEFT) px = Math.max(24, px - 16);
            else if (act == RIGHT) px = Math.min(getWidth() - 24, px + 16);
            repaint();
        }

        protected void pointerPressed(int x, int y) {
            count++;
            px = x;
            py = y;
            repaint();
        }
    }
}
        """.trimIndent()

        Toast.makeText(context, "Đang biên dịch & khởi chạy dist/hello.jar...", Toast.LENGTH_SHORT).show()
        Thread {
            ws.run("write_file", JSONObject().put("path", "src/hello/HelloMidlet.java").put("content", helloJava))
            val buildRes = sim("build", JSONObject().put("src", "src/hello").put("out", "dist/hello.jar"))
            if (!buildRes.optBoolean("ok", false)) {
                mainHandler.post {
                    Toast.makeText(context, "Build lỗi: ${buildRes.optString("error")}", Toast.LENGTH_LONG).show()
                    forceRefreshLogs()
                }
                return@Thread
            }
            val runRes = sim("run_jar", JSONObject().put("path", "dist/hello.jar"))
            mainHandler.post {
                forceRefreshLogs()
                if (runRes.optBoolean("ok", false)) {
                    onSwitchToGame?.invoke()
                } else {
                    val step = runRes.optString("step").ifBlank { "run_jar" }
                    Toast.makeText(context, "Lỗi chạy [$step]: ${runRes.optString("error")}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun runLocalBrokenBuildTest() {
        val ws = workspaceRef ?: return
        val sim = onSimulateCommand ?: return
        val badJava = """
package broken;
public class BadCode {
    public static void main(String[] args) {
        int x = "khong_hop_le";
    }
}
        """.trimIndent()
        Thread {
            ws.run("write_file", JSONObject().put("path", "src/broken/BadCode.java").put("content", badJava))
            val res = sim("build", JSONObject().put("src", "src/broken").put("out", "dist/bad.jar"))
            mainHandler.post {
                forceRefreshLogs()
                val firstErr = res.optJSONArray("errors")?.optJSONObject(0)
                val msg = if (firstErr != null) {
                    "Đã bắt lỗi: ${firstErr.optString("file")}:${firstErr.optInt("line")}: ${firstErr.optString("message")}"
                } else {
                    res.optString("error")
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun runLocalGameActionAndShot() {
        val sim = onSimulateCommand ?: return
        Thread {
            val kRes = sim("key", JSONObject().put("code", "RIGHT").put("action", "press"))
            val sRes = sim("screenshot", JSONObject())
            mainHandler.post {
                val msg = if (sRes.optBoolean("ok")) {
                    "key=${kRes.optBoolean("ok")} · screenshot(${sRes.optString("source")}) ${sRes.optInt("width")}x${sRes.optInt("height")}"
                } else {
                    "[${sRes.optString("step")}] ${sRes.optString("error")}"
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                forceRefreshLogs()
            }
        }.start()
    }

    private fun runDemoSequence() {
        val sim = onSimulateCommand ?: return
        sim("start_work", JSONObject().put("task", "Demo AI: Đang đổi màu & bật công tắc..."))
        onSwitchToPlayground?.invoke()

        mainHandler.postDelayed({
            sim("set_color", JSONObject().put("color", "#7C3AED"))
            sim("set_text", JSONObject().put("text", "AI vừa bấm Nút Đỏ và bật Tăng tốc!"))
            sim("tap", JSONObject().put("target", "btn_red"))
            sim("toggle", JSONObject().put("target", "switch_turbo").put("state", true))
        }, 900)

        mainHandler.postDelayed({
            sim("tap", JSONObject().put("target", "btn_blue"))
            sim("set_level", JSONObject().put("level", 90))
        }, 1800)

        mainHandler.postDelayed({
            sim("done_work", JSONObject().put("summary", "Hoàn tất kịch bản test kết nối"))
            Toast.makeText(context, "AI đã báo done_work — Bạn có thể chạm lại!", Toast.LENGTH_SHORT).show()
        }, 2900)
    }

    private fun runLocalMemoryAndResetTest() {
        val sim = onSimulateCommand ?: return
        Thread {
            val memRes = sim("memory_status", JSONObject())
            val resetRes = sim("reset_ram", JSONObject().put("clearWebCache", false))
            val hAfter = resetRes.optJSONObject("after")?.optJSONObject("heap")
            val dAfter = resetRes.optJSONObject("after")?.optJSONObject("deviceRam")
            val sAfter = resetRes.optJSONObject("after")?.optJSONObject("storage")
            val freed = resetRes.optDouble("freedHeapMb", 0.0)
            val msg = buildString {
                append("Heap: ${hAfter?.optDouble("usedMb")}/${hAfter?.optDouble("maxMb")}MB (dọn ${freed}MB)\n")
                append("RAM máy còn: ${dAfter?.optDouble("availableMb")}/${dAfter?.optDouble("totalMb")}MB\n")
                append("Bộ nhớ trống: ${sAfter?.optDouble("availableMb")}MB")
            }
            mainHandler.post {
                forceRefreshLogs()
                if (memRes.optBoolean("ok", false)) {
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun buildSamplePrompt(): String = """
Bạn đang chạy bên trong ứng dụng Perchance Shell (môi trường lập trình & chạy J2ME). Gửi lệnh bằng <app_cmd>{"cmd":"TEN_LENH","args":{...}}</app_cmd> và chờ [APP_RESULT].
Bắt đầu bằng ping và help để xác nhận đủ công cụ.

Lệnh chính:
- Thư mục & tệp dự án: list_dir{path?}, list_files{dir?,limit?}, read_file{path,from?,to?}, write_file{path,content}, replace{path,old,new,all?}, search{text}, mkdir{path}, copy{from,to,overwrite?}, move{from,to}, delete{path}
- Giải nén & nén ZIP/JAR: list_zip{path}, unzip{path,to?,overwrite?,password?}, zip{source|paths,out}
- Biên dịch, Convert DEX & chạy J2ME: build{src, lib?, out, name?, vendor?, version?, mainClass?}, convert_jar{path, outDir?}, run_jar{path, resJar?, width?, height?} (hỗ trợ cả .jar, .dex hoặc thư mục converted/<tên>), stop_game, game_status, screenshot
- Điều khiển game: key{code, action:"press"|"down"|"up"} (UP,DOWN,LEFT,RIGHT,FIRE,SOFT_LEFT,SOFT_RIGHT,0..9,*,#), tap{x,y,normalized?}, swipe{x1,y1,x2,y2,ms?}
- RAM & Bộ nhớ: memory_status (xem heap JVM, RAM máy, dung lượng cache/trống), reset_ram{stopGame?, clearDexCache?, clearWebCache?}
- Hiển thị tiến độ lên tab Màn hình (khi đang xử lý lâu): show_progress{title, message, percent}, hide_progress
- Nhật ký: read_log{type:"build"|"game"|"app"|"all", lines?}
    """.trimIndent()

    private fun copySamplePrompt() {
        onBindPermissions?.armSingleTurn()
        onBindPermissions?.let { syncPermissions(it) }
        onCopyPromptArmed?.invoke()
        copyPlainText(
            "Perchance Bridge Prompt",
            buildSamplePrompt(),
            "Đã chép Prompt & mở khóa tự trả lời 1 lượt rồi tự khóa!"
        )
    }
}
