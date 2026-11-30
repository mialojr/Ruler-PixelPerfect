
package com.pixel.ruler

import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.*
import android.util.DisplayMetrics
import android.view.*
import android.widget.*
import kotlin.math.*

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 23 &&
            !Settings.canDrawOverlays(this)) {
            startActivityForResult(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                ), 1001
            )
        } else launch()
    }

    private fun launch() {
        startService(Intent(this, OverlayService::class.java))
        finish()
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001) {
            if (Build.VERSION.SDK_INT < 23 ||
                Settings.canDrawOverlays(this)) launch()
            else finish()
        }
    }
}

class RulerLine(
    val id: Int,
    val horizontal: Boolean,
    var pos: Float,
    var color: Int
)

class RulerPoint(
    var x: Float,
    var y: Float,
    var visible: Boolean = true
)

class SpotHalo(
    var x: Float,
    var y: Float,
    var radius: Float,
    var color: Int
)

data class CrossingKey(val v: Int, val h: Int)

class CrossingState(
    var visible: Boolean,
    var dx: Float = 14f,
    var dy: Float = -46f
)

class OverlayService : Service() {

    private lateinit var wm: WindowManager
    private lateinit var ruler: RulerCanvasView
    private lateinit var cp: WindowManager.LayoutParams
    private lateinit var pp: WindowManager.LayoutParams
    private lateinit var panel: LinearLayout
    private lateinit var buttons: LinearLayout

    private var settingsPanel: View? = null
    private var colorDialog: AlertDialog? = null
    private var through = false
    private var nextId = 1
    private var sw = 1080
    private var sh = 2400

    private val prefs by lazy {
        getSharedPreferences("PixelRulerPrefs", MODE_PRIVATE)
    }

    private fun type() =
        if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    private fun dp(n: Int) =
        (n * resources.displayMetrics.density).roundToInt()

    private fun bg(c: Int) = GradientDrawable().apply {
        setColor(c)
        cornerRadius = dp(8).toFloat()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ) = START_NOT_STICKY

    override fun onCreate() {
        super.onCreate()

        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)

        sw = m.widthPixels
        sh = m.heightPixels

        ruler = RulerCanvasView(this).apply {
            baseW = prefs.getInt("base_w", sw).coerceAtLeast(1)
            baseH = prefs.getInt("base_h", sh).coerceAtLeast(1)

            intensity = prefs.getInt(
                "halo_intensity_v2", 20
            ).coerceIn(0, 100)

            feather = prefs.getInt(
                "halo_feather_v2", 65
            ).coerceIn(10, 100)

            dim = prefs.getInt(
                "spotlight_intensity_v2", 40
            ).coerceIn(0, 100)

            spotlight = prefs.getBoolean(
                "spotlight_enabled", false
            )

            radius = prefs.getFloat(
                "halo_radius", 150f
            ).coerceIn(50f, 650f)
        }

        cp = WindowManager.LayoutParams(
            sw, sh, type(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT

            if (Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams
                        .LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        wm.addView(ruler, cp)

        addLine(true, sh * .45f)
        addLine(false, sw * .42f)

        ruler.selected = ruler.lines.first()

        createPanel()
    }

    private fun createPanel() {

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(0xF2111827.toInt())
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        pp = WindowManager.LayoutParams(
            -2, -2, type(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = prefs.getInt("panel_x", sw - dp(105))
            y = prefs.getInt("panel_y", sh / 4)
        }

        val handle = TextView(this).apply {
            text = "⠿ Pixel Ruler"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(3), dp(9), dp(3), dp(9))
        }

        panel.addView(handle, LinearLayout.LayoutParams(-1, -2))

        makeDraggable(handle, panel, pp) {
            savePanelPosition()
        }

        val collapse = Button(this).apply {
            text = "Masquer ▸"
            isAllCaps = false
            textSize = 11f
            setTextColor(Color.WHITE)
            background = bg(0xFF334155.toInt())
            minHeight = 0
            minimumHeight = 0
        }

        panel.addView(
            collapse,
            LinearLayout.LayoutParams(dp(94), dp(32))
        )

        buttons = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        panel.addView(buttons)

        collapse.setOnClickListener {
            val hidden = buttons.visibility == View.VISIBLE

            buttons.visibility =
                if (hidden) View.GONE else View.VISIBLE

            collapse.text =
                if (hidden) "Afficher" else "Masquer ▸"

            panel.post {
                clampPanel(panel, pp)
                savePanelPosition()
            }
        }

        fun button(
            label: String,
            action: (Button) -> Unit
        ): Button {
            val b = Button(this).apply {
                text = label
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = bg(0xFF334155.toInt())
                setPadding(dp(2), 0, dp(2), 0)
                minHeight = 0
                minimumHeight = 0
                setOnClickListener { action(this) }
            }

            buttons.addView(
                b,
                LinearLayout.LayoutParams(
                    dp(94), dp(34)
                ).apply {
                    setMargins(0, dp(2), 0, dp(2))
                }
            )

            return b
        }

        button("Off") {
            stopSelf()
        }

        button("Tactile : OFF") { b ->
            through = !through

            cp.flags =
                if (through)
                    cp.flags or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                else
                    cp.flags and
                        WindowManager.LayoutParams
                            .FLAG_NOT_TOUCHABLE.inv()

            cp.alpha =
                if (through && Build.VERSION.SDK_INT >= 31) {
                    val input = getSystemService(
                        android.hardware.input.InputManager::class.java
                    )
                    minOf(
                        .79f,
                        input.maximumObscuringOpacityForTouch
                    )
                } else 1f

            ruler.controls = !through

            b.text =
                if (through) "Tactile : ON"
                else "Tactile : OFF"

            b.background = bg(
                if (through) 0xFF166534.toInt()
                else 0xFF334155.toInt()
            )

            wm.updateViewLayout(ruler, cp)
            ruler.invalidate()
        }

        button("+ H") {
            addLine(
                true,
                (sh * .35f + ruler.lines.size * 40)
                    .coerceAtMost(sh - 20f)
            )
        }

        button("+ V") {
            addLine(
                false,
                (sw * .35f + ruler.lines.size * 40)
                    .coerceAtMost(sw - 20f)
            )
        }

        button("+ Halo") {
            val o = ruler.halos.size * 35f

            val h = SpotHalo(
                (sw * .5f + o).coerceAtMost(sw - 20f),
                (sh * .5f + o).coerceAtMost(sh - 20f),
                ruler.radius,
                prefs.getInt("color_halo_live", Color.BLACK)
            )

            ruler.halos.add(h)
            ruler.selected = h
            ruler.invalidate()
        }

        button("+ Point") {
            val o = ruler.points.size * 30f

            val p = RulerPoint(
                (sw * .5f + o).coerceAtMost(sw - 10f),
                (sh * .5f + o).coerceAtMost(sh - 10f)
            )

            ruler.points.add(p)
            ruler.selected = p
            ruler.invalidate()
        }

        val spot = button(
            if (ruler.spotlight) "Spotlight : ON"
            else "Spotlight : OFF"
        ) { b ->
            ruler.spotlight = !ruler.spotlight

            b.text =
                if (ruler.spotlight) "Spotlight : ON"
                else "Spotlight : OFF"

            save()
            ruler.invalidate()
        }

        button("− Supprimer") {
            ruler.removeSelected()
        }

        button("Autre côté") {
            pp.x =
                if (pp.x > sw / 2) 0
                else (sw - panel.width).coerceAtLeast(0)

            clampPanel(panel, pp)
            savePanelPosition()
        }

        button("Paramètres") {
            settings {
                spot.text =
                    if (ruler.spotlight) "Spotlight : ON"
                    else "Spotlight : OFF"
            }
        }

        wm.addView(panel, pp)

        panel.post {
            clampPanel(panel, pp)
        }
    }

    private fun clampPanel(
        view: View,
        lp: WindowManager.LayoutParams
    ) {
        lp.x = lp.x.coerceIn(
            0, (sw - view.width).coerceAtLeast(0)
        )

        lp.y = lp.y.coerceIn(
            0, (sh - view.height).coerceAtLeast(0)
        )

        if (view.isAttachedToWindow) {
            wm.updateViewLayout(view, lp)
        }
    }

    private fun makeDraggable(
        handle: View,
        target: View,
        lp: WindowManager.LayoutParams,
        done: () -> Unit = {}
    ) {
        var sx = 0f
        var sy = 0f
        var ox = 0
        var oy = 0

        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {

                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX
                    sy = e.rawY
                    ox = lp.x
                    oy = lp.y
                }

                MotionEvent.ACTION_MOVE -> {
                    lp.x = (ox + e.rawX - sx).toInt()
                    lp.y = (oy + e.rawY - sy).toInt()
                    clampPanel(target, lp)
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> done()
            }
            true
        }
    }

    private fun savePanelPosition() {
        prefs.edit()
            .putInt("panel_x", pp.x)
            .putInt("panel_y", pp.y)
            .apply()
    }

    private fun addLine(h: Boolean, pos: Float) {
        val l = RulerLine(
            nextId++,
            h,
            pos,
            prefs.getInt(
                if (h) "color_h" else "color_v",
                if (h) 0xFFFF1744.toInt()
                else 0xFF00E5FF.toInt()
            )
        )

        ruler.lines.add(l)
        ruler.selected = l
        ruler.invalidate()
    }

    private fun save() {
        prefs.edit()
            .putInt("base_w", ruler.baseW)
            .putInt("base_h", ruler.baseH)
            .putInt("halo_intensity_v2", ruler.intensity)
            .putInt("halo_feather_v2", ruler.feather)
            .putInt("spotlight_intensity_v2", ruler.dim)
            .putBoolean("spotlight_enabled", ruler.spotlight)
            .putFloat("halo_radius", ruler.radius)
            .apply()
    }

    private fun settings(done: () -> Unit) {

        settingsPanel?.let {
            wm.removeView(it)
            settingsPanel = null
            return
        }

        val ctx = ContextThemeWrapper(
            this, android.R.style.Theme_Material
        )

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = bg(0xF2222222.toInt())
            setPadding(dp(8), dp(4), dp(8), dp(8))
        }

        val lp = WindowManager.LayoutParams(
            minOf(dp(265), sw),
            -2,
            type(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = prefs.getInt("settings_x", 0)
            y = prefs.getInt("settings_y", dp(35))
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        root.addView(header)

        val handle = TextView(ctx).apply {
            text = "⠿ Réglages"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(8), dp(12), 0, dp(12))
        }

        header.addView(
            handle,
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        makeDraggable(handle, root, lp) {
            prefs.edit()
                .putInt("settings_x", lp.x)
                .putInt("settings_y", lp.y)
                .apply()
        }

        header.addView(
            Button(ctx).apply {
                text = "×"
                setOnClickListener {
                    settingsPanel = null
                    wm.removeView(root)
                }
            },
            LinearLayout.LayoutParams(dp(48), dp(44))
        )

        val scroll = ScrollView(ctx)

        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                -1, minOf(dp(460), sh / 2)
            )
        )

        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        scroll.addView(box)

        fun label(s: String) = TextView(ctx).apply {
            text = s
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(dp(4), dp(7), dp(4), 0)
            box.addView(this)
        }

        fun update() {
            save()
            ruler.invalidate()
            done()
        }

        fun slider(
            s: String,
            n: Int,
            min: Int,
            max: Int,
            suffix: String = "%",
            change: (Int) -> Unit
        ) {
            val l = label("$s : $n$suffix")

            box.addView(SeekBar(ctx).apply {
                this.max = max - min
                progress = (n - min).coerceIn(0, this.max)

                setOnSeekBarChangeListener(
                    object : SeekBar.OnSeekBarChangeListener {

                        override fun onProgressChanged(
                            b: SeekBar?,
                            p: Int,
                            user: Boolean
                        ) {
                            val v = p + min
                            l.text = "$s : $v$suffix"
                            change(v)
                            update()
                        }

                        override fun onStartTrackingTouch(
                            b: SeekBar?
                        ) {}

                        override fun onStopTrackingTouch(
                            b: SeekBar?
                        ) {}
                    }
                )
            })
        }

        fun colors(
            title: String,
            key: String,
            default: Int,
            change: (Int) -> Unit
        ) {
            label(title)

            val b = Button(ctx)

            fun refresh(c: Int) {
                b.text = hex(c)
                b.background = bg(c)

                val light =
                    Color.red(c) * .299 +
                    Color.green(c) * .587 +
                    Color.blue(c) * .114

                b.setTextColor(
                    if (light > 145) Color.BLACK
                    else Color.WHITE
                )
            }

            refresh(prefs.getInt(key, default))

            b.setOnClickListener {
                showColorPicker(
                    title,
                    prefs.getInt(key, default)
                ) { c ->
                    prefs.edit().putInt(key, c).apply()
                    change(c)
                    refresh(c)
                    update()
                }
            }

            box.addView(
                b,
                LinearLayout.LayoutParams(-1, dp(42))
            )
        }

        colors(
            "Couleur du halo",
            "color_halo_live",
            Color.BLACK
        ) { c ->
            ruler.halos.forEach { it.color = c }
        }

        slider("Intensité", ruler.intensity, 0, 100) {
            ruler.intensity = it
        }

        slider("Fondu", ruler.feather, 10, 100) {
            ruler.feather = it
        }

        slider(
            "Rayon",
            (ruler.selected as? SpotHalo)
                ?.radius?.toInt() ?: ruler.radius.toInt(),
            50, 650, " px"
        ) {
            ruler.radius = it.toFloat()

            val selected = ruler.selected as? SpotHalo

            if (selected != null) {
                selected.radius = ruler.radius
            } else {
                ruler.halos.forEach { h ->
                    h.radius = ruler.radius
                }
            }
        }

        box.addView(Switch(ctx).apply {
            text = "Spotlight"
            setTextColor(Color.WHITE)
            isChecked = ruler.spotlight

            setOnCheckedChangeListener { _, v ->
                ruler.spotlight = v
                update()
            }
        })

        slider(
            "Assombrissement", ruler.dim, 0, 100
        ) {
            ruler.dim = it
        }

        colors(
            "Couleur horizontale",
            "color_h",
            0xFFFF1744.toInt()
        ) { c ->
            ruler.lines.filter { it.horizontal }
                .forEach { it.color = c }
        }

        colors(
            "Couleur verticale",
            "color_v",
            0xFF00E5FF.toInt()
        ) { c ->
            ruler.lines.filter { !it.horizontal }
                .forEach { it.color = c }
        }

        fun reference(
            title: String,
            current: Int,
            change: (Int) -> Unit
        ) {
            label(title)

            box.addView(Button(ctx).apply {
                text = current.toString()

                setOnClickListener {

                    val button = this

                    val field = EditText(ctx).apply {
                        inputType = InputType.TYPE_CLASS_NUMBER
                        setText(button.text.toString())
                        selectAll()
                    }

                    val d = AlertDialog.Builder(ctx)
                        .setTitle(title)
                        .setView(field)
                        .setPositiveButton("OK") { _, _ ->
                            field.text.toString()
                                .toIntOrNull()
                                ?.takeIf { it > 0 }
                                ?.let { v ->
                                    change(v)
                                    button.text = v.toString()
                                    update()
                                }
                        }
                        .setNegativeButton("Annuler", null)
                        .create()

                    d.window?.setType(type())
                    d.show()
                }
            })
        }

        reference(
            "Largeur de référence", ruler.baseW
        ) {
            ruler.baseW = it
        }

        reference(
            "Hauteur de référence", ruler.baseH
        ) {
            ruler.baseH = it
        }

        wm.addView(root, lp)
        settingsPanel = root

        root.post {
            clampPanel(root, lp)
        }
    }

    private fun hex(c: Int): String =
        String.format(
            java.util.Locale.US,
            "#%06X",
            c and 0xFFFFFF
        )

    private fun showColorPicker(
        title: String,
        initial: Int,
        change: (Int) -> Unit
    ) {
        colorDialog?.dismiss()

        val ctx = ContextThemeWrapper(
            this, android.R.style.Theme_Material
        )

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }

        val picker = HSVPicker(ctx, initial)

        root.addView(
            picker,
            LinearLayout.LayoutParams(-1, dp(190))
        )

        val preview = View(ctx).apply {
            background = bg(initial)
        }

        root.addView(
            preview,
            LinearLayout.LayoutParams(-1, dp(32)).apply {
                topMargin = dp(8)
            }
        )

        val field = EditText(ctx).apply {
            setSingleLine(true)
            inputType =
                InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.LengthFilter(7))
            setText(hex(initial))
            hint = "#RRGGBB"
        }

        root.addView(field)

        var syncing = false
        var current = initial

        fun applyColor(c: Int, updateField: Boolean) {
            current = c
            preview.background = bg(c)

            if (updateField) {
                syncing = true
                field.setText(hex(c))
                syncing = false
            }

            change(c)
        }

        picker.onColorChanged = { c ->
            applyColor(c, true)
        }

        field.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int
                ) {}

                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int
                ) {
                    if (syncing) return

                    val value = s.toString()
                        .trim().removePrefix("#")

                    if (value.matches(
                            Regex("[0-9a-fA-F]{6}")
                        )
                    ) {
                        val c = Color.parseColor("#$value")
                        picker.setColor(c)
                        applyColor(c, false)
                    }
                }

                override fun afterTextChanged(s: Editable?) {}
            }
        )

        val palette = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        root.addView(palette)

        RulerCanvasView.palette.values
            .toList()
            .chunked(7)
            .forEach { colors ->

                val row = LinearLayout(ctx)

                colors.forEach { c ->
                    val item = View(ctx).apply {
                        background = bg(c)
                        setOnClickListener {
                            picker.setColor(c)
                            applyColor(c, true)
                        }
                    }

                    row.addView(
                        item,
                        LinearLayout.LayoutParams(
                            0, dp(30), 1f
                        ).apply {
                            setMargins(
                                dp(2), dp(3), dp(2), dp(3)
                            )
                        }
                    )
                }

                palette.addView(row)
            }

        val d = AlertDialog.Builder(ctx)
            .setTitle(title)
            .setView(root)
            .setPositiveButton("OK") { _, _ ->
                change(current)
            }
            .setNegativeButton("Annuler") { _, _ ->
                change(initial)
            }
            .create()

        d.setOnCancelListener {
            change(initial)
        }

        d.setOnDismissListener {
            colorDialog = null
        }

        d.window?.setType(type())

        d.window?.setSoftInputMode(
            WindowManager.LayoutParams
                .SOFT_INPUT_STATE_ALWAYS_HIDDEN
        )

        colorDialog = d
        d.show()
    }

    override fun onDestroy() {
        colorDialog?.dismiss()

        settingsPanel?.let {
            runCatching { wm.removeViewImmediate(it) }
        }

        if (::ruler.isInitialized) {
            runCatching { wm.removeViewImmediate(ruler) }
        }

        if (::panel.isInitialized) {
            runCatching { wm.removeViewImmediate(panel) }
        }

        super.onDestroy()
    }
}

class HSVPicker(
    ctx: Context,
    initial: Int
) : View(ctx) {

    private val hsv = FloatArray(3)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private val density =
        resources.displayMetrics.density

    private val gap = 12f * density
    private val hueWidth = 24f * density
    private var mode = 0

    var onColorChanged: ((Int) -> Unit)? = null

    init {
        Color.colorToHSV(initial, hsv)
    }

    fun setColor(c: Int) {
        Color.colorToHSV(c, hsv)
        invalidate()
    }

    private fun squareWidth() =
        (width - gap - hueWidth).coerceAtLeast(1f)

    override fun onDraw(c: Canvas) {
        super.onDraw(c)

        val w = squareWidth()
        val h = height.toFloat().coerceAtLeast(1f)

        val hueColor = Color.HSVToColor(
            floatArrayOf(hsv[0], 1f, 1f)
        )

        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            0f, 0f, w, 0f,
            Color.WHITE, hueColor,
            Shader.TileMode.CLAMP
        )

        c.drawRect(0f, 0f, w, h, p)

        p.shader = LinearGradient(
            0f, 0f, 0f, h,
            Color.TRANSPARENT, Color.BLACK,
            Shader.TileMode.CLAMP
        )

        c.drawRect(0f, 0f, w, h, p)

        p.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                Color.RED,
                Color.YELLOW,
                Color.GREEN,
                Color.CYAN,
                Color.BLUE,
                Color.MAGENTA,
                Color.RED
            ),
            null,
            Shader.TileMode.CLAMP
        )

        c.drawRect(
            w + gap, 0f,
            width.toFloat(), h, p
        )

        p.shader = null
        p.style = Paint.Style.STROKE

        val x = (hsv[1] * w).coerceIn(0f, w)
        val y = ((1f - hsv[2]) * h).coerceIn(0f, h)

        p.color = Color.BLACK
        p.strokeWidth = 4f * density
        c.drawCircle(x, y, 6f * density, p)

        p.color = Color.WHITE
        p.strokeWidth = 2f * density
        c.drawCircle(x, y, 6f * density, p)

        val hy = (hsv[0] / 360f * h)
            .coerceIn(3f * density, h - 3f * density)

        c.drawRect(
            w + gap,
            hy - 3f * density,
            width.toFloat(),
            hy + 3f * density,
            p
        )

        p.style = Paint.Style.FILL
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {

        val w = squareWidth()
        val h = height.toFloat().coerceAtLeast(1f)

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = if (e.x > w + gap / 2) 2 else 1
                parent?.requestDisallowInterceptTouchEvent(true)
            }

            MotionEvent.ACTION_CANCEL -> {
                mode = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }

        if (mode == 1) {
            hsv[1] = (e.x / w).coerceIn(0f, 1f)
            hsv[2] = (1f - e.y / h).coerceIn(0f, 1f)
        } else if (mode == 2) {
            hsv[0] = (e.y / h * 360f)
                .coerceIn(0f, 359.99f)
        }

        onColorChanged?.invoke(Color.HSVToColor(hsv))
        invalidate()

        if (e.actionMasked == MotionEvent.ACTION_UP) {
            mode = 0
            parent?.requestDisallowInterceptTouchEvent(false)
            performClick()
        }

        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}

class RulerCanvasView(ctx: Context) : View(ctx) {

    companion object {
        val palette = linkedMapOf(
            "Rouge" to 0xFFFF1744.toInt(),
            "Cyan" to 0xFF00E5FF.toInt(),
            "Vert" to 0xFF00E676.toInt(),
            "Jaune" to 0xFFFFEA00.toInt(),
            "Magenta" to 0xFFFF00E5.toInt(),
            "Orange" to 0xFFFF6D00.toInt(),
            "Bleu" to 0xFF2979FF.toInt(),
            "Violet" to 0xFFD500F9.toInt(),
            "Rose" to 0xFFFF4081.toInt(),
            "Turquoise" to 0xFF1DE9B6.toInt(),
            "Citron" to 0xFFC6FF00.toInt(),
            "Corail" to 0xFFFF5252.toInt(),
            "Blanc" to Color.WHITE,
            "Noir" to Color.BLACK
        )
    }

    val lines = mutableListOf<RulerLine>()
    val points = mutableListOf<RulerPoint>()
    val halos = mutableListOf<SpotHalo>()

    private val crossings =
        mutableMapOf<CrossingKey, CrossingState>()

    var selected: Any? = null

    var baseW = 1080
    var baseH = 2400
    var intensity = 20
    var feather = 65
    var dim = 40
    var spotlight = false
    var radius = 150f
    var controls = true

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 23f
        isFakeBoldText = true
    }

    private val haloOutline =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFF4040.toInt()
            style = Paint.Style.STROKE
            strokeWidth =
                1.2f * resources.displayMetrics.density
        }

    private val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(
            PorterDuff.Mode.DST_OUT
        )
    }

    private val positions = FloatArray(65) {
        it / 64f
    }

    private var padX = 0f
    private var padY = 0f

    private var mode = ""
    private var startX = 0f
    private var startY = 0f
    private var ix = 0f
    private var iy = 0f

    private var active: CrossingState? = null

    private var lastTime = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false

    override fun onSizeChanged(
        w: Int, h: Int, ow: Int, oh: Int
    ) {
        super.onSizeChanged(w, h, ow, oh)

        if (ow == 0) {
            padX = w * .5f
            padY = h * .72f
        }
    }

    private fun dist(
        x: Float, y: Float,
        a: Float, b: Float
    ) = hypot(x - a, y - b)

    private fun xcoord(x: Float) =
        (x * baseW / width.coerceAtLeast(1)).toInt()

    private fun ycoord(y: Float) =
        (y * baseH / height.coerceAtLeast(1)).toInt()

    private fun state(
        v: RulerLine,
        h: RulerLine
    ) = crossings.getOrPut(
        CrossingKey(v.id, h.id)
    ) {
        CrossingState(v.id == 2 && h.id == 1)
    }

    private fun pairs() =
        lines.filter { !it.horizontal }.flatMap { v ->
            lines.filter { it.horizontal }.map { h ->
                v to h
            }
        }

    private fun badge(
        x: Float,
        y: Float,
        s: String,
        dx: Float = 14f,
        dy: Float = -46f
    ): RectF {
        val w = text.measureText(s) + 20f

        val a = (x + dx).coerceIn(
            0f, (width - w).coerceAtLeast(0f)
        )

        val b = (y + dy).coerceIn(
            0f, (height - 36f).coerceAtLeast(0f)
        )

        return RectF(a, b, a + w, b + 36f)
    }

    private fun caption(
        v: RulerLine,
        h: RulerLine
    ) = "X:${xcoord(v.pos)} Y:${ycoord(h.pos)}"

    private fun circle(
        c: Canvas,
        x: Float,
        y: Float,
        r: Float,
        color: Int
    ) {
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = color
        c.drawCircle(x, y, r, p)
    }

    private fun fade(t: Float): Float {
        val start = 1f - feather / 100f

        val u = (
            (t - start) / (1f - start)
        ).coerceIn(0f, 1f)

        return 1f - u * u * (3f - 2f * u)
    }

    private fun gradient(
        h: SpotHalo,
        color: Int,
        alpha: Int
    ): RadialGradient {

        val colors = IntArray(positions.size) { i ->
            Color.argb(
                (alpha * fade(positions[i]))
                    .roundToInt()
                    .coerceIn(0, 255),
                Color.red(color),
                Color.green(color),
                Color.blue(color)
            )
        }

        return RadialGradient(
            h.x,
            h.y,
            h.radius.coerceAtLeast(1f),
            colors,
            positions,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)

        p.style = Paint.Style.FILL
        p.shader = null

        if (spotlight && halos.isNotEmpty()) {

            val layer = c.saveLayer(
                0f, 0f,
                width.toFloat(),
                height.toFloat(),
                null
            )

            p.color = Color.argb(
                dim * 255 / 100,
                0, 0, 0
            )

            c.drawRect(
                0f, 0f,
                width.toFloat(),
                height.toFloat(),
                p
            )

            for (h in halos) {
                cut.shader = gradient(
                    h, Color.BLACK, 255
                )

                c.drawCircle(
                    h.x, h.y, h.radius, cut
                )
            }

            cut.shader = null
            c.restoreToCount(layer)
        }

        for (h in halos) {

            if (
                intensity > 0 &&
                !(spotlight && h.color == Color.BLACK)
            ) {
                p.color = Color.WHITE
                p.shader = gradient(
                    h,
                    h.color,
                    intensity * 255 / 100
                )

                c.drawCircle(
                    h.x, h.y, h.radius, p
                )

                p.shader = null
            }

            if (controls) {

                haloOutline.color =
                    if (selected === h)
                        0xEEFF4040.toInt()
                    else 0x88FF4040.toInt()

                c.drawCircle(
                    h.x, h.y, h.radius, haloOutline
                )

                if (selected === h) {
                    circle(
                        c,
                        h.x + h.radius * .78f,
                        h.y,
                        11f,
                        0xDD000000.toInt()
                    )

                    circle(
                        c,
                        h.x + h.radius * .78f,
                        h.y,
                        7f,
                        Color.WHITE
                    )
                }
            }
        }

        for (l in lines) {
            p.shader = null
            p.color = l.color
            p.strokeWidth = 1f
            p.isAntiAlias = false

            if (l.horizontal) {
                c.drawLine(
                    0f, l.pos,
                    width.toFloat(), l.pos, p
                )
            } else {
                c.drawLine(
                    l.pos, 0f,
                    l.pos, height.toFloat(), p
                )
            }

            p.isAntiAlias = true
        }

        for ((v, h) in pairs()) {
            val s = state(v, h)

            if (!s.visible) continue

            val label = caption(v, h)

            val r = badge(
                v.pos, h.pos,
                label, s.dx, s.dy
            )

            p.color = 0xAAFFFFFF.toInt()
            p.strokeWidth = 1f

            c.drawLine(
                v.pos, h.pos,
                v.pos.coerceIn(r.left, r.right),
                h.pos.coerceIn(r.top, r.bottom),
                p
            )

            drawBadge(
                c, r, label, v.color, h.color
            )
        }

        for (pt in points) {

            circle(
                c, pt.x, pt.y,
                10f, Color.BLACK
            )

            circle(
                c, pt.x, pt.y,
                7f, Color.WHITE
            )

            if (pt.visible) {
                val s =
                    "X:${xcoord(pt.x)} Y:${ycoord(pt.y)}"

                drawBadge(
                    c,
                    badge(pt.x, pt.y, s),
                    s,
                    Color.WHITE,
                    Color.WHITE
                )
            }
        }

        if (
            controls &&
            (selected is RulerLine ||
                selected is RulerPoint)
        ) {
            padX = padX.coerceIn(
                110f,
                (width - 110f).coerceAtLeast(110f)
            )

            padY = padY.coerceIn(
                110f,
                (height - 110f).coerceAtLeast(110f)
            )

            arrow(c, padX, padY, "✥", 24f)

            for ((dx, dy) in directions()) {

                val symbol =
                    if (dx < 0) "◀"
                    else if (dx > 0) "▶"
                    else if (dy < 0) "▲"
                    else "▼"

                arrow(
                    c,
                    padX + dx * 72,
                    padY + dy * 72,
                    symbol,
                    35f
                )
            }
        }
    }

    private fun drawBadge(
        c: Canvas,
        r: RectF,
        s: String,
        a: Int,
        b: Int
    ) {
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = 0xED0F172A.toInt()

        c.drawRoundRect(r, 10f, 10f, p)

        val split = s.indexOf(" Y:") + 1
        val first = s.substring(0, split)

        text.color = a

        c.drawText(
            first,
            r.left + 10,
            r.top + 25,
            text
        )

        text.color = b

        c.drawText(
            s.substring(split),
            r.left + 10 + text.measureText(first),
            r.top + 25,
            text
        )
    }

    private fun arrow(
        c: Canvas,
        x: Float,
        y: Float,
        s: String,
        r: Float
    ) {
        circle(
            c, x, y, r,
            0xE61E293B.toInt()
        )

        text.color = Color.WHITE

        c.drawText(
            s,
            x - text.measureText(s) / 2,
            y + 8,
            text
        )
    }

    private fun directions(): List<Pair<Float, Float>> {
        val l = selected as? RulerLine

        return if (l == null) {
            listOf(
                -1f to 0f,
                1f to 0f,
                0f to -1f,
                0f to 1f
            )
        } else if (l.horizontal) {
            listOf(0f to -1f, 0f to 1f)
        } else {
            listOf(-1f to 0f, 1f to 0f)
        }
    }

    fun removeSelected() {

        when (val s = selected) {

            is RulerLine -> {
                lines.remove(s)
                crossings.keys.removeAll {
                    it.v == s.id || it.h == s.id
                }
            }

            is RulerPoint -> points.remove(s)

            is SpotHalo -> halos.remove(s)

            else -> {
                if (points.isNotEmpty()) {
                    points.removeAt(points.lastIndex)
                } else if (halos.isNotEmpty()) {
                    halos.removeAt(halos.lastIndex)
                } else if (lines.isNotEmpty()) {
                    val l = lines.removeAt(lines.lastIndex)

                    crossings.keys.removeAll {
                        it.v == l.id || it.h == l.id
                    }
                }
            }
        }

        selected = null
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {

        val x = e.x
        val y = e.y

        when (e.actionMasked) {

            MotionEvent.ACTION_DOWN -> {

                startX = x
                startY = y
                moved = false
                mode = ""
                active = null

                val now = SystemClock.uptimeMillis()

                val double =
                    now - lastTime < 320 &&
                    dist(x, y, lastX, lastY) < 50f

                lastTime = 0

                if (
                    controls &&
                    (selected is RulerLine ||
                        selected is RulerPoint)
                ) {

                    if (dist(x, y, padX, padY) < 40) {
                        mode = "pad"
                        ix = padX
                        iy = padY
                        return true
                    }

                    for ((dx, dy) in directions()) {

                        if (
                            dist(
                                x, y,
                                padX + dx * 72,
                                padY + dy * 72
                            ) < 40
                        ) {

                            when (val s = selected) {

                                is RulerLine -> {
                                    s.pos = (
                                        s.pos +
                                        if (s.horizontal) dy
                                        else dx
                                    ).coerceIn(
                                        0f,
                                        if (s.horizontal)
                                            height - 1f
                                        else width - 1f
                                    )
                                }

                                is RulerPoint -> {
                                    s.x = (s.x + dx)
                                        .coerceIn(
                                            0f, width - 1f
                                        )

                                    s.y = (s.y + dy)
                                        .coerceIn(
                                            0f, height - 1f
                                        )
                                }
                            }

                            mode = "arrow"
                            invalidate()
                            return true
                        }
                    }
                }

                for (pt in points.asReversed()) {

                    if (dist(x, y, pt.x, pt.y) < 40) {

                        selected = pt

                        if (double) {
                            pt.visible = !pt.visible
                            mode = "toggle"
                        } else {
                            mode = "point"
                            ix = pt.x
                            iy = pt.y
                        }

                        invalidate()
                        return true
                    }
                }

                if (double) {

                    for ((v, h) in pairs()) {

                        val s = state(v, h)

                        if (
                            (
                                s.visible &&
                                badge(
                                    v.pos,
                                    h.pos,
                                    caption(v, h),
                                    s.dx,
                                    s.dy
                                ).contains(x, y)
                            ) ||
                            dist(
                                x, y, v.pos, h.pos
                            ) < 55
                        ) {
                            s.visible = !s.visible
                            mode = "toggle"
                            invalidate()
                            return true
                        }
                    }

                    for (h in halos.asReversed()) {

                        if (
                            dist(x, y, h.x, h.y) <
                            h.radius * .85f
                        ) {
                            val cs = palette.values.toList()

                            h.color = cs[
                                (cs.indexOf(h.color) + 1) %
                                    cs.size
                            ]

                            selected = h
                            mode = "toggle"
                            invalidate()
                            return true
                        }
                    }
                }

                for ((v, h) in pairs()) {

                    val s = state(v, h)

                    if (
                        s.visible &&
                        badge(
                            v.pos,
                            h.pos,
                            caption(v, h),
                            s.dx,
                            s.dy
                        ).contains(x, y)
                    ) {
                        active = s
                        mode = "badge"
                        ix = s.dx
                        iy = s.dy
                        return true
                    }
                }

                val selectedHalo = selected as? SpotHalo

                if (
                    selectedHalo != null &&
                    dist(
                        x, y,
                        selectedHalo.x +
                            selectedHalo.radius * .78f,
                        selectedHalo.y
                    ) < 40
                ) {
                    mode = "resize"
                    return true
                }

                for (h in halos.asReversed()) {

                    if (
                        dist(x, y, h.x, h.y) <
                        min(35f, h.radius * .4f)
                    ) {
                        selected = h
                        mode = "halo"
                        ix = h.x
                        iy = h.y
                        invalidate()
                        return true
                    }
                }

                val l = lines.minByOrNull {
                    if (it.horizontal)
                        abs(it.pos - y)
                    else abs(it.pos - x)
                }

                if (
                    l != null &&
                    (
                        if (l.horizontal)
                            abs(l.pos - y)
                        else abs(l.pos - x)
                    ) < 50
                ) {
                    selected = l
                    mode = "line"
                    ix = l.pos
                    invalidate()
                    return true
                }

                for (h in halos.asReversed()) {

                    if (
                        dist(x, y, h.x, h.y) <
                        h.radius * .85f
                    ) {
                        selected = h
                        mode = "halo"
                        ix = h.x
                        iy = h.y
                        invalidate()
                        return true
                    }
                }

                selected = null
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {

                val dx = x - startX
                val dy = y - startY

                if (hypot(dx, dy) > 8) moved = true

                if (!moved) return true

                when (mode) {

                    "pad" -> {
                        padX = ix + dx
                        padY = iy + dy
                    }

                    "point" -> {
                        (selected as? RulerPoint)?.let {
                            it.x = (ix + dx)
                                .coerceIn(0f, width - 1f)

                            it.y = (iy + dy)
                                .coerceIn(0f, height - 1f)
                        }
                    }

                    "line" -> {
                        (selected as? RulerLine)?.let {
                            it.pos = (
                                ix +
                                if (it.horizontal) dy
                                else dx
                            ).coerceIn(
                                0f,
                                if (it.horizontal)
                                    height - 1f
                                else width - 1f
                            )
                        }
                    }

                    "halo" -> {
                        (selected as? SpotHalo)?.let {
                            it.x = (ix + dx)
                                .coerceIn(0f, width - 1f)

                            it.y = (iy + dy)
                                .coerceIn(0f, height - 1f)
                        }
                    }

                    "resize" -> {
                        (selected as? SpotHalo)?.let {
                            it.radius = (
                                dist(x, y, it.x, it.y) /
                                    .78f
                            ).coerceIn(50f, 650f)
                        }
                    }

                    "badge" -> {
                        active?.let {
                            it.dx = ix + dx
                            it.dy = iy + dy
                        }
                    }
                }

                invalidate()
                return true
            }

            MotionEvent.ACTION_UP -> {

                if (
                    !moved &&
                    mode != "arrow" &&
                    mode != "toggle"
                ) {
                    lastTime = SystemClock.uptimeMillis()
                    lastX = x
                    lastY = y
                }

                mode = ""
                active = null
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                mode = ""
                active = null
                lastTime = 0
                return true
            }
        }

        return true
    }
}
