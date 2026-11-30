package com.pixel.ruler

import android.app.*
import android.content.*
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.util.DisplayMetrics
import android.view.*
import android.widget.*
import kotlin.math.*

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            startActivityForResult(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")), 1001)
        } else launch()
    }
    private fun launch() {
        startService(Intent(this, OverlayService::class.java))
        finish()
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1001) {
            if (Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this)) launch() else finish()
        }
    }
}

class RulerLine(val id: Int, val horizontal: Boolean, var pos: Float, var color: Int)
class RulerPoint(var x: Float, var y: Float, var visible: Boolean = true)
class SpotHalo(var x: Float, var y: Float, var radius: Float, var color: Int)
data class CrossingKey(val v: Int, val h: Int)
class CrossingState(var visible: Boolean, var dx: Float = 14f, var dy: Float = -46f)

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var ruler: RulerCanvasView
    private lateinit var cp: WindowManager.LayoutParams
    private lateinit var pp: WindowManager.LayoutParams
    private lateinit var panel: LinearLayout
    private lateinit var buttons: LinearLayout
    private var settingsPanel: View? = null
    private var right = true
    private var through = false
    private var nextId = 1
    private var sw = 1080
    private var sh = 2400
    private val prefs by lazy { getSharedPreferences("PixelRulerPrefs", MODE_PRIVATE) }
    private fun type() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
    private fun bg(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = 20f }
    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(m)
        sw = m.widthPixels; sh = m.heightPixels
        ruler = RulerCanvasView(this).apply {
            baseW = prefs.getInt("base_w", sw).coerceAtLeast(1)
            baseH = prefs.getInt("base_h", sh).coerceAtLeast(1)
            intensity = prefs.getInt("halo_intensity_v2", 20).coerceIn(0,100)
            feather = prefs.getInt("halo_feather_v2",65).coerceIn(10,100)
            dim = prefs.getInt("spotlight_intensity_v2",40).coerceIn(0,100)
            spotlight = prefs.getBoolean("spotlight_enabled",false)
            radius = prefs.getFloat("halo_radius",150f).coerceIn(50f,650f)
        }
        cp = WindowManager.LayoutParams(sw, sh, type(), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(ruler,cp)
        addLine(true,sh*.45f); addLine(false,sw*.42f)
        ruler.selected = ruler.lines.first()
        val density = resources.displayMetrics.density
        fun dp(n: Int) = (n * density).roundToInt()
        panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = bg(0xE6111827.toInt()); setPadding(12,12,12,12) }
        val handle = TextView(this).apply {
            text = "⠿ Pixel Ruler"; textSize = 11f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setPadding(0, dp(8), 0, dp(8))
        }
        panel.addView(handle, LinearLayout.LayoutParams(235, -2))
        val collapse = Button(this).apply {
            text = "Masquer ▸"; isAllCaps = false; textSize = 11f
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            setPadding(0,0,0,0); gravity = Gravity.CENTER; stateListAnimator = null
            setTextColor(Color.WHITE); background = bg(0xFF334155.toInt())
        }
        panel.addView(collapse, LinearLayout.LayoutParams(235,72))
        buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        panel.addView(buttons)
        var collapsed = false
        collapse.setOnClickListener {
            collapsed = !collapsed
            buttons.visibility = if (collapsed) View.GONE else View.VISIBLE
            handle.visibility = if (collapsed) View.GONE else View.VISIBLE
            panel.setPadding(if (collapsed) 0 else 12, if (collapsed) 0 else 12, if (collapsed) 0 else 12, if (collapsed) 0 else 12)
            panel.background = bg(if (collapsed) Color.TRANSPARENT else 0xE6111827.toInt())
            collapse.text = if (collapsed) "◂" else "Masquer ▸"
            collapse.textSize = if (collapsed) 20f else 11f
            collapse.alpha = if (collapsed) .45f else 1f
            collapse.background = bg(if (collapsed) 0xFF111827.toInt() else 0xFF334155.toInt())
            collapse.layoutParams = LinearLayout.LayoutParams(if (collapsed) dp(32) else 235, if (collapsed) dp(32) else 72)
            panel.post { clampMainPanel(); saveMainPanel() }
        }
        fun drag(view: View, mini: Boolean) {
            var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
            val slop = ViewConfiguration.get(this).scaledTouchSlop
            view.setOnTouchListener { v, e ->
                if (mini && !collapsed) false else when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { sx=e.rawX; sy=e.rawY; ox=pp.x; oy=pp.y; moved=false; true }
                    MotionEvent.ACTION_MOVE -> {
                        val dx=e.rawX-sx; val dy=e.rawY-sy
                        if (hypot(dx,dy)>slop) moved=true
                        if (moved) { pp.x=(ox+dx).toInt(); pp.y=(oy+dy).toInt(); clampMainPanel() }
                        true
                    }
                    MotionEvent.ACTION_UP -> { if (moved) saveMainPanel() else if (mini) v.performClick(); true }
                    MotionEvent.ACTION_CANCEL -> { saveMainPanel(); true }
                    else -> true
                }
            }
        }
        drag(handle, false)
        drag(collapse, true)
        fun button(label: String, action: (Button)->Unit): Button {
            val b = Button(this).apply { text = label; textSize = 12f; isAllCaps = false; setTextColor(Color.WHITE); background = bg(0x55475569); setPadding(4,0,4,0); setOnClickListener { action(this) } }
            buttons.addView(b, LinearLayout.LayoutParams(235,76).apply { setMargins(0,4,0,4) })
            return b
        }
        button("Off") { stopSelf() }
        button("Tactile: OFF") { b ->
            through = !through
            cp.flags = if(through) cp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else cp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            cp.alpha = if(through && Build.VERSION.SDK_INT >= 31) .79f else 1f
            ruler.controls = !through
            b.text = if(through) "Tactile: ON" else "Tactile: OFF"
            wm.updateViewLayout(ruler,cp); ruler.invalidate()
        }
        button("+ H") { addLine(true,(sh*.35f+ruler.lines.size*40).coerceAtMost(sh-20f)) }
        button("+ V") { addLine(false,(sw*.35f+ruler.lines.size*40).coerceAtMost(sw-20f)) }
        button("+ Halo") {
            val o = ruler.halos.size*35f
            val h = SpotHalo((sw*.5f+o).coerceAtMost(sw-20f),(sh*.5f+o).coerceAtMost(sh-20f),ruler.radius,prefs.getInt("color_halo_live",Color.BLACK))
            ruler.halos.add(h); ruler.selected=h; ruler.invalidate()
        }
        button("+ Point") {
            val o = ruler.points.size*30f
            val p = RulerPoint((sw*.5f+o).coerceAtMost(sw-10f),(sh*.5f+o).coerceAtMost(sh-10f))
            ruler.points.add(p); ruler.selected=p; ruler.invalidate()
        }
        val spot = button(if(ruler.spotlight) "Spotlight: ON" else "Spotlight: OFF") { b ->
            ruler.spotlight = !ruler.spotlight; b.text = if(ruler.spotlight) "Spotlight: ON" else "Spotlight: OFF"; save(); ruler.invalidate()
        }
        button("-") { ruler.removeSelected() }
        button("Other side") { pp.x = if (pp.x > sw / 2) 0 else (sw-panel.width).coerceAtLeast(0); clampMainPanel(); saveMainPanel() }
        button("Paramètres") { settings { spot.text = if(ruler.spotlight) "Spotlight: ON" else "Spotlight: OFF" } }
        pp = WindowManager.LayoutParams(-2,-2,type(),WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.LEFT; x = prefs.getInt("panel_x", sw-259); y = prefs.getInt("panel_y", sh/4) }
        wm.addView(panel,pp)
        panel.post { clampMainPanel() }
    }
    private fun clampMainPanel() {
        if (!panel.isAttachedToWindow) return
        val frame = Rect()
        panel.getWindowVisibleDisplayFrame(frame)
        val availableW = if (frame.width() > 0) frame.width() else sw
        val availableH = if (frame.height() > 0) frame.height() else sh
        pp.x = pp.x.coerceIn(0, (availableW-panel.width).coerceAtLeast(0))
        pp.y = pp.y.coerceIn(0, (availableH-panel.height).coerceAtLeast(0))
        wm.updateViewLayout(panel, pp)
    }
    private fun saveMainPanel() {
        prefs.edit().putInt("panel_x",pp.x).putInt("panel_y",pp.y).apply()
    }
    private fun addLine(h: Boolean,p: Float) {
        val l = RulerLine(nextId++,h,p,prefs.getInt(if(h) "color_h" else "color_v",if(h) 0xFFFF1744.toInt() else 0xFF00E5FF.toInt()))
        ruler.lines.add(l); ruler.selected=l; ruler.invalidate()
    }
    private fun save() {
        prefs.edit().putInt("base_w",ruler.baseW).putInt("base_h",ruler.baseH).putInt("halo_intensity_v2",ruler.intensity).putInt("halo_feather_v2",ruler.feather).putInt("spotlight_intensity_v2",ruler.dim).putBoolean("spotlight_enabled",ruler.spotlight).putFloat("halo_radius",ruler.radius).apply()
    }
    private fun settings(done: ()->Unit) {
        settingsPanel?.let { wm.removeView(it); settingsPanel=null; return }
        val ctx = ContextThemeWrapper(this, android.R.style.Theme_Material)
        val density=resources.displayMetrics.density
        fun dp(n:Int)=(n*density).toInt()
        val root=LinearLayout(ctx).apply { orientation=LinearLayout.VERTICAL; background=bg(0xE6222222.toInt()); setPadding(dp(8),dp(4),dp(8),dp(8)) }
        val lp=WindowManager.LayoutParams(minOf(dp(240),sw),-2,type(),WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,PixelFormat.TRANSLUCENT).apply { gravity=Gravity.TOP or Gravity.LEFT; x=0; y=dp(35) }
        val header=LinearLayout(ctx).apply { orientation=LinearLayout.HORIZONTAL }
        root.addView(header)
        val handle=TextView(ctx).apply { text="Réglages  ↕"; setTextColor(Color.WHITE); setPadding(dp(8),dp(12),0,dp(12)) }
        header.addView(handle,LinearLayout.LayoutParams(0,-2,1f))
        var sx=0f; var sy=0f; var ox=0; var oy=0
        handle.setOnTouchListener { _,e -> when(e.actionMasked){
            MotionEvent.ACTION_DOWN -> {sx=e.rawX;sy=e.rawY;ox=lp.x;oy=lp.y;true}
            MotionEvent.ACTION_MOVE -> {lp.x=(ox+e.rawX-sx).toInt().coerceIn(0,(sw-root.width).coerceAtLeast(0));lp.y=(oy+e.rawY-sy).toInt().coerceIn(0,(sh-root.height).coerceAtLeast(0));wm.updateViewLayout(root,lp);true}
            else -> true
        } }
        header.addView(Button(ctx).apply { text="×"; setOnClickListener { settingsPanel=null;wm.removeView(root) } },LinearLayout.LayoutParams(dp(48),dp(44)))
        val scroll=ScrollView(ctx); root.addView(scroll,LinearLayout.LayoutParams(-1,minOf(dp(400),sh/2)))
        val box=LinearLayout(ctx).apply { orientation=LinearLayout.VERTICAL };scroll.addView(box)
        fun label(s:String)=TextView(ctx).apply { text=s;setTextColor(Color.WHITE);textSize=12f;box.addView(this) }
        fun update(){save();ruler.invalidate();done()}
        fun slider(s:String,n:Int,min:Int,max:Int,suffix:String="%",change:(Int)->Unit){
            val l=label("$s : $n$suffix")
            box.addView(SeekBar(ctx).apply { this.max=max-min;progress=(n-min).coerceIn(0,this.max);setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(b:SeekBar?,p:Int,user:Boolean){val v=p+min;l.text="$s : $v$suffix";change(v);update()}
                override fun onStartTrackingTouch(b:SeekBar?){}
                override fun onStopTrackingTouch(b:SeekBar?){}
            }) })
        }
        fun colors(title:String,key:String,default:Int,change:(Int)->Unit){
            label(title)
            val b=Button(ctx)
            fun hex(c:Int)=String.format(java.util.Locale.US,"#%06X",c and 0xFFFFFF)
            fun applyColor(c:Int){
                prefs.edit().putInt(key,c).apply(); change(c); update()
                b.text=hex(c); b.background=bg(c)
                b.setTextColor(if(Color.red(c)*.299+Color.green(c)*.587+Color.blue(c)*.114>145) Color.BLACK else Color.WHITE)
            }
            val current=prefs.getInt(key,default); b.text=hex(current); b.background=bg(current); b.setTextColor(if(Color.red(current)*.299+Color.green(current)*.587+Color.blue(current)*.114>145) Color.BLACK else Color.WHITE); box.addView(b)
            b.setOnClickListener {
                val initial=prefs.getInt(key,default)
                val content=LinearLayout(ctx).apply {orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(8),dp(12),dp(8))}
                val picker=RulerColorPicker(ctx,initial)
                content.addView(picker,LinearLayout.LayoutParams(-1,dp(180)))
                val field=EditText(ctx).apply {setSingleLine(true);setText(hex(initial));hint="#RRGGBB"}
                content.addView(field)
                var syncing=false
                picker.changed={c->syncing=true;field.setText(hex(c));syncing=false;applyColor(c)}
                field.addTextChangedListener(object:android.text.TextWatcher{
                    override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
                    override fun afterTextChanged(s:android.text.Editable?){}
                    override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                        if(!syncing){val value=s.toString().trim().removePrefix("#");if(value.matches(Regex("[0-9a-fA-F]{6}"))){val c=Color.parseColor("#$value");picker.setColor(c);applyColor(c)}}
                    }
                })
                RulerCanvasView.palette.values.toList().chunked(7).forEach { colors ->
                    val row=LinearLayout(ctx);content.addView(row)
                    colors.forEach { c -> val swatch=View(ctx).apply {background=bg(c);setOnClickListener{picker.setColor(c);picker.changed?.invoke(c)}};row.addView(swatch,LinearLayout.LayoutParams(0,dp(28),1f).apply{setMargins(dp(2),dp(2),dp(2),dp(2))}) }
                }
                val d=AlertDialog.Builder(ctx).setTitle(title).setView(content).setPositiveButton("OK",null).setNegativeButton("Annuler"){_,_->applyColor(initial)}.create()
                d.setOnCancelListener{applyColor(initial)};d.window?.setType(type());d.show()
            }
        }
        colors("Couleur halo","color_halo_live",Color.BLACK){c->ruler.halos.forEach{it.color=c}}
        slider("Intensité",ruler.intensity,0,100){ruler.intensity=it}
        slider("Fondu",ruler.feather,10,100){ruler.feather=it}
        slider("Rayon",ruler.radius.toInt(),50,650," px"){ruler.radius=it.toFloat();val selected=ruler.selected as? SpotHalo;if(selected!=null)selected.radius=ruler.radius else ruler.halos.forEach{h->h.radius=ruler.radius}}
        box.addView(Switch(ctx).apply {text="Spotlight";isChecked=ruler.spotlight;setOnCheckedChangeListener{_,v->ruler.spotlight=v;update()}})
        slider("Assombrissement",ruler.dim,0,100){ruler.dim=it}
        colors("Couleur H","color_h",0xFFFF1744.toInt()){c->ruler.lines.filter{it.horizontal}.forEach{it.color=c}}
        colors("Couleur V","color_v",0xFF00E5FF.toInt()){c->ruler.lines.filter{!it.horizontal}.forEach{it.color=c}}
        fun reference(title:String,current:Int,change:(Int)->Unit){
            label(title);box.addView(Button(ctx).apply {text=current.toString();setOnClickListener {
                val field=EditText(ctx).apply {inputType=InputType.TYPE_CLASS_NUMBER};field.setText(this.text.toString())
                val d=AlertDialog.Builder(ctx).setTitle(title).setView(field).setPositiveButton("OK"){_,_->field.text.toString().toIntOrNull()?.takeIf{it>0}?.let{v->change(v);this.text=v.toString();update()}}.setNegativeButton("Annuler",null).create()
                d.window?.setType(type());d.show()
            }})
        }
        reference("Largeur de référence",ruler.baseW){ruler.baseW=it}
        reference("Hauteur de référence",ruler.baseH){ruler.baseH=it}
        wm.addView(root,lp);settingsPanel=root
    }

    override fun onDestroy(){settingsPanel?.let{runCatching{wm.removeViewImmediate(it)}};if(::ruler.isInitialized)runCatching{wm.removeViewImmediate(ruler)};if(::panel.isInitialized)runCatching{wm.removeViewImmediate(panel)};super.onDestroy()}
}

class RulerCanvasView(ctx:Context):View(ctx){
    companion object { val palette=linkedMapOf("Rouge" to 0xFFFF1744.toInt(),"Cyan" to 0xFF00E5FF.toInt(),"Vert" to 0xFF00E676.toInt(),"Jaune" to 0xFFFFEA00.toInt(),"Magenta" to 0xFFFF00E5.toInt(),"Orange" to 0xFFFF6D00.toInt(),"Bleu" to 0xFF2979FF.toInt(),"Violet" to 0xFFD500F9.toInt(),"Rose" to 0xFFFF4081.toInt(),"Turquoise" to 0xFF1DE9B6.toInt(),"Citron" to 0xFFC6FF00.toInt(),"Corail" to 0xFFFF5252.toInt(),"Blanc" to Color.WHITE,"Noir" to Color.BLACK) }
    val lines=mutableListOf<RulerLine>(); val points=mutableListOf<RulerPoint>(); val halos=mutableListOf<SpotHalo>()
    private val crossings=mutableMapOf<CrossingKey,CrossingState>()
    var selected:Any?=null
    var baseW=1080;var baseH=2400;var intensity=20;var feather=65;var dim=40;var spotlight=false;var radius=150f;var controls=true
    private val p=Paint(Paint.ANTI_ALIAS_FLAG);private val text=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=23f;isFakeBoldText=true}
    private val haloOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.RED
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private val cut=Paint(Paint.ANTI_ALIAS_FLAG).apply{xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_OUT)}
    private val positions=FloatArray(65){it/64f}
    private var padX=0f;private var padY=0f
    private var mode="";private var startX=0f;private var startY=0f;private var ix=0f;private var iy=0f;private var active:CrossingState?=null
    private var lastTime=0L;private var lastX=0f;private var lastY=0f;private var moved=false
    override fun onSizeChanged(w:Int,h:Int,ow:Int,oh:Int){super.onSizeChanged(w,h,ow,oh);if(ow==0){padX=w*.5f;padY=h*.72f}}
    private fun dist(x:Float,y:Float,a:Float,b:Float)=hypot(x-a,y-b)
    private fun xcoord(x:Float)=(x*baseW/width.coerceAtLeast(1)).toInt()
    private fun ycoord(y:Float)=(y*baseH/height.coerceAtLeast(1)).toInt()
    private fun state(v:RulerLine,h:RulerLine)=crossings.getOrPut(CrossingKey(v.id,h.id)){CrossingState(v.id==2&&h.id==1)}
    private fun pairs()=lines.filter{!it.horizontal}.flatMap{v->lines.filter{it.horizontal}.map{h->v to h}}
    private fun badge(x:Float,y:Float,s:String,dx:Float=14f,dy:Float=-46f):RectF{val w=text.measureText(s)+20f;val a=(x+dx).coerceIn(0f,(width-w).coerceAtLeast(0f));val b=(y+dy).coerceIn(0f,(height-36f).coerceAtLeast(0f));return RectF(a,b,a+w,b+36f)}
    private fun caption(v:RulerLine,h:RulerLine)="X:${xcoord(v.pos)} Y:${ycoord(h.pos)}"
    private fun circle(c:Canvas,x:Float,y:Float,r:Float,color:Int){p.shader=null;p.style=Paint.Style.FILL;p.color=color;c.drawCircle(x,y,r,p)}
    private fun fade(t:Float):Float{val start=1f-feather/100f;val u=((t-start)/(1f-start)).coerceIn(0f,1f);return 1f-u*u*(3f-2f*u)}
    private fun gradient(h:SpotHalo,color:Int,alpha:Int):RadialGradient{
        val colors=IntArray(positions.size){i->Color.argb((alpha*fade(positions[i])).roundToInt().coerceIn(0,255),Color.red(color),Color.green(color),Color.blue(color))}
        return RadialGradient(h.x,h.y,h.radius.coerceAtLeast(1f),colors,positions,Shader.TileMode.CLAMP)
    }
    override fun onDraw(c:Canvas){super.onDraw(c)
        if(spotlight&&halos.isNotEmpty()){
            val layer=c.saveLayer(0f,0f,width.toFloat(),height.toFloat(),null)
            p.shader=null;p.color=Color.argb(dim*255/100,0,0,0);c.drawRect(0f,0f,width.toFloat(),height.toFloat(),p)
            for(h in halos){cut.shader=gradient(h,Color.BLACK,255);c.drawCircle(h.x,h.y,h.radius,cut)}
            cut.shader=null;c.restoreToCount(layer)
        }
        for(h in halos){if(intensity>0 && !(spotlight && h.color==Color.BLACK)){p.color=Color.WHITE;p.shader=gradient(h,h.color,intensity*255/100);c.drawCircle(h.x,h.y,h.radius,p);p.shader=null};if(controls&&selected===h)circle(c,h.x+h.radius*.78f,h.y,9f,0x99FFFFFF.toInt())}
        if (controls) {
            for (h in halos) {
                c.drawCircle(h.x, h.y, h.radius, haloOutline)
            }
        }
        for(l in lines){p.color=l.color;p.strokeWidth=1f;p.isAntiAlias=false;if(l.horizontal)c.drawLine(0f,l.pos,width.toFloat(),l.pos,p)else c.drawLine(l.pos,0f,l.pos,height.toFloat(),p);p.isAntiAlias=true}
        for((v,h) in pairs()){val s=state(v,h);if(!s.visible)continue;val label=caption(v,h);val r=badge(v.pos,h.pos,label,s.dx,s.dy);p.color=0x88FFFFFF.toInt();p.strokeWidth=1f;c.drawLine(v.pos,h.pos,v.pos.coerceIn(r.left,r.right),h.pos.coerceIn(r.top,r.bottom),p);drawBadge(c,r,label,v.color,h.color)}
        for(pt in points){circle(c,pt.x,pt.y,7f,Color.WHITE);if(pt.visible){val s="X:${xcoord(pt.x)} Y:${ycoord(pt.y)}";drawBadge(c,badge(pt.x,pt.y,s),s,Color.WHITE,Color.WHITE)}}
        if(controls&&(selected is RulerLine||selected is RulerPoint)){
            padX=padX.coerceIn(110f,(width-110f).coerceAtLeast(110f));padY=padY.coerceIn(110f,(height-110f).coerceAtLeast(110f))
            arrow(c,padX,padY,"✥",24f);for((dx,dy)in directions()){arrow(c,padX+dx*72,padY+dy*72,if(dx<0)"◀" else if(dx>0)"▶" else if(dy<0)"▲" else "▼",35f)}
        }
    }
    private fun drawBadge(c:Canvas,r:RectF,s:String,a:Int,b:Int){p.color=0xD90F172A.toInt();c.drawRoundRect(r,10f,10f,p);val split=s.indexOf(" Y:")+1;val first=s.substring(0,split);text.color=a;c.drawText(first,r.left+10,r.top+25,text);text.color=b;c.drawText(s.substring(split),r.left+10+text.measureText(first),r.top+25,text)}
    private fun arrow(c:Canvas,x:Float,y:Float,s:String,r:Float){circle(c,x,y,r,0xE61E293B.toInt());text.color=Color.WHITE;c.drawText(s,x-text.measureText(s)/2,y+8,text)}
    private fun directions():List<Pair<Float,Float>>{val l=selected as? RulerLine;return if(l==null)listOf(-1f to 0f,1f to 0f,0f to -1f,0f to 1f)else if(l.horizontal)listOf(0f to -1f,0f to 1f)else listOf(-1f to 0f,1f to 0f)}
    fun removeSelected(){when(val s=selected){is RulerLine->{lines.remove(s);crossings.keys.removeAll{it.v==s.id||it.h==s.id}};is RulerPoint->points.remove(s);is SpotHalo->halos.remove(s);else->{if(points.isNotEmpty())points.removeAt(points.lastIndex)else if(halos.isNotEmpty())halos.removeAt(halos.lastIndex)else if(lines.isNotEmpty()){val l=lines.removeAt(lines.lastIndex);crossings.keys.removeAll{it.v==l.id||it.h==l.id}}}};selected=null;invalidate()}
    override fun onTouchEvent(e:MotionEvent):Boolean{val x=e.x;val y=e.y
        when(e.actionMasked){
            MotionEvent.ACTION_DOWN->{startX=x;startY=y;moved=false;mode="";active=null
                val now=SystemClock.uptimeMillis();val double=now-lastTime<320&&dist(x,y,lastX,lastY)<50f;lastTime=0
                if(controls&&(selected is RulerLine||selected is RulerPoint)){
                    if(dist(x,y,padX,padY)<40){mode="pad";ix=padX;iy=padY;return true}
                    for((dx,dy)in directions())if(dist(x,y,padX+dx*72,padY+dy*72)<40){when(val s=selected){is RulerLine->s.pos=(s.pos+if(s.horizontal)dy else dx).coerceIn(0f,if(s.horizontal)height-1f else width-1f);is RulerPoint->{s.x=(s.x+dx).coerceIn(0f,width-1f);s.y=(s.y+dy).coerceIn(0f,height-1f)}};mode="arrow";invalidate();return true}
                }
                for(pt in points.asReversed())if(dist(x,y,pt.x,pt.y)<40){selected=pt;if(double){pt.visible=!pt.visible;mode="toggle"}else{mode="point";ix=pt.x;iy=pt.y};invalidate();return true}
                if(double){for((v,h)in pairs()){val s=state(v,h);if((s.visible&&badge(v.pos,h.pos,caption(v,h),s.dx,s.dy).contains(x,y))||dist(x,y,v.pos,h.pos)<55){s.visible=!s.visible;mode="toggle";invalidate();return true}}
                    for(h in halos.asReversed())if(dist(x,y,h.x,h.y)<h.radius*.85f){val cs=palette.values.toList();h.color=cs[(cs.indexOf(h.color)+1)%cs.size];selected=h;mode="toggle";invalidate();return true}}
                for((v,h)in pairs()){val s=state(v,h);if(s.visible&&badge(v.pos,h.pos,caption(v,h),s.dx,s.dy).contains(x,y)){active=s;mode="badge";ix=s.dx;iy=s.dy;return true}}
                val sh=selected as? SpotHalo;if(sh!=null&&dist(x,y,sh.x+sh.radius*.78f,sh.y)<40){mode="resize";return true}
                for(h in halos.asReversed())if(dist(x,y,h.x,h.y)<min(35f,h.radius*.4f)){selected=h;mode="halo";ix=h.x;iy=h.y;invalidate();return true}
                val l=lines.minByOrNull{if(it.horizontal)abs(it.pos-y)else abs(it.pos-x)}
                if(l!=null&&(if(l.horizontal)abs(l.pos-y)else abs(l.pos-x))<50){selected=l;mode="line";ix=l.pos;invalidate();return true}
                for(h in halos.asReversed())if(dist(x,y,h.x,h.y)<h.radius*.85f){selected=h;mode="halo";ix=h.x;iy=h.y;invalidate();return true}
                selected=null;invalidate();return true
            }
            MotionEvent.ACTION_MOVE->{val dx=x-startX;val dy=y-startY;if(hypot(dx,dy)>8)moved=true;if(!moved)return true
                when(mode){"pad"->{padX=ix+dx;padY=iy+dy};"point"->{(selected as? RulerPoint)?.let{it.x=(ix+dx).coerceIn(0f,width-1f);it.y=(iy+dy).coerceIn(0f,height-1f)}};"line"->{(selected as? RulerLine)?.let{it.pos=(ix+if(it.horizontal)dy else dx).coerceIn(0f,if(it.horizontal)height-1f else width-1f)}};"halo"->{(selected as? SpotHalo)?.let{it.x=(ix+dx).coerceIn(0f,width-1f);it.y=(iy+dy).coerceIn(0f,height-1f)}};"resize"->{(selected as? SpotHalo)?.let{it.radius=(dist(x,y,it.x,it.y)/.78f).coerceIn(50f,650f)}};"badge"->{active?.let{it.dx=ix+dx;it.dy=iy+dy}}};invalidate();return true}
            MotionEvent.ACTION_UP->{if(!moved&&mode!="arrow"&&mode!="toggle"){lastTime=SystemClock.uptimeMillis();lastX=x;lastY=y};mode="";active=null;return true}
            MotionEvent.ACTION_CANCEL->{mode="";active=null;lastTime=0;return true}
        };return true
    }
}

class RulerColorPicker(ctx:Context,initial:Int):View(ctx){
    private val hsv=FloatArray(3)
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val density=resources.displayMetrics.density
    private var hueMode=false
    var changed:((Int)->Unit)?=null
    init { Color.colorToHSV(initial,hsv) }
    fun setColor(c:Int){Color.colorToHSV(c,hsv);invalidate()}
    private fun square()=(width-36f*density).coerceAtLeast(1f)
    override fun onDraw(c:Canvas){
        super.onDraw(c)
        val w=square();val h=height.toFloat().coerceAtLeast(1f)
        paint.style=Paint.Style.FILL
        paint.shader=LinearGradient(0f,0f,w,0f,Color.WHITE,Color.HSVToColor(floatArrayOf(hsv[0],1f,1f)),Shader.TileMode.CLAMP);c.drawRect(0f,0f,w,h,paint)
        paint.shader=LinearGradient(0f,0f,0f,h,Color.TRANSPARENT,Color.BLACK,Shader.TileMode.CLAMP);c.drawRect(0f,0f,w,h,paint)
        paint.shader=LinearGradient(0f,0f,0f,h,intArrayOf(Color.RED,Color.YELLOW,Color.GREEN,Color.CYAN,Color.BLUE,Color.MAGENTA,Color.RED),null,Shader.TileMode.CLAMP);c.drawRect(w+12f*density,0f,width.toFloat(),h,paint)
        paint.shader=null;paint.style=Paint.Style.STROKE;paint.strokeWidth=4f*density;paint.color=Color.BLACK;c.drawCircle(hsv[1]*w,(1f-hsv[2])*h,6f*density,paint)
        paint.strokeWidth=2f*density;paint.color=Color.WHITE;c.drawCircle(hsv[1]*w,(1f-hsv[2])*h,6f*density,paint);val y=hsv[0]/360f*h;c.drawRect(w+12f*density,y-3f*density,width.toFloat(),y+3f*density,paint)
    }
    override fun onTouchEvent(e:MotionEvent):Boolean{
        if(e.actionMasked==MotionEvent.ACTION_DOWN){hueMode=e.x>square();parent?.requestDisallowInterceptTouchEvent(true)}
        if(e.actionMasked==MotionEvent.ACTION_CANCEL){parent?.requestDisallowInterceptTouchEvent(false);return true}
        val h=height.toFloat().coerceAtLeast(1f)
        if(hueMode)hsv[0]=(e.y/h*360f).coerceIn(0f,359.99f) else {hsv[1]=(e.x/square()).coerceIn(0f,1f);hsv[2]=(1f-e.y/h).coerceIn(0f,1f)}
        changed?.invoke(Color.HSVToColor(hsv));invalidate()
        if(e.actionMasked==MotionEvent.ACTION_UP){parent?.requestDisallowInterceptTouchEvent(false);performClick()};return true
    }
    override fun performClick():Boolean{super.performClick();return true}
}
