package com.pixel.ruler

import android.app.Activity
import android.app.AlertDialog
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.util.DisplayMetrics
import android.view.*
import android.widget.*
import kotlin.math.abs
import kotlin.math.hypot

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(intent, 1001)
        } else {
            launchOverlayDirectly()
        }
    }

    private fun launchOverlayDirectly() {
        val serviceIntent = Intent(this, OverlayService::class.java).apply {
            action = "ACTION_START_OR_SHOW"
        }
        startService(serviceIntent)
        finish()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)) {
                launchOverlayDirectly()
            } else {
                Toast.makeText(this, "Permission overlay requise", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }
}

data class RulerLine(
    val id: Int,
    val isHorizontal: Boolean,
    var pos: Float,
    var color: Int
)

data class CrossingKey(
    val vId: Int,
    val hId: Int
)

data class CrossingState(
    var visible: Boolean = true,
    var offsetX: Float = 14f,
    var offsetY: Float = -46f
)

data class RulerPoint(var x: Float, var y: Float, var visible: Boolean = true)

data class SpotHalo(
    var x: Float,
    var y: Float,
    var radius: Float,
    var color: Int
)

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var canvasView: RulerCanvasView
    private lateinit var canvasParams: WindowManager.LayoutParams
    private lateinit var panelLayout: LinearLayout
    private lateinit var buttonsContainer: LinearLayout
    private lateinit var panelParams: WindowManager.LayoutParams

    private var collapseBtnRef: Button? = null
    private var viewsAdded = false
    private var isPanelRight = true
    private var isPanelCollapsed = false
    private var isUnderneathTouchOn = false
    private var nextLineId = 1

    private var screenW = 1080
    private var screenH = 2400

    private val prefs by lazy {
        getSharedPreferences("PixelRulerPrefs", Context.MODE_PRIVATE)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        screenW = metrics.widthPixels
        screenH = metrics.heightPixels

        initAllViews()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!viewsAdded) {
            initAllViews()
        }
        return START_NOT_STICKY
    }

    private fun initAllViews() {
        if (viewsAdded) return
        setupCanvas()
        setupSidePanel()
        loadInitialLines()
        viewsAdded = true
    }

    private fun createRoundedBg(
        color: Int,
        radiusPx: Float,
        strokeColor: Int = Color.TRANSPARENT
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(color)
            if (strokeColor != Color.TRANSPARENT) {
                setStroke(2, strokeColor)
            }
        }
    }

    private fun loadInitialLines() {
        val defaultCenterX = screenW * 0.42f
        val defaultCenterY = screenH * 0.45f
        val colorH = prefs.getInt("color_h", Color.parseColor("#FF1744"))
        val colorV = prefs.getInt("color_v", Color.parseColor("#00E5FF"))

        canvasView.baseW = prefs.getInt("base_w", screenW)
        canvasView.baseH = prefs.getInt("base_h", screenH)
        canvasView.screenW = screenW
        canvasView.screenH = screenH
        canvasView.resetArrowPadPosition()

        val hLine = RulerLine(nextLineId++, true, defaultCenterY, colorH)
        val vLine = RulerLine(nextLineId++, false, defaultCenterX, colorV)
        canvasView.addLine(hLine)
        canvasView.addLine(vLine)
        canvasView.selectedLine = hLine
        canvasView.invalidate()
    }

    private fun setupCanvas() {
        canvasView = RulerCanvasView(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }

        canvasParams = WindowManager.LayoutParams(
            screenW,
            screenH,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        wm.addView(canvasView, canvasParams)
    }

    private fun toggleUnderneathTouch(btn: Button) {
        isUnderneathTouchOn = !isUnderneathTouchOn
        if (isUnderneathTouchOn) {
            canvasParams.flags =
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            btn.text = "Tactile: ON"
            btn.background = createRoundedBg(Color.parseColor("#CC16A34A"), 20f)
        } else {
            canvasParams.flags =
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            btn.text = "Tactile: OFF"
            btn.background = createRoundedBg(Color.parseColor("#66475569"), 20f)
        }
        wm.updateViewLayout(canvasView, canvasParams)
        canvasView.showArrows = !isUnderneathTouchOn
        canvasView.invalidate()
    }

    private fun setupSidePanel() {
        panelLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = createRoundedBg(
                Color.parseColor("#E6111827"),
                32f,
                Color.parseColor("#44FFFFFF")
            )
            setPadding(16, 16, 16, 16)
            elevation = 12f
        }

        val collapseBtn = Button(this).apply {
            text = "Masquer ▸"
            textSize = 11f
            isAllCaps = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#CBD5E1"))
            background = createRoundedBg(Color.parseColor("#33FFFFFF"), 18f)
            setPadding(8, 0, 8, 0)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(235, 72).apply {
                setMargins(0, 0, 0, 8)
            }
            setOnClickListener { toggleSidebarCollapse() }
        }
        collapseBtnRef = collapseBtn
        panelLayout.addView(collapseBtn)

        buttonsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        panelLayout.addView(buttonsContainer)

        lateinit var touchBtn: Button

        val buttons = listOf(
            "Off" to { cleanupAndStop() },
            "Tactile: OFF" to { toggleUnderneathTouch(touchBtn) },
            "+ H" to {
                val c = prefs.getInt("color_h", Color.parseColor("#FF1744"))
                val y = (screenH * 0.35f) + (canvasView.lineCount() * 40f)
                val newLine = RulerLine(
                    nextLineId++,
                    true,
                    y.coerceAtMost(screenH - 120f),
                    c
                )
                canvasView.addLine(newLine)
                canvasView.selectedHalo = null
                canvasView.selectedLine = newLine
                canvasView.invalidate()
            },
            "+ V" to {
                val c = prefs.getInt("color_v", Color.parseColor("#00E5FF"))
                val x = (screenW * 0.35f) + (canvasView.lineCount() * 40f)
                val newLine = RulerLine(
                    nextLineId++,
                    false,
                    x.coerceAtMost(screenW - 120f),
                    c
                )
                canvasView.addLine(newLine)
                canvasView.selectedHalo = null
                canvasView.selectedLine = newLine
                canvasView.invalidate()
            },
            "+ Halo" to {
                val haloColor = prefs.getInt("color_halo", Color.parseColor("#FFEA00"))
                val offset = canvasView.haloCount() * 45f
                val halo = SpotHalo(
                    x = (screenW * 0.5f + offset).coerceAtMost(screenW - 150f),
                    y = (screenH * 0.5f + offset).coerceAtMost(screenH - 150f),
                    radius = 150f,
                    color = haloColor
                )
                canvasView.addHalo(halo)
                canvasView.selectedLine = null
                canvasView.selectedHalo = halo
                canvasView.invalidate()
            },
            "+ Point" to {
                canvasView.addPoint()
            },
            "-" to {
                canvasView.removeSelectedOrLast()
                canvasView.invalidate()
            },
            "Other side" to {
                isPanelRight = !isPanelRight
                panelParams.gravity =
                    (if (isPanelRight) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL
                updateCollapseButtonLabel()
                wm.updateViewLayout(panelLayout, panelParams)
            },
            "Paramètres" to { openSettingsDialog() }
        )

        buttons.forEach { (label, action) ->
            val btn = Button(this).apply {
                text = label
                textSize = 12f
                isAllCaps = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(10, 0, 10, 0)
                gravity = Gravity.CENTER
                background = when (label) {
                    "Off" -> createRoundedBg(Color.parseColor("#CCDC2626"), 20f)
                    "Tactile: OFF" -> createRoundedBg(Color.parseColor("#66475569"), 20f)
                    "+ Halo" -> createRoundedBg(Color.parseColor("#66F59E0B"), 20f)
                    else -> createRoundedBg(Color.parseColor("#33FFFFFF"), 20f)
                }
                layoutParams = LinearLayout.LayoutParams(235, 80).apply {
                    setMargins(0, 5, 0, 5)
                }
                setOnClickListener { action() }
            }
            if (label == "Tactile: OFF") touchBtn = btn
            buttonsContainer.addView(btn)
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }

        panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            y = 200
        }
        wm.addView(panelLayout, panelParams)
    }

    private fun toggleSidebarCollapse() {
        isPanelCollapsed = !isPanelCollapsed
        buttonsContainer.visibility = if (isPanelCollapsed) View.GONE else View.VISIBLE
        collapseBtnRef?.layoutParams = LinearLayout.LayoutParams(
            if (isPanelCollapsed) 95 else 235,
            80
        ).apply {
            setMargins(0, 0, 0, if (isPanelCollapsed) 0 else 8)
        }
        updateCollapseButtonLabel()
        wm.updateViewLayout(panelLayout, panelParams)
    }

    private fun updateCollapseButtonLabel() {
        collapseBtnRef?.text = if (isPanelCollapsed) {
            if (isPanelRight) "◂" else "▸"
        } else {
            if (isPanelRight) "Masquer ▸" else "◂ Masquer"
        }
    }

    private fun openSettingsDialog() {
        val scroll = ScrollView(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 30, 40, 20)
        }
        scroll.addView(layout)

        val inputW = EditText(this).apply {
            hint = "Largeur X écran de base (px)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("base_w", screenW).toString())
        }
        val inputH = EditText(this).apply {
            hint = "Hauteur Y écran de base (px)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("base_h", screenH).toString())
        }

        val colors = RulerCanvasView.COLOR_PALETTE
        val colorNames = colors.keys.toTypedArray()

        val lblH = TextView(this).apply {
            text = "Couleur lignes Horizontales (Y) :"
        }
        val spinH = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@OverlayService,
                android.R.layout.simple_spinner_dropdown_item,
                colorNames
            )
            val savedH = prefs.getInt("color_h", Color.parseColor("#FF1744"))
            setSelection(colors.values.indexOf(savedH).coerceAtLeast(0))
        }

        val lblV = TextView(this).apply {
            text = "Couleur lignes Verticales (X) :"
        }
        val spinV = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@OverlayService,
                android.R.layout.simple_spinner_dropdown_item,
                colorNames
            )
            val savedV = prefs.getInt("color_v", Color.parseColor("#00E5FF"))
            setSelection(colors.values.indexOf(savedV).coerceAtLeast(0))
        }

        val lblHalo = TextView(this).apply {
            text = "Couleur par défaut du Cercle Flou (Halo) :"
        }
        val spinHalo = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@OverlayService,
                android.R.layout.simple_spinner_dropdown_item,
                colorNames
            )
            val savedHalo = prefs.getInt("color_halo", Color.parseColor("#FFEA00"))
            setSelection(colors.values.indexOf(savedHalo).coerceAtLeast(0))
        }

        layout.addView(
            TextView(this).apply {
                text = "Taille d'écran de base (Largeur X / Hauteur Y) :"
            }
        )
        layout.addView(inputW)
        layout.addView(inputH)
        layout.addView(lblH)
        layout.addView(spinH)
        layout.addView(lblV)
        layout.addView(spinV)
        layout.addView(lblHalo)
        layout.addView(spinHalo)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Paramètres de précision")
            .setView(scroll)
            .setPositiveButton("Enregistrer") { _, _ ->
                val newW = (inputW.text.toString().toIntOrNull() ?: screenW).coerceAtLeast(1)
                val newH = (inputH.text.toString().toIntOrNull() ?: screenH).coerceAtLeast(1)
                val chosenH =
                    colors[colorNames[spinH.selectedItemPosition]] ?: Color.parseColor("#FF1744")
                val chosenV =
                    colors[colorNames[spinV.selectedItemPosition]] ?: Color.parseColor("#00E5FF")
                val chosenHalo =
                    colors[colorNames[spinHalo.selectedItemPosition]] ?: Color.parseColor("#FFEA00")

                prefs.edit()
                    .putInt("base_w", newW)
                    .putInt("base_h", newH)
                    .putInt("color_h", chosenH)
                    .putInt("color_v", chosenV)
                    .putInt("color_halo", chosenHalo)
                    .apply()

                canvasView.baseW = newW
                canvasView.baseH = newH
                for (line in canvasView.lines) {
                    line.color = if (line.isHorizontal) chosenH else chosenV
                }
                canvasView.invalidate()
                Toast.makeText(
                    this,
                    "Paramètres sauvegardés ($newW×$newH)",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton("Annuler", null)
            .create()

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_PHONE
        }
        dialog.window?.setType(type)
        dialog.show()
    }

    private fun cleanupAndStop() {
        if (viewsAdded) {
            try {
                wm.removeViewImmediate(canvasView)
            } catch (_: Exception) {
            }

            try {
                wm.removeViewImmediate(panelLayout)
            } catch (_: Exception) {
            }

            viewsAdded = false
        }
        stopSelf()
    }

    override fun onDestroy() {
        cleanupAndStop()
        super.onDestroy()
    }
}

class RulerCanvasView(context: Context) : View(context) {
    companion object {
        val COLOR_PALETTE = linkedMapOf(
            "Rouge" to Color.parseColor("#FF1744"),
            "Cyan" to Color.parseColor("#00E5FF"),
            "Vert Fluo" to Color.parseColor("#00E676"),
            "Jaune Fluo" to Color.parseColor("#FFEA00"),
            "Magenta" to Color.parseColor("#FF00E5"),
            "Orange Vif" to Color.parseColor("#FF6D00"),
            "Bleu Électrique" to Color.parseColor("#2979FF"),
            "Violet" to Color.parseColor("#D500F9"),
            "Rose" to Color.parseColor("#FF4081"),
            "Turquoise" to Color.parseColor("#1DE9B6"),
            "Citron" to Color.parseColor("#C6FF00"),
            "Corail" to Color.parseColor("#FF5252"),
            "Blanc" to Color.parseColor("#FFFFFF"),
            "Noir" to Color.parseColor("#111111")
        )
    }

    val lines = mutableListOf<RulerLine>().apply { clear() }
    private val halos = mutableListOf<SpotHalo>().apply { clear() }
    private val crossings = mutableMapOf<CrossingKey, CrossingState>()

    private val points = mutableListOf<RulerPoint>()
    private var selectedPoint: RulerPoint? = null
    var selectedLine: RulerLine? = null
        set(value) { field = value; if (value != null) selectedPoint = null }
    var selectedHalo: SpotHalo? = null
        set(value) { field = value; if (value != null) selectedPoint = null }

    fun addPoint() {
        val point = RulerPoint(screenW * 0.5f, screenH * 0.5f)
        points.add(point)
        selectedLine = null
        selectedHalo = null
        selectedPoint = point
        invalidate()
    }
    var showArrows = true
    var baseW = 1080
    var baseH = 2400
    var screenW = 1080
    var screenH = 2400

    private var arrowPadX = 540f
    private var arrowPadY = 1200f

    private enum class DragMode {
        NONE, LINE, BADGE, HALO_MOVE, HALO_RESIZE, ARROW_PAD, POINT
    }

    private var dragMode = DragMode.NONE
    private var activeCrossingKey: CrossingKey? = null
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var initialOffsetX = 0f
    private var initialOffsetY = 0f
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    fun resetArrowPadPosition() {
        arrowPadX = screenW * 0.5f
        arrowPadY = screenH * 0.72f
    }

    fun addLine(line: RulerLine) {
        lines.add(line)
    }

    fun lineCount(): Int = lines.size

    fun addHalo(halo: SpotHalo) {
        halos.add(halo)
    }

    fun haloCount(): Int = halos.size

    fun removeSelectedOrLast() {
        selectedPoint?.let { points.remove(it); selectedPoint = null; return }
        val selHalo = selectedHalo
        if (selHalo != null) {
            halos.remove(selHalo)
            selectedHalo = halos.lastOrNull()
            return
        }

        val selLine = selectedLine
        if (selLine != null) {
            lines.remove(selLine)
            crossings.keys.removeAll { it.vId == selLine.id || it.hId == selLine.id }
            selectedLine = lines.lastOrNull()
        } else if (points.isNotEmpty()) {
            points.removeAt(points.lastIndex)
        } else if (halos.isNotEmpty()) {
            halos.removeAt(halos.lastIndex)
        } else if (lines.isNotEmpty()) {
            val removed = lines.removeAt(lines.lastIndex)
            crossings.keys.removeAll { it.vId == removed.id || it.hId == removed.id }
        }
    }

    private fun getCrossingState(vId: Int, hId: Int): CrossingState {
        return crossings.getOrPut(CrossingKey(vId, hId)) { CrossingState(visible = vId == 2 && hId == 1) }
    }

    private val linePaint = Paint().apply {
        strokeWidth = 1f
        isAntiAlias = false
    }

    private val selectedLineGlowPaint = Paint().apply {
        strokeWidth = 4f
        isAntiAlias = true
    }

    private val btnPaint = Paint().apply {
        color = Color.parseColor("#E61E293B")
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val btnStrokePaint = Paint().apply {
        color = Color.parseColor("#66FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 2f
        isAntiAlias = true
    }

    private val arrowPaint = Paint().apply {
        color = Color.WHITE
        textSize = 32f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        isAntiAlias = true
    }

    private val gripPaint = Paint().apply {
        color = Color.parseColor("#94A3B8")
        textSize = 26f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        isAntiAlias = true
    }

    private val tagBgPaint = Paint().apply {
        color = Color.parseColor("#D90F172A")
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val tagBorderPaint = Paint().apply {
        color = Color.parseColor("#55FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        isAntiAlias = true
    }

    private val tetherPaint = Paint().apply {
        color = Color.parseColor("#AAFFFFFF")
        strokeWidth = 1.5f
        pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f)
        isAntiAlias = true
    }

    private val hiddenDotPaint = Paint().apply {
        color = Color.parseColor("#99FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 2f
        isAntiAlias = true
    }

    private val tagTextPaint = Paint().apply {
        textSize = 23f
        isFakeBoldText = true
        isAntiAlias = true
    }

    private val haloPaint = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private val haloHandlePaint = Paint().apply {
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    private fun computeBadgeRect(v: RulerLine, h: RulerLine, state: CrossingState): RectF {
        val sx = (v.pos * baseW / screenW.toFloat()).toInt()
        val sy = (h.pos * baseH / screenH.toFloat()).toInt()
        val txtX = "X:$sx "
        val txtY = "Y:$sy"
        val totalW = tagTextPaint.measureText(txtX) + tagTextPaint.measureText(txtY) + 20f
        val boxH = 36f
        val maxX = (width.toFloat() - totalW - 6f).coerceAtLeast(6f)
        val maxY = (height.toFloat() - boxH - 6f).coerceAtLeast(6f)
        val drawX = (v.pos + state.offsetX).coerceIn(6f, maxX)
        val drawY = (h.pos + state.offsetY).coerceIn(6f, maxY)
        return RectF(drawX, drawY, drawX + totalW, drawY + boxH)
    }

    private fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        return hypot((x1 - x2).toDouble(), (y1 - y2).toDouble()).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        for (halo in halos) {
            val r = halo.radius
            val c = halo.color
            val rComp = Color.red(c)
            val gComp = Color.green(c)
            val bComp = Color.blue(c)

            val shader = RadialGradient(
                halo.x,
                halo.y,
                r,
                intArrayOf(
                    Color.argb(28, rComp, gComp, bComp),
                    Color.argb(55, rComp, gComp, bComp),
                    Color.argb(150, rComp, gComp, bComp),
                    Color.argb(45, rComp, gComp, bComp),
                    Color.argb(0, rComp, gComp, bComp)
                ),
                floatArrayOf(0f, 0.58f, 0.78f, 0.91f, 1f),
                Shader.TileMode.CLAMP
            )
            haloPaint.shader = shader
            canvas.drawCircle(halo.x, halo.y, r, haloPaint)
            haloPaint.shader = null

            if (showArrows) {
                val handleX = halo.x + r * 0.78f
                val handleY = halo.y
                haloHandlePaint.color =
                    if (halo == selectedHalo) Color.WHITE else Color.argb(180, rComp, gComp, bComp)
                canvas.drawCircle(
                    handleX,
                    handleY,
                    if (halo == selectedHalo) 16f else 11f,
                    haloHandlePaint
                )
                if (halo == selectedHalo) {
                    canvas.drawCircle(handleX, handleY, 16f, btnStrokePaint)
                }
            }
        }

        for (line in lines) {
            if (line == selectedLine && showArrows) {
                selectedLineGlowPaint.color = Color.argb(
                    55,
                    Color.red(line.color),
                    Color.green(line.color),
                    Color.blue(line.color)
                )
                if (line.isHorizontal) {
                    canvas.drawLine(0f, line.pos, width.toFloat(), line.pos, selectedLineGlowPaint)
                } else {
                    canvas.drawLine(line.pos, 0f, line.pos, height.toFloat(), selectedLineGlowPaint)
                }
            }

            linePaint.color = line.color
            if (line.isHorizontal) {
                canvas.drawLine(0f, line.pos, width.toFloat(), line.pos, linePaint)
            } else {
                canvas.drawLine(line.pos, 0f, line.pos, height.toFloat(), linePaint)
            }
        }

        for (v in lines) {
            if (v.isHorizontal) continue
            for (h in lines) {
                if (!h.isHorizontal) continue

                val state = getCrossingState(v.id, h.id)
                if (!state.visible) {
                    continue
                }

                val rect = computeBadgeRect(v, h, state)
                val sx = (v.pos * baseW / screenW.toFloat()).toInt()
                val sy = (h.pos * baseH / screenH.toFloat()).toInt()
                val txtX = "X:$sx "
                val txtY = "Y:$sy"
                val wX = tagTextPaint.measureText(txtX)

                val closestX = v.pos.coerceIn(rect.left, rect.right)
                val closestY = h.pos.coerceIn(rect.top, rect.bottom)
                if (distance(closestX, closestY, v.pos, h.pos) > 12f) {
                    canvas.drawLine(v.pos, h.pos, closestX, closestY, tetherPaint)
                }

                canvas.drawCircle(v.pos, h.pos, 3.5f, tagBorderPaint)
                canvas.drawRoundRect(rect, 10f, 10f, tagBgPaint)
                canvas.drawRoundRect(rect, 10f, 10f, tagBorderPaint)

                tagTextPaint.color = v.color
                canvas.drawText(txtX, rect.left + 10f, rect.top + 25f, tagTextPaint)
                tagTextPaint.color = h.color
                canvas.drawText(txtY, rect.left + 10f + wX, rect.top + 25f, tagTextPaint)
            }
        }

        for (point in points) {
            val paint = haloHandlePaint
            paint.color = Color.WHITE
            canvas.drawCircle(point.x, point.y, 7f, paint)
            if (point.visible) {
                val text = "X:${(point.x * baseW / screenW).toInt()} Y:${(point.y * baseH / screenH).toInt()}"
                val w = tagTextPaint.measureText(text) + 20f
                val x = (point.x + 14f).coerceIn(0f, (width - w).coerceAtLeast(0f))
                val y = (point.y - 46f).coerceIn(0f, (height - 36f).coerceAtLeast(0f))
                val rect = RectF(x, y, x + w, y + 36f)
                canvas.drawRoundRect(rect, 10f, 10f, tagBgPaint)
                tagTextPaint.color = Color.WHITE
                canvas.drawText(text, x + 10f, y + 25f, tagTextPaint)
            }
        }
        if (!showArrows) return
        selectedPoint?.let {
            val cx = arrowPadX.coerceIn(110f, (width - 110f).coerceAtLeast(110f))
            val cy = arrowPadY.coerceIn(110f, (height - 110f).coerceAtLeast(110f))
            arrowPadX = cx; arrowPadY = cy
            for ((dx, dy, symbol) in listOf(Triple(0f,0f,"✥"), Triple(-72f,0f,"◀"), Triple(72f,0f,"▶"), Triple(0f,-72f,"▲"), Triple(0f,72f,"▼"))) {
                canvas.drawCircle(cx + dx, cy + dy, if (dx == 0f && dy == 0f) 24f else 35f, btnPaint)
                canvas.drawText(symbol, cx + dx, cy + dy + 11f, arrowPaint)
            }
        }

        selectedLine?.let { line ->
            val maxPadX = (width.toFloat() - 110f).coerceAtLeast(110f)
            val maxPadY = (height.toFloat() - 110f).coerceAtLeast(110f)
            val cx = arrowPadX.coerceIn(110f, maxPadX)
            val cy = arrowPadY.coerceIn(110f, maxPadY)
            arrowPadX = cx
            arrowPadY = cy

            canvas.drawCircle(cx, cy, 24f, btnPaint)
            canvas.drawCircle(cx, cy, 24f, btnStrokePaint)
            canvas.drawText("✥", cx, cy + 9f, gripPaint)

            if (line.isHorizontal) {
                val yUp = cy - 72f
                val yDown = cy + 72f

                canvas.drawCircle(cx, yUp, 35f, btnPaint)
                canvas.drawCircle(cx, yUp, 35f, btnStrokePaint)
                canvas.drawText("▲", cx, yUp + 11f, arrowPaint)

                canvas.drawCircle(cx, yDown, 35f, btnPaint)
                canvas.drawCircle(cx, yDown, 35f, btnStrokePaint)
                canvas.drawText("▼", cx, yDown + 11f, arrowPaint)
            } else {
                val xLeft = cx - 72f
                val xRight = cx + 72f

                canvas.drawCircle(xLeft, cy, 35f, btnPaint)
                canvas.drawCircle(xLeft, cy, 35f, btnStrokePaint)
                canvas.drawText("◀", xLeft, cy + 11f, arrowPaint)

                canvas.drawCircle(xRight, cy, 35f, btnPaint)
                canvas.drawCircle(xRight, cy, 35f, btnStrokePaint)
                canvas.drawText("▶", xRight, cy + 11f, arrowPaint)
            }
        }
    }

    private fun cycleColor(current: Int): Int {
        val values = COLOR_PALETTE.values.toList()
        val idx = values.indexOf(current)
        return if (idx == -1) values.first() else values[(idx + 1) % values.size]
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                val now = SystemClock.uptimeMillis()
                val isDoubleTap =
                    (now - lastTapTime < 320L) && (distance(x, y, lastTapX, lastTapY) < 65f)
                lastTapTime = now
                lastTapX = x
                lastTapY = y

                if (selectedPoint != null && showArrows) {
                    val point = selectedPoint!!
                    if (distance(x,y,arrowPadX,arrowPadY) < 42f) {
                        dragMode = DragMode.ARROW_PAD
                        dragStartX = x; dragStartY = y
                        initialOffsetX = arrowPadX; initialOffsetY = arrowPadY
                        return true
                    }
                    for ((dx,dy) in listOf(-1f to 0f, 1f to 0f, 0f to -1f, 0f to 1f)) {
                        if (distance(x,y,arrowPadX + dx * 72f,arrowPadY + dy * 72f) < 45f) {
                            point.x = (point.x + dx).coerceIn(0f,width.toFloat())
                            point.y = (point.y + dy).coerceIn(0f,height.toFloat())
                            invalidate(); return true
                        }
                    }
                }
                for (point in points.asReversed()) {
                    if (distance(x,y,point.x,point.y) < 40f) {
                        selectedLine = null; selectedHalo = null; selectedPoint = point
                        if (isDoubleTap) { point.visible = !point.visible; dragMode = DragMode.NONE }
                        else {
                            dragMode = DragMode.POINT
                            dragStartX = x; dragStartY = y
                            initialOffsetX = point.x; initialOffsetY = point.y
                        }
                        invalidate(); return true
                    }
                }
                if (isDoubleTap) {
                    for (v in lines) {
                        if (v.isHorizontal) continue
                        for (h in lines) {
                            if (!h.isHorizontal) continue
                            val state = getCrossingState(v.id, h.id)
                            if (state.visible) {
                                val rect = computeBadgeRect(v, h, state)
                                if (rect.contains(x, y)) {
                                    state.visible = false
                                    dragMode = DragMode.NONE
                                    invalidate()
                                    return true
                                }
                            }
                        }
                    }

                    for (v in lines) {
                        if (v.isHorizontal) continue
                        for (h in lines) {
                            if (!h.isHorizontal) continue
                            if (distance(x, y, v.pos, h.pos) < 65f) {
                                val state = getCrossingState(v.id, h.id)
                                state.visible = !state.visible
                                dragMode = DragMode.NONE
                                invalidate()
                                return true
                            }
                        }
                    }

                    for (i in halos.indices.reversed()) {
                        val halo = halos[i]
                        if (distance(x, y, halo.x, halo.y) <= halo.radius * 0.85f) {
                            halo.color = cycleColor(halo.color)
                            selectedHalo = halo
                            selectedLine = null
                            dragMode = DragMode.NONE
                            invalidate()
                            return true
                        }
                    }
                }

                if (showArrows) {
                    selectedLine?.let { line ->
                        val cx = arrowPadX
                        val cy = arrowPadY

                        if (distance(x, y, cx, cy) < 42f) {
                            dragMode = DragMode.ARROW_PAD
                            dragStartX = x
                            dragStartY = y
                            initialOffsetX = arrowPadX
                            initialOffsetY = arrowPadY
                            return true
                        }

                        if (line.isHorizontal) {
                            if (distance(x, y, cx, cy - 72f) < 50f) {
                                line.pos = (line.pos - 1f).coerceAtLeast(0f)
                                invalidate()
                                return true
                            }
                            if (distance(x, y, cx, cy + 72f) < 50f) {
                                line.pos = (line.pos + 1f).coerceAtMost(height.toFloat())
                                invalidate()
                                return true
                            }
                        } else {
                            if (distance(x, y, cx - 72f, cy) < 50f) {
                                line.pos = (line.pos - 1f).coerceAtLeast(0f)
                                invalidate()
                                return true
                            }
                            if (distance(x, y, cx + 72f, cy) < 50f) {
                                line.pos = (line.pos + 1f).coerceAtMost(width.toFloat())
                                invalidate()
                                return true
                            }
                        }
                    }
                }

                for (v in lines) {
                    if (v.isHorizontal) continue
                    for (h in lines) {
                        if (!h.isHorizontal) continue
                        val state = getCrossingState(v.id, h.id)
                        if (!state.visible) continue

                        val rect = computeBadgeRect(v, h, state)
                        val expanded = RectF(
                            rect.left - 12f,
                            rect.top - 12f,
                            rect.right + 12f,
                            rect.bottom + 12f
                        )
                        if (expanded.contains(x, y)) {
                            dragMode = DragMode.BADGE
                            activeCrossingKey = CrossingKey(v.id, h.id)
                            dragStartX = x
                            dragStartY = y
                            initialOffsetX = state.offsetX
                            initialOffsetY = state.offsetY
                            return true
                        }
                    }
                }

                if (showArrows) {
                    for (i in halos.indices.reversed()) {
                        val halo = halos[i]
                        val handleX = halo.x + halo.radius * 0.78f
                        val handleY = halo.y
                        if (distance(x, y, handleX, handleY) < 45f) {
                            selectedHalo = halo
                            selectedLine = null
                            dragMode = DragMode.HALO_RESIZE
                            invalidate()
                            return true
                        }
                    }
                }

                var hitLine: RulerLine? = null
                var minDist = 999f
                for (line in lines) {
                    val d = if (line.isHorizontal) abs(line.pos - y) else abs(line.pos - x)
                    if (d < minDist) {
                        minDist = d
                        hitLine = line
                    }
                }

                if (hitLine != null && minDist < 60f) {
                    selectedLine = hitLine
                    selectedHalo = null
                    dragMode = DragMode.LINE
                    invalidate()
                    return true
                }

                for (i in halos.indices.reversed()) {
                    val halo = halos[i]
                    if (distance(x, y, halo.x, halo.y) <= halo.radius * 0.85f) {
                        selectedHalo = halo
                        selectedLine = null
                        dragMode = DragMode.HALO_MOVE
                        dragStartX = x
                        dragStartY = y
                        initialOffsetX = halo.x
                        initialOffsetY = halo.y
                        invalidate()
                        return true
                    }
                }

                selectedLine = null
                selectedHalo = null
                selectedPoint = null
                dragMode = DragMode.NONE
                invalidate()
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                when (dragMode) {
                    DragMode.POINT -> {
                        selectedPoint?.let {
                            it.x = (initialOffsetX + x - dragStartX).coerceIn(0f,width.toFloat())
                            it.y = (initialOffsetY + y - dragStartY).coerceIn(0f,height.toFloat())
                        }
                        invalidate(); return true
                    }
                    DragMode.LINE -> {
                        selectedLine?.let {
                            it.pos = if (it.isHorizontal) {
                                y.coerceIn(0f, height.toFloat())
                            } else {
                                x.coerceIn(0f, width.toFloat())
                            }
                            invalidate()
                        }
                        return true
                    }

                    DragMode.BADGE -> {
                        val key = activeCrossingKey
                        if (key != null) {
                            val state = crossings[key]
                            if (state != null) {
                                state.offsetX =
                                    (initialOffsetX + (x - dragStartX)).coerceIn(-240f, 240f)
                                state.offsetY =
                                    (initialOffsetY + (y - dragStartY)).coerceIn(-240f, 240f)
                                invalidate()
                            }
                        }
                        return true
                    }

                    DragMode.ARROW_PAD -> {
                        val maxPadX = (width.toFloat() - 110f).coerceAtLeast(110f)
                        val maxPadY = (height.toFloat() - 110f).coerceAtLeast(110f)
                        arrowPadX =
                            (initialOffsetX + (x - dragStartX)).coerceIn(110f, maxPadX)
                        arrowPadY =
                            (initialOffsetY + (y - dragStartY)).coerceIn(110f, maxPadY)
                        invalidate()
                        return true
                    }

                    DragMode.HALO_MOVE -> {
                        selectedHalo?.let {
                            it.x =
                                (initialOffsetX + (x - dragStartX)).coerceIn(0f, width.toFloat())
                            it.y =
                                (initialOffsetY + (y - dragStartY)).coerceIn(0f, height.toFloat())
                            invalidate()
                        }
                        return true
                    }

                    DragMode.HALO_RESIZE -> {
                        selectedHalo?.let {
                            val dist = distance(x, y, it.x, it.y)
                            it.radius = (dist / 0.78f).coerceIn(50f, 650f)
                            invalidate()
                        }
                        return true
                    }

                    DragMode.NONE -> return false
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = DragMode.NONE
                activeCrossingKey = null
            }
        }

        return false
    }
}
