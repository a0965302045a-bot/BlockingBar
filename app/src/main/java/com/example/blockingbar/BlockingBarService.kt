package com.example.blockingbar

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.graphics.ColorUtils

class BlockingBarService : Service() {

    companion object {
        const val PREFS_NAME = "blocking_bar_prefs"
        const val KEY_WIDTH_DP = "key_width_dp"
        const val KEY_HEIGHT_DP = "key_height_dp"
        const val KEY_ALPHA_PERCENT = "key_alpha_percent"
        const val KEY_COLOR = "key_color"
        const val KEY_POS_X = "key_pos_x"
        const val KEY_POS_Y = "key_pos_y"

        const val ACTION_ENTER_EDIT = "com.example.blockingbar.ACTION_ENTER_EDIT"
        const val ACTION_START_BLOCKING = "com.example.blockingbar.ACTION_START_BLOCKING"
        const val ACTION_STOP = "com.example.blockingbar.ACTION_STOP"

        private const val CHANNEL_ID = "blocking_bar_channel"
        private const val NOTIFICATION_ID = 1001
        private const val MIN_SIZE_DP = 20

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isEditMode: Boolean = true
            private set
    }

    private lateinit var windowManager: WindowManager
    private lateinit var themedInflater: LayoutInflater

    private var barView: View? = null
    private lateinit var barParams: WindowManager.LayoutParams
    private var tvBarHint: TextView? = null
    private var btnResizeHandle: TextView? = null

    private var panelView: View? = null
    private lateinit var panelParams: WindowManager.LayoutParams
    private var isPanelCollapsed = false

    // Panel widgets
    private var tvPanelWidth: TextView? = null
    private var seekPanelWidth: SeekBar? = null
    private var tvPanelHeight: TextView? = null
    private var seekPanelHeight: SeekBar? = null
    private var tvPanelAlpha: TextView? = null
    private var seekPanelAlpha: SeekBar? = null
    private var panelBodyScroll: ScrollView? = null
    private var btnCollapsePanel: TextView? = null

    private var widthDp = 240
    private var heightDp = 70
    private var activeAlphaPercent = 0 // 預設開始後 0% 全透明，完全不遮擋遊戲畫面
    private var barColor = Color.BLACK

    private var isUpdatingPanelUi = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        themedInflater = LayoutInflater.from(ContextThemeWrapper(this, R.style.Theme_BlockingBar))

        loadSavedState()
        startForegroundWithNotification()
        setupBarOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START_BLOCKING -> {
                setMode(edit = false)
            }
            ACTION_ENTER_EDIT, null -> {
                setMode(edit = true)
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val (screenW, screenH) = getRealScreenSize()

        // Clamp bar size and position into the new orientation bounds
        val maxW = pxToDp(screenW).coerceAtLeast(MIN_SIZE_DP)
        val maxH = pxToDp(screenH).coerceAtLeast(MIN_SIZE_DP)
        widthDp = widthDp.coerceIn(MIN_SIZE_DP, maxW)
        heightDp = heightDp.coerceIn(MIN_SIZE_DP, maxH)

        barParams.width = dpToPx(widthDp).coerceIn(dpToPx(MIN_SIZE_DP), screenW)
        barParams.height = dpToPx(heightDp).coerceIn(dpToPx(MIN_SIZE_DP), screenH)
        barParams.x = barParams.x.coerceIn(0, (screenW - barParams.width).coerceAtLeast(0))
        barParams.y = barParams.y.coerceIn(0, (screenH - barParams.height).coerceAtLeast(0))
        barView?.let { runCatching { windowManager.updateViewLayout(it, barParams) } }
        updateBarVisuals()

        // Clamp panel into new orientation bounds and adjust max height
        if (panelView != null) {
            updatePanelScrollMaxHeight()
            syncPanelControls()
            panelParams.x = panelParams.x.coerceIn(0, (screenW - dpToPx(272)).coerceAtLeast(0))
            panelParams.y = panelParams.y.coerceIn(0, (screenH - dpToPx(120)).coerceAtLeast(0))
            panelView?.let { runCatching { windowManager.updateViewLayout(it, panelParams) } }
        }
    }

    private fun setMode(edit: Boolean) {
        isEditMode = edit
        if (edit) {
            showControlPanel()
        } else {
            hideControlPanel()
        }
        updateBarVisuals()
        updateNotification()
    }

    private fun loadSavedState() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val (screenW, screenH) = getRealScreenSize()
        val maxW = pxToDp(screenW).coerceAtLeast(MIN_SIZE_DP)
        val maxH = pxToDp(screenH).coerceAtLeast(MIN_SIZE_DP)

        widthDp = prefs.getInt(KEY_WIDTH_DP, (maxW * 0.65f).toInt().coerceAtLeast(120)).coerceIn(MIN_SIZE_DP, maxW)
        heightDp = prefs.getInt(KEY_HEIGHT_DP, 70).coerceIn(MIN_SIZE_DP, maxH)
        activeAlphaPercent = prefs.getInt(KEY_ALPHA_PERCENT, 0).coerceIn(0, 100)
        barColor = prefs.getInt(KEY_COLOR, Color.BLACK)
    }

    private fun saveState() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putInt(KEY_WIDTH_DP, widthDp)
            .putInt(KEY_HEIGHT_DP, heightDp)
            .putInt(KEY_ALPHA_PERCENT, activeAlphaPercent)
            .putInt(KEY_COLOR, barColor)
            .putInt(KEY_POS_X, barParams.x)
            .putInt(KEY_POS_Y, barParams.y)
            .apply()
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun setupBarOverlay() {
        val (screenW, screenH) = getRealScreenSize()
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)

        val widthPx = dpToPx(widthDp).coerceIn(dpToPx(MIN_SIZE_DP), screenW)
        val heightPx = dpToPx(heightDp).coerceIn(dpToPx(MIN_SIZE_DP), screenH)
        val defaultX = ((screenW - widthPx) / 2).coerceAtLeast(0)
        val defaultY = ((screenH - heightPx) / 2).coerceAtLeast(0)

        val savedX = prefs.getInt(KEY_POS_X, defaultX).coerceIn(0, (screenW - widthPx).coerceAtLeast(0))
        val savedY = prefs.getInt(KEY_POS_Y, defaultY).coerceIn(0, (screenH - heightPx).coerceAtLeast(0))

        barParams = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = savedX
            y = savedY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val view = themedInflater.inflate(R.layout.overlay_bar, null)
        barView = view
        tvBarHint = view.findViewById(R.id.tvBarHint)
        btnResizeHandle = view.findViewById(R.id.btnResizeHandle)

        // 1) Bar touch listener: drag in Edit Mode; pure touch blocker in Active Mode
        var startX = 0
        var startY = 0
        var touchStartX = 0f
        var touchStartY = 0f

        view.setOnTouchListener { _, event ->
            if (!isEditMode) {
                // 純阻斷模式：直接消費所有觸控事件，不影響阻斷區外的遊戲畫面
                return@setOnTouchListener true
            }
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = barParams.x
                    startY = barParams.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val (curScreenW, curScreenH) = getRealScreenSize()
                    val maxX = (curScreenW - barParams.width).coerceAtLeast(0)
                    val maxY = (curScreenH - barParams.height).coerceAtLeast(0)
                    barParams.x = (startX + (event.rawX - touchStartX).toInt()).coerceIn(0, maxX)
                    barParams.y = (startY + (event.rawY - touchStartY).toInt()).coerceIn(0, maxY)
                    windowManager.updateViewLayout(view, barParams)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveState()
                    true
                }
                else -> true
            }
        }

        // 2) Bottom-right corner drag handle: direct finger resize right on top of the game
        var resizeStartW = 0
        var resizeStartH = 0
        var resizeTouchX = 0f
        var resizeTouchY = 0f

        btnResizeHandle?.setOnTouchListener { _, event ->
            if (!isEditMode) return@setOnTouchListener true
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    resizeStartW = barParams.width
                    resizeStartH = barParams.height
                    resizeTouchX = event.rawX
                    resizeTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val (curScreenW, curScreenH) = getRealScreenSize()
                    val minPx = dpToPx(MIN_SIZE_DP)
                    val maxW = (curScreenW - barParams.x).coerceAtLeast(minPx)
                    val maxH = (curScreenH - barParams.y).coerceAtLeast(minPx)

                    val newW = (resizeStartW + (event.rawX - resizeTouchX).toInt()).coerceIn(minPx, maxW)
                    val newH = (resizeStartH + (event.rawY - resizeTouchY).toInt()).coerceIn(minPx, maxH)

                    barParams.width = newW
                    barParams.height = newH
                    widthDp = pxToDp(newW).coerceAtLeast(MIN_SIZE_DP)
                    heightDp = pxToDp(newH).coerceAtLeast(MIN_SIZE_DP)

                    windowManager.updateViewLayout(view, barParams)
                    updateBarVisuals()
                    syncPanelControls()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    saveState()
                    true
                }
                else -> true
            }
        }

        windowManager.addView(view, barParams)
        updateBarVisuals()
    }

    private fun updateBarVisuals() {
        val root = barView?.findViewById<FrameLayout>(R.id.barRoot) ?: return

        if (isEditMode) {
            // 調整模式：保持半透明預覽與青色外框，讓玩家在遊戲裡能清楚對齊位置與長寬
            val previewAlphaPercent = activeAlphaPercent.coerceAtLeast(35)
            val fillColor = ColorUtils.setAlphaComponent(barColor, (previewAlphaPercent * 255 / 100).coerceIn(0, 255))
            val drawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(fillColor)
                setStroke(dpToPx(2), Color.parseColor("#00E5FF"))
            }
            root.background = drawable

            val showHint = widthDp >= 64 && heightDp >= 32
            tvBarHint?.visibility = if (showHint) View.VISIBLE else View.GONE
            tvBarHint?.text = "${widthDp}×${heightDp}"

            val showHandle = widthDp >= 48 && heightDp >= 48
            btnResizeHandle?.visibility = if (showHandle) View.VISIBLE else View.GONE
        } else {
            // 阻斷運作模式：隱藏所有邊框、文字與縮放角標，只留下純粹阻斷區
            val activeAlphaInt = (activeAlphaPercent * 255 / 100).coerceIn(0, 255)
            val fillColor = ColorUtils.setAlphaComponent(barColor, activeAlphaInt)
            root.setBackgroundColor(fillColor)
            tvBarHint?.visibility = View.GONE
            btnResizeHandle?.visibility = View.GONE
        }
    }

    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    private fun showControlPanel() {
        if (panelView != null) {
            syncPanelControls()
            return
        }

        val (screenW, screenH) = getRealScreenSize()
        panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ((screenW - dpToPx(272)) / 2).coerceAtLeast(dpToPx(8))
            y = dpToPx(24).coerceAtMost((screenH - dpToPx(120)).coerceAtLeast(0))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val view = themedInflater.inflate(R.layout.overlay_control_panel, null)
        panelView = view
        isPanelCollapsed = false

        val dragHeader = view.findViewById<View>(R.id.panelDragHeader)
        btnCollapsePanel = view.findViewById(R.id.btnCollapsePanel)
        val btnCloseOverlay = view.findViewById<View>(R.id.btnCloseOverlay)
        panelBodyScroll = view.findViewById(R.id.panelBodyScroll)

        tvPanelWidth = view.findViewById(R.id.tvPanelWidth)
        seekPanelWidth = view.findViewById(R.id.seekPanelWidth)
        tvPanelHeight = view.findViewById(R.id.tvPanelHeight)
        seekPanelHeight = view.findViewById(R.id.seekPanelHeight)
        tvPanelAlpha = view.findViewById(R.id.tvPanelAlpha)
        seekPanelAlpha = view.findViewById(R.id.seekPanelAlpha)

        updatePanelScrollMaxHeight()

        // Drag panel by header
        var pStartX = 0
        var pStartY = 0
        var pTouchX = 0f
        var pTouchY = 0f

        dragHeader.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    pStartX = panelParams.x
                    pStartY = panelParams.y
                    pTouchX = event.rawX
                    pTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val (curW, curH) = getRealScreenSize()
                    val panelW = view.width.takeIf { it > 0 } ?: dpToPx(272)
                    val panelH = view.height.takeIf { it > 0 } ?: dpToPx(220)
                    panelParams.x = (pStartX + (event.rawX - pTouchX).toInt()).coerceIn(0, (curW - panelW).coerceAtLeast(0))
                    panelParams.y = (pStartY + (event.rawY - pTouchY).toInt()).coerceIn(0, (curH - panelH).coerceAtLeast(0))
                    windowManager.updateViewLayout(view, panelParams)
                    true
                }
                else -> true
            }
        }

        btnCollapsePanel?.setOnClickListener {
            isPanelCollapsed = !isPanelCollapsed
            panelBodyScroll?.visibility = if (isPanelCollapsed) View.GONE else View.VISIBLE
            btnCollapsePanel?.text = if (isPanelCollapsed) "展開" else "收起"
        }

        btnCloseOverlay.setOnClickListener {
            stopSelf()
        }

        // Width controls
        seekPanelWidth?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (isUpdatingPanelUi) return
                widthDp = progress + MIN_SIZE_DP
                applySizeToBar()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) { saveState() }
        })

        view.findViewById<View>(R.id.btnPanelWidthMinus).setOnClickListener {
            widthDp = (widthDp - 10).coerceAtLeast(MIN_SIZE_DP)
            applySizeToBar()
            syncPanelControls()
            saveState()
        }

        view.findViewById<View>(R.id.btnPanelWidthPlus).setOnClickListener {
            val maxW = pxToDp(getRealScreenSize().first).coerceAtLeast(MIN_SIZE_DP)
            widthDp = (widthDp + 10).coerceAtMost(maxW)
            applySizeToBar()
            syncPanelControls()
            saveState()
        }

        // Height controls
        seekPanelHeight?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (isUpdatingPanelUi) return
                heightDp = progress + MIN_SIZE_DP
                applySizeToBar()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) { saveState() }
        })

        view.findViewById<View>(R.id.btnPanelHeightMinus).setOnClickListener {
            heightDp = (heightDp - 10).coerceAtLeast(MIN_SIZE_DP)
            applySizeToBar()
            syncPanelControls()
            saveState()
        }

        view.findViewById<View>(R.id.btnPanelHeightPlus).setOnClickListener {
            val maxH = pxToDp(getRealScreenSize().second).coerceAtLeast(MIN_SIZE_DP)
            heightDp = (heightDp + 10).coerceAtMost(maxH)
            applySizeToBar()
            syncPanelControls()
            saveState()
        }

        // Alpha control
        seekPanelAlpha?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (isUpdatingPanelUi) return
                activeAlphaPercent = progress.coerceIn(0, 100)
                updatePanelLabels()
                updateBarVisuals()
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) { saveState() }
        })

        // Presets
        view.findViewById<View>(R.id.btnPanelHorizontal).setOnClickListener {
            val (curW, curH) = getRealScreenSize()
            widthDp = pxToDp(curW).coerceAtLeast(MIN_SIZE_DP)
            heightDp = 64.coerceAtMost(pxToDp(curH).coerceAtLeast(MIN_SIZE_DP))
            applySizeToBar()
            syncPanelControls()
            saveState()
        }

        view.findViewById<View>(R.id.btnPanelVertical).setOnClickListener {
            val (curW, curH) = getRealScreenSize()
            widthDp = 42.coerceAtMost(pxToDp(curW).coerceAtLeast(MIN_SIZE_DP))
            heightDp = pxToDp(curH).coerceAtLeast(MIN_SIZE_DP)
            applySizeToBar()
            syncPanelControls()
            saveState()
        }

        view.findViewById<View>(R.id.btnPanelSwap).setOnClickListener {
            val (curW, curH) = getRealScreenSize()
            val maxW = pxToDp(curW).coerceAtLeast(MIN_SIZE_DP)
            val maxH = pxToDp(curH).coerceAtLeast(MIN_SIZE_DP)
            val oldW = widthDp
            val oldH = heightDp
            widthDp = oldH.coerceIn(MIN_SIZE_DP, maxW)
            heightDp = oldW.coerceIn(MIN_SIZE_DP, maxH)
            applySizeToBar()
            syncPanelControls()
            saveState()
        }

        view.findViewById<View>(R.id.btnPanelCenter).setOnClickListener {
            val (curW, curH) = getRealScreenSize()
            barParams.x = ((curW - barParams.width) / 2).coerceAtLeast(0)
            barParams.y = ((curH - barParams.height) / 2).coerceAtLeast(0)
            barView?.let { windowManager.updateViewLayout(it, barParams) }
            saveState()
        }

        // Colors
        view.findViewById<View>(R.id.btnColorBlack).setOnClickListener { setColor(Color.BLACK) }
        view.findViewById<View>(R.id.btnColorGray).setOnClickListener { setColor(Color.DKGRAY) }
        view.findViewById<View>(R.id.btnColorRed).setOnClickListener { setColor(Color.parseColor("#C62828")) }
        view.findViewById<View>(R.id.btnColorBlue).setOnClickListener { setColor(Color.parseColor("#1565C0")) }

        // Main START button: hides control panel and enters pure blocking mode
        view.findViewById<View>(R.id.btnPanelStart).setOnClickListener {
            saveState()
            setMode(edit = false)
        }

        windowManager.addView(view, panelParams)
        syncPanelControls()
    }

    private fun updatePanelScrollMaxHeight() {
        val scroll = panelBodyScroll ?: return
        val (_, screenH) = getRealScreenSize()
        // Keep panel comfortable inside landscape games (max ~68% of screen height)
        val maxBodyPx = (screenH * 0.68f).toInt().coerceAtLeast(dpToPx(160))
        val lp = scroll.layoutParams
        lp.height = if (screenH < dpToPx(460)) maxBodyPx else WindowManager.LayoutParams.WRAP_CONTENT
        scroll.layoutParams = lp
    }

    private fun setColor(color: Int) {
        barColor = color
        updateBarVisuals()
        saveState()
    }

    private fun applySizeToBar() {
        val (curW, curH) = getRealScreenSize()
        val maxW = pxToDp(curW).coerceAtLeast(MIN_SIZE_DP)
        val maxH = pxToDp(curH).coerceAtLeast(MIN_SIZE_DP)
        widthDp = widthDp.coerceIn(MIN_SIZE_DP, maxW)
        heightDp = heightDp.coerceIn(MIN_SIZE_DP, maxH)

        barParams.width = dpToPx(widthDp).coerceIn(dpToPx(MIN_SIZE_DP), curW)
        barParams.height = dpToPx(heightDp).coerceIn(dpToPx(MIN_SIZE_DP), curH)
        barParams.x = barParams.x.coerceIn(0, (curW - barParams.width).coerceAtLeast(0))
        barParams.y = barParams.y.coerceIn(0, (curH - barParams.height).coerceAtLeast(0))

        barView?.let { windowManager.updateViewLayout(it, barParams) }
        updateBarVisuals()
        updatePanelLabels()
    }

    private fun syncPanelControls() {
        if (panelView == null) return
        val (curW, curH) = getRealScreenSize()
        val maxW = pxToDp(curW).coerceAtLeast(MIN_SIZE_DP + 1)
        val maxH = pxToDp(curH).coerceAtLeast(MIN_SIZE_DP + 1)

        isUpdatingPanelUi = true
        seekPanelWidth?.max = (maxW - MIN_SIZE_DP).coerceAtLeast(1)
        seekPanelWidth?.progress = (widthDp - MIN_SIZE_DP).coerceIn(0, seekPanelWidth?.max ?: 1)

        seekPanelHeight?.max = (maxH - MIN_SIZE_DP).coerceAtLeast(1)
        seekPanelHeight?.progress = (heightDp - MIN_SIZE_DP).coerceIn(0, seekPanelHeight?.max ?: 1)

        seekPanelAlpha?.progress = activeAlphaPercent.coerceIn(0, 100)
        updatePanelLabels()
        isUpdatingPanelUi = false
    }

    private fun updatePanelLabels() {
        val (curW, curH) = getRealScreenSize()
        val maxW = pxToDp(curW).coerceAtLeast(1)
        val maxH = pxToDp(curH).coerceAtLeast(1)
        val wPct = (widthDp * 100 / maxW).coerceIn(1, 100)
        val hPct = (heightDp * 100 / maxH).coerceIn(1, 100)

        tvPanelWidth?.text = "寬度（橫向）：$widthDp dp（$wPct%）"
        tvPanelHeight?.text = "高度（縱向）：$heightDp dp（$hPct%）"
        tvPanelAlpha?.text = if (activeAlphaPercent == 0) {
            "開始後透明度：0%（完全隱形不擋畫面）"
        } else {
            "開始後透明度：$activeAlphaPercent%（調整時顯示預覽框）"
        }
    }

    private fun hideControlPanel() {
        panelView?.let {
            runCatching { windowManager.removeView(it) }
            panelView = null
        }
        tvPanelWidth = null
        seekPanelWidth = null
        tvPanelHeight = null
        seekPanelHeight = null
        tvPanelAlpha = null
        seekPanelAlpha = null
        panelBodyScroll = null
        btnCollapsePanel = null
    }

    private fun createServicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, BlockingBarService::class.java).apply {
            this.action = action
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(this, requestCode, intent, flags)
        } else {
            PendingIntent.getService(this, requestCode, intent, flags)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openAppPending = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPending = createServicePendingIntent(ACTION_STOP, 10)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentIntent(openAppPending)
            .setOngoing(true)

        if (isEditMode) {
            val startPending = createServicePendingIntent(ACTION_START_BLOCKING, 11)
            builder
                .setContentTitle("遊戲阻斷條：調整模式")
                .setContentText("在遊戲中調好位置與大小後，點「開始阻斷」隱藏面板")
                .addAction(0, "開始阻斷", startPending)
                .addAction(0, "關閉", stopPending)
        } else {
            val editPending = createServicePendingIntent(ACTION_ENTER_EDIT, 12)
            builder
                .setContentTitle("遊戲阻斷條：純阻斷運作中")
                .setContentText("已隱藏面板不影響遊戲畫面｜點下方可隨時重新調整")
                .addAction(0, "重新調整", editPending)
                .addAction(0, "關閉", stopPending)
        }

        return builder.build()
    }

    private fun startForegroundWithNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "遊戲阻斷條控制",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        hideControlPanel()
        barView?.let {
            runCatching { windowManager.removeView(it) }
            barView = null
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun getRealScreenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            Pair(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1))
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            Pair(dm.widthPixels.coerceAtLeast(1), dm.heightPixels.coerceAtLeast(1))
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt().coerceAtLeast(1)
    }

    private fun pxToDp(px: Int): Int {
        return (px / resources.displayMetrics.density).toInt().coerceAtLeast(1)
    }
}
