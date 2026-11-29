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
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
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

data class CrossingState(
    var visible: Boolean = true,
    var offsetX: Float = 14f,
    var offsetY: Float = -46f
)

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

    private val prefs by lazy { getSharedPreferences("PixelRulerPrefs", Context.MODE_PRIVATE) }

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

    private fun createRoundedBg(color: Int, radiusPx: Float, strokeColor: Int = Color.TRANSPARENT): GradientDrawable {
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
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE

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
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        wm.addView(canvasView, canvasParams)
    }

    private fun toggleUnderneathTouch(btn: Button) {
        isUnderneathTouchOn = !isUnderneathTouchOn
        if (isUnderneathTouchOn) {
            canvasParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
            btn.text = "Tactile: ON"
            btn.background = createRoundedBg(Color.parseColor("#CC16A34A"), 20f)
        } else {
            canvasParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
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
            background = createRoundedBg(Color.parseColor("#E6111827"), 32f, Color.parseColor("#44FFFFFF"))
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
            layoutParams = LinearLayout.LayoutParams(235, 72).apply { setMargins(0, 0, 0, 8) }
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
                val newLine = RulerLine(nextLineId++, true, y.coerceAtMost(screenH - 120f), c)
                canvasView.addLine(newLine)
                canvasView.selectedHalo = null
                canvasView.selectedLine = newLine
                canvasView.invalidate()
            },
            "+ V" to {
                val c = prefs.getInt("color_v", Color.parseColor("#00E5FF"))
                val x = (screenW * 0.35f) + (canvasView.lineCount() * 40f)
                val newLine = RulerLine(nextLineId++, false, x.coerceAtMost(screenW - 120f), c)
                canvasView.addLine(newLine)
                canvasView.selectedHalo = null
                canvasView.selectedLine = newLine
                canvasView.invalidate()
            },
            "+ Halo" to {
                val haloColor = prefs.getInt("color_halo", Color.parseColor("#FFEA00"))
                val offset = (canvasView.haloCount() * 45f)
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
            "-" to {
                canvasView.removeSelectedOrLast()
                canvasView.invalidate()
            },
            "Other side" to {
                isPanelRight = !isPanelRight
panelParams.gravity = (if (isPanelRight) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL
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
val lp = LinearLayout.LayoutParams(235, 80).apply { setMargins(0, 5, 0, 5) }
layoutParams = lp
setOnClickListener { action() }
}
if (label == "Tactile: OFF") touchBtn = btn
buttonsContainer.addView(btn)
}
val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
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
).apply { setMargins(0, 0, 0, if (isPanelCollapsed) 0 else 8) }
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
val lblH = TextView(this).apply { text = "Couleur lignes Horizontales (Y) :" }
val spinH = Spinner(this).apply {
adapter = ArrayAdapter(this@OverlayService, android.R.layout.simple_spinner_dropdown_item, colorNames)
val savedH = prefs.getInt("color_h", Color.parseColor("#FF1744"))
setSelection(colors.values.indexOf(savedH).coerceAtLeast(0))
}
val lblV = TextView(this).apply { text = "Couleur lignes Verticales (X) :" }
val spinV = Spinner(this).apply {
adapter = ArrayAdapter(this@OverlayService, android.R.layout.simple_spinner_dropdown_item, colorNames)
val savedV = prefs.getInt("color_v", Color.parseColor("#00E5FF"))
setSelection(colors.values.indexOf(savedV).coerceAtLeast(0))
}
val lblHalo = TextView(this).apply { text = "Couleur par défaut du Cercle Flou (Halo) :" }
val spinHalo = Spinner(this).apply {
adapter = ArrayAdapter(this@OverlayService, android.R.layout.simple_spinner_dropdown_item, colorNames)
val savedHalo = prefs.getInt("color_halo", Color.parseColor("#FFEA00"))
setSelection(colors.values.indexOf(savedHalo).coerceAtLeast(0))
}
layout.addView(TextView(this).apply { text = "Taille d'écran de base (Largeur X / Hauteur Y) :" })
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
val chosenH = colors[colorNames[spinH.selectedItemPosition]] ?: Color.parseColor("#FF1744")
val chosenV = colors[colorNames[spinV.selectedItemPosition]] ?: Color.parseColor("#00E5FF")
val chosenHalo = colors[colorNames[spinHalo.selectedItemPosition]] ?: Color.parseColor("#FFEA00")
prefs.edit()
.putInt("base_w", newW)
.putInt("base_h", newH)
.putInt("color_h", chosenH)
.putInt("color_v", chosenV)
.putInt("color_halo", chosenHalo)
.apply()
canvasView.baseW = newW
canvasView.baseH = newH
for (line in canvasView.getLinesList()) {
line.color = if (line.isHorizontal) chosenH else chosenV
}
canvasView.invalidate()
Toast.makeText(this, "Paramètres sauvegardés ($newW×$newH)", Toast.LENGTH_SHORT).show()
}
.setNegativeButton("Annuler", null)
.create()
val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
dialog.window?.setType(type)
dialog.show()
}
private fun cleanupAndStop() {
if (viewsAdded) {
try { wm.removeViewImmediate(canvasView) } catch (: Exception) {}
try { wm.removeViewImmediate(panelLayout) } catch (: Exception) {}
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
val COLOR_PALETTE: LinkedHashMap<String, Int> = linkedMapOf(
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
private val lines = ArrayList()
private val halos = ArrayList()
private val crossings = HashMap<Long, CrossingState>()
var selectedLine: RulerLine? = null
var selectedHalo: SpotHalo? = null
var showArrows = true
var baseW = 1080
var baseH = 2400
var screenW = 1080
var screenH = 2400
// Position amovible du pavé de flèches 1px
private var arrowPadX = 540f
private var arrowPadY = 1200f
// États d'interaction
private enum class DragMode {
NONE, LINE, BADGE, HALO_MOVE, HALO_RESIZE, ARROW_PAD
}
private var dragMode = DragMode.NONE
private var activeCrossingKey: Long? = null
private var dragStartX = 0f
private var dragStartY = 0f
private var initialOffsetX = 0f
private var initialOffsetY = 0f
// Détection double-tap
private var lastTapTime = 0L
private var lastTapX = 0f
private var lastTapY = 0f
fun resetArrowPadPosition() {
arrowPadX = screenW * 0.5f
arrowPadY = screenH * 0.72f
}
fun addLine(line: RulerLine) { lines.add(line) }
fun lineCount(): Int = lines.size
fun getLinesList(): List = lines
fun addHalo(halo: SpotHalo) { halos.add(halo) }
fun haloCount(): Int = halos.size
fun removeSelectedOrLast() {
val selHalo = selectedHalo
if (selHalo != null) {
halos.remove(selHalo)
selectedHalo = halos.lastOrNull()
return
}
val selLine = selectedLine
if (selLine != null) {
lines.remove(selLine)
crossings.keys.removeAll { key ->
val vId = (key shr 32).toInt()
val hId = key.toInt()
vId == selLine.id || hId == selLine.id
}
selectedLine = lines.lastOrNull()
} else if (halos.isNotEmpty()) {
halos.removeAt(halos.lastIndex)
} else if (lines.isNotEmpty()) {
val removed = lines.removeAt(lines.lastIndex)
crossings.keys.removeAll { key ->
val vId = (key shr 32).toInt()
val hId = key.toInt()
vId == removed.id || hId == removed.id
}
}
}
private fun crossingKey(vId: Int, hId: Int): Long = (vId.toLong() shl 32) or (hId.toLong() and 0xffffffffL)
private fun getCrossingState(vId: Int, hId: Int): CrossingState {
val key = crossingKey(vId, hId)
return crossings.getOrPut(key) { CrossingState() }
}
// Paints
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
val drawX = (v.pos + state.offsetX).coerceIn(6f, (width - totalW - 6f).coerceAtLeast(6f))
val drawY = (h.pos + state.offsetY).coerceIn(6f, (height - boxH - 6f).coerceAtLeast(6f))
return RectF(drawX, drawY, drawX + totalW, drawY + boxH)
}
override fun onDraw(canvas: Canvas) {
super.onDraw(canvas)
// 1. Dessiner les Halos flous ("overlay sur l'overlay")
for (halo in halos) {
val r = halo.radius
val c = halo.color
val rComp = Color.red(c)
val gComp = Color.green(c)
val bComp = Color.blue(c)
// Dégradé radial doux : centre léger, anneau lumineux flou, bord extérieur qui s'estompe à 0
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
// Poignée de redimensionnement sur le bord droit si le halo est sélectionné ou tactile actif
if (showArrows) {
val handleX = halo.x + r * 0.78f
val handleY = halo.y
haloHandlePaint.color = if (halo == selectedHalo) Color.WHITE else Color.argb(180, rComp, gComp, bComp)
canvas.drawCircle(handleX, handleY, if (halo == selectedHalo) 16f else 11f, haloHandlePaint)
if (halo == selectedHalo) {
canvas.drawCircle(handleX, handleY, 16f, btnStrokePaint)
}
}
}
// 2. Dessiner les lignes de mesure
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
// 3. Dessiner les croisements et bulles de coordonnées choisies
for (v in lines) {
if (v.isHorizontal) continue
for (h in lines) {
if (!h.isHorizontal) continue
val state = getCrossingState(v.id, h.id)
if (!state.visible) {
// Petit repère discret pour pouvoir double-taper dessus et réactiver
canvas.drawCircle(v.pos, h.pos, 7f, hiddenDotPaint)
continue
}
val rect = computeBadgeRect(v, h, state)
val sx = (v.pos * baseW / screenW.toFloat()).toInt()
val sy = (h.pos * baseH / screenH.toFloat()).toInt()
val txtX = "X:$sx "
val txtY = "Y:$sy"
val wX = tagTextPaint.measureText(txtX)
// Trait fin reliant le croisement à la bulle si elle a été déplacée
val closestX = v.pos.coerceIn(rect.left, rect.right)
val closestY = h.pos.coerceIn(rect.top, rect.bottom)
if (hypot((closestX - v.pos).toDouble(), (closestY - h.pos).toDouble()) > 12.0) {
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
// 4. Pavé de flèches 1px amovible
if (!showArrows) return
selectedLine?.let { line ->
val cx = arrowPadX.coerceIn(110f, (width - 110f).coerceAtLeast(110f))
val cy = arrowPadY.coerceIn(110f, (height - 110f).coerceAtLeast(110f))
arrowPadX = cx
arrowPadY = cy
// Poignée centrale pour déplacer le pavé de flèches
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
val isDoubleTap = (now - lastTapTime < 320L) && (hypot((x - lastTapX).toDouble(), (y - lastTapY).toDouble()) < 65.0)
lastTapTime = now
lastTapX = x
lastTapY = y
// A. Double-tap : activer/désactiver coordonnées d'un croisement ou changer couleur d'un halo
if (isDoubleTap) {
// 1) Double-tap sur une bulle visible -> masquer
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
// 2) Double-tap près d'un croisement -> basculer affichage
for (v in lines) {
if (v.isHorizontal) continue
for (h in lines) {
if (!h.isHorizontal) continue
if (hypot((x - v.pos).toDouble(), (y - h.pos).toDouble()) < 65.0) {
val state = getCrossingState(v.id, h.id)
state.visible = !state.visible
dragMode = DragMode.NONE
invalidate()
return true
}
}
}
// 3) Double-tap dans un halo -> changer sa couleur
for (i in halos.indices.reversed()) {
val halo = halos[i]
if (hypot((x - halo.x).toDouble(), (y - halo.y).toDouble()) <= halo.radius * 0.85) {
halo.color = cycleColor(halo.color)
selectedHalo = halo
selectedLine = null
dragMode = DragMode.NONE
invalidate()
return true
}
}
}
// B. Pavé de flèches 1px amovible
if (showArrows) {
selectedLine?.let { line ->
val cx = arrowPadX
val cy = arrowPadY
// Poignée centrale pour déplacer les flèches
if (hypot((x - cx).toDouble(), (y - cy).toDouble()) < 42.0) {
dragMode = DragMode.ARROW_PAD
dragStartX = x
dragStartY = y
initialOffsetX = arrowPadX
initialOffsetY = arrowPadY
return true
}
if (line.isHorizontal) {
if (hypot((x - cx).toDouble(), (y - (cy - 72f)).toDouble()) < 50.0) {
line.pos = (line.pos - 1f).coerceAtLeast(0f)
invalidate(); return true
}
if (hypot((x - cx).toDouble(), (y - (cy + 72f)).toDouble()) < 50.0) {
line.pos = (line.pos + 1f).coerceAtMost(height.toFloat())
invalidate(); return true
}
} else {
if (hypot((x - (cx - 72f)).toDouble(), (y - cy).toDouble()) < 50.0) {
line.pos = (line.pos - 1f).coerceAtLeast(0f)
invalidate(); return true
}
if (hypot((x - (cx + 72f)).toDouble(), (y - cy).toDouble()) < 50.0) {
line.pos = (line.pos + 1f).coerceAtMost(width.toFloat())
invalidate(); return true
}
}
}
}
// C. Glisser une bulle de coordonnées visible
for (v in lines) {
if (v.isHorizontal) continue
for (h in lines) {
if (!h.isHorizontal) continue
val state = getCrossingState(v.id, h.id)
if (!state.visible) continue
val rect = computeBadgeRect(v, h, state)
val expanded = RectF(rect.left - 12f, rect.top - 12f, rect.right + 12f, rect.bottom + 12f)
if (expanded.contains(x, y)) {
dragMode = DragMode.BADGE
activeCrossingKey = crossingKey(v.id, h.id)
dragStartX = x
dragStartY = y
initialOffsetX = state.offsetX
initialOffsetY = state.offsetY
return true
}
}
}
// D. Poignée de redimensionnement d'un Halo
if (showArrows) {
for (i in halos.indices.reversed()) {
val halo = halos[i]
val handleX = halo.x + halo.radius * 0.78f
val handleY = halo.y
if (hypot((x - handleX).toDouble(), (y - handleY).toDouble()) < 45.0) {
selectedHalo = halo
selectedLine = null
dragMode = DragMode.HALO_RESIZE
invalidate()
return true
}
}
}
// E. Sélection / déplacement d'une ligne de règle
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
// F. Sélection / déplacement d'un Halo
for (i in halos.indices.reversed()) {
val halo = halos[i]
if (hypot((x - halo.x).toDouble(), (y - halo.y).toDouble()) <= halo.radius * 0.85) {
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
// G. Désélection si appui dans le vide
selectedLine = null
selectedHalo = null
dragMode = DragMode.NONE
invalidate()
return false
}
MotionEvent.ACTION_MOVE -> {
when (dragMode) {
DragMode.LINE -> {
selectedLine?.let {
it.pos = if (it.isHorizontal) y.coerceIn(0f, height.toFloat()) else x.coerceIn(0f, width.toFloat())
invalidate()
}
return true
}
DragMode.BADGE -> {
val key = activeCrossingKey
if (key != null) {
val state = crossings[key]
if (state != null) {
// Limite le déplacement à ±240px autour du croisement pour rester proche
state.offsetX = (initialOffsetX + (x - dragStartX)).coerceIn(-240f, 240f)
state.offsetY = (initialOffsetY + (y - dragStartY)).coerceIn(-240f, 240f)
invalidate()
}
}
return true
}
DragMode.ARROW_PAD -> {
arrowPadX = (initialOffsetX + (x - dragStartX)).coerceIn(110f, (width - 110f).coerceAtLeast(110f))
arrowPadY = (initialOffsetY + (y - dragStartY)).coerceIn(110f, (height - 110f).coerceAtLeast(110f))
invalidate()
return true
}
DragMode.HALO_MOVE -> {
selectedHalo?.let {
it.x = (initialOffsetX + (x - dragStartX)).coerceIn(0f, width.toFloat())
it.y = (initialOffsetY + (y - dragStartY)).coerceIn(0f, height.toFloat())
invalidate()
}
return true
}
DragMode.HALO_RESIZE -> {
selectedHalo?.let {
val dist = hypot((x - it.x).toDouble(), (y - it.y).toDouble()).toFloat()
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