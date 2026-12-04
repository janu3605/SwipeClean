package com.swipeclean

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipFile

class Item(
    var path: String, val name: String, val size: Long, val mod: Long,
    val ext: String, val folder: String, var trash: String? = null, var status: Int = 0
) // status: 0 = to review, 1 = kept, 2 = in bin

fun typeOf(ext: String): String? = when (ext) {
    "pdf" -> "PDF"
    "doc", "docx" -> "Word"
    "xls", "xlsx", "csv" -> "Excel"
    "ppt", "pptx" -> "PPT"
    "txt" -> "Text"
    else -> null
}

class MainActivity : Activity() {
    private val M = -1
    private val W = -2
    private val ex = Executors.newSingleThreadExecutor()
    private val h = Handler(Looper.getMainLooper())
    private val all = ArrayList<Item>()
    private val hist = ArrayList<Item>()
    private val types = listOf("All", "PDF", "Word", "Excel", "PPT", "Text")
    private val chipViews = ArrayList<TextView>()
    private var typeF = "All"
    private var folderF = "All folders"
    private var sortF = 0
    private var started = false
    private var scanning = true
    private var total = 1
    private var dk = false
    private var cBg = 0
    private var cSurf = 0
    private var cTx = 0
    private var cMut = 0
    private var cBd = 0
    private val accent = Color.parseColor("#5B4BDB")
    private val red = Color.parseColor("#E5484D")
    private var card: View? = null
    private lateinit var stack: FrameLayout
    private lateinit var statTv: TextView
    private lateinit var binBtn: TextView
    private lateinit var pv: View
    private lateinit var pr: View
    private lateinit var snack: LinearLayout
    private lateinit var snackMsg: TextView
    private lateinit var binView: LinearLayout
    private lateinit var binList: LinearLayout
    private lateinit var binStat: TextView
    private lateinit var folderAd: ArrayAdapter<String>
    private val hideSnack = Runnable { snack.visibility = View.GONE }
    private val rootDir: File = Environment.getExternalStorageDirectory()
    private val trashDir = File(rootDir, ".SwipeCleanTrash")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun fmt(b: Long) = if (b >= 1_000_000) String.format("%.1f MB", b / 1e6) else "${b / 1000} KB"
    private fun folderOf(p: String) = p.removePrefix(rootDir.path + "/").substringBefore("/", "Internal")

    private fun tv(t: String, sp: Float, c: Int, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = sp; setTextColor(c); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun rounded(c: Int, r: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(c); cornerRadius = dp(r).toFloat(); if (stroke != 0) setStroke(dp(2), stroke)
    }

    private fun circle(c1: String, c2: String, label: String, size: Int, onClick: () -> Unit) =
        tv(label, 26f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor(c1), Color.parseColor(c2))
            ).apply { shape = GradientDrawable.OVAL }
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size)).apply { setMargins(dp(10), 0, dp(10), 0) }
            setOnClickListener { onClick() }
        }

    override fun onCreate(s: Bundle?) {
        dk = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        setTheme(if (dk) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(s)
        cBg = Color.parseColor(if (dk) "#141210" else "#F3EFE8")
        cSurf = Color.parseColor(if (dk) "#201D1A" else "#FFFDF9")
        cTx = Color.parseColor(if (dk) "#F3EFE8" else "#1D1B18")
        cMut = Color.parseColor(if (dk) "#A29B8F" else "#7A746A")
        cBd = Color.parseColor(if (dk) "#34302B" else "#E6E0D4")
        window.statusBarColor = cBg
        window.navigationBarColor = cBg
        if (!dk) window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }

    override fun onResume() {
        super.onResume()
        if (Environment.isExternalStorageManager()) {
            if (!started) { started = true; buildUi(); scan() }
        } else if (!started) showPerm()
    }

    override fun onBackPressed() {
        if (started && binView.visibility == View.VISIBLE) binView.visibility = View.GONE else super.onBackPressed()
    }

    private fun showPerm() {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32)); setBackgroundColor(cBg)
        }
        l.addView(tv("SwipeClean needs “All files access” to find your documents and move them to its own bin.", 16f, cTx))
        val b = tv("Grant access", 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; setPadding(dp(24), dp(14), dp(24), dp(14)); background = rounded(accent, 26)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        l.addView(b, LinearLayout.LayoutParams(W, W).apply { topMargin = dp(24) })
        setContentView(l)
    }

    private fun buildUi() {
        val wrap = FrameLayout(this).apply { setBackgroundColor(cBg) }
        val main = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(10)) }
        wrap.addView(main, FrameLayout.LayoutParams(M, M))

        // header
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv("SwipeClean", 22f, cTx, true), LinearLayout.LayoutParams(0, W, 1f))
        binBtn = tv("🗑 Bin (0)", 13f, cTx, true).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8)); background = rounded(cSurf, 20, cBd)
            setOnClickListener { showBin() }
        }
        head.addView(binBtn)
        main.addView(head, LinearLayout.LayoutParams(M, W))

        // progress bar
        val bar = LinearLayout(this).apply { background = rounded(cBd, 3) }
        pv = View(this).apply { background = rounded(accent, 3) }
        pr = View(this)
        bar.addView(pv, LinearLayout.LayoutParams(0, M, 0f))
        bar.addView(pr, LinearLayout.LayoutParams(0, M, 1f))
        main.addView(bar, LinearLayout.LayoutParams(M, dp(6)).apply { topMargin = dp(10) })
        statTv = tv("", 13f, cMut)
        main.addView(statTv, LinearLayout.LayoutParams(W, W).apply { topMargin = dp(8) })

        // type chips
        val chipRow = LinearLayout(this)
        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chipRow) }
        types.forEach { t ->
            val c = tv(t, 13f, cTx, true).apply { setPadding(dp(14), dp(7), dp(14), dp(7)) }
            c.setOnClickListener { typeF = t; styleChips(); render() }
            chipViews.add(c)
            chipRow.addView(c, LinearLayout.LayoutParams(W, W).apply { rightMargin = dp(6) })
        }
        styleChips()
        main.addView(hs, LinearLayout.LayoutParams(M, W).apply { topMargin = dp(8) })

        // folder + sort
        folderAd = ArrayAdapter(this, android.R.layout.simple_spinner_item, mutableListOf("All folders"))
        folderAd.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        val sortAd = ArrayAdapter(this, android.R.layout.simple_spinner_item, listOf("Largest first", "Oldest first", "Newest first"))
        sortAd.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        val sp1 = Spinner(this).apply { adapter = folderAd }
        val sp2 = Spinner(this).apply { adapter = sortAd }
        sp1.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                folderF = folderAd.getItem(pos) ?: "All folders"; render()
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        sp2.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) { sortF = pos; render() }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        val spRow = LinearLayout(this)
        spRow.addView(sp1, LinearLayout.LayoutParams(0, W, 1f))
        spRow.addView(sp2, LinearLayout.LayoutParams(0, W, 1f))
        main.addView(spRow, LinearLayout.LayoutParams(M, W))

        // card stack
        stack = FrameLayout(this)
        main.addView(stack, LinearLayout.LayoutParams(M, 0, 1f).apply { topMargin = dp(6); bottomMargin = dp(10) })

        // controls
        val ctl = LinearLayout(this).apply { gravity = Gravity.CENTER }
        ctl.addView(circle("#FF7377", "#D93036", "✕", 68) { act(true) })
        ctl.addView(circle("#8A8A84", "#5E5E59", "↶", 48) { undo() })
        ctl.addView(circle("#3BD883", "#12894A", "✓", 68) { act(false) })
        main.addView(ctl, LinearLayout.LayoutParams(M, W))
        main.addView(tv("Swipe left = bin · right = keep", 11f, cMut).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(M, W).apply { topMargin = dp(6) })

        // undo snackbar
        snack = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            setPadding(dp(16), dp(12), dp(16), dp(12)); background = rounded(Color.parseColor("#222222"), 16)
        }
        snackMsg = tv("", 14f, Color.WHITE).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        snack.addView(snackMsg, LinearLayout.LayoutParams(0, W, 1f))
        snack.addView(tv("UNDO", 14f, Color.parseColor("#8FB1FF"), true).apply {
            setPadding(dp(12), dp(4), 0, dp(4)); setOnClickListener { undo() }
        })
        wrap.addView(snack, FrameLayout.LayoutParams(M, W, Gravity.BOTTOM).apply { setMargins(dp(16), 0, dp(16), dp(130)) })

        // bin screen
        binView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE; isClickable = true
            setBackgroundColor(cBg); setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        val bh = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bh.addView(tv("Recycle bin", 20f, cTx, true), LinearLayout.LayoutParams(0, W, 1f))
        bh.addView(tv("Close", 13f, cTx, true).apply {
            setPadding(dp(14), dp(8), dp(14), dp(8)); background = rounded(cSurf, 20, cBd)
            setOnClickListener { binView.visibility = View.GONE }
        })
        binView.addView(bh)
        binStat = tv("", 13f, cMut)
        binView.addView(binStat, LinearLayout.LayoutParams(W, W).apply { topMargin = dp(8); bottomMargin = dp(8) })
        binList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        binView.addView(ScrollView(this).apply { addView(binList) }, LinearLayout.LayoutParams(M, 0, 1f))
        binView.addView(tv("End session & empty bin", 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(15), 0, dp(15)); background = rounded(red, 16)
            setOnClickListener { endSession() }
        }, LinearLayout.LayoutParams(M, W).apply { topMargin = dp(10) })
        wrap.addView(binView, FrameLayout.LayoutParams(M, M))
        setContentView(wrap)
    }

    private fun styleChips() {
        chipViews.forEachIndexed { i, c ->
            val sel = types[i] == typeF
            c.background = rounded(if (sel) cTx else cSurf, 18, cBd)
            c.setTextColor(if (sel) cBg else cTx)
        }
    }

    // ---------- scanning & trash ----------
    private fun scan() {
        scanning = true; render()
        Thread {
            val pr = getSharedPreferences("p", 0)
            val kept = pr.getStringSet("kept", emptySet<String>())!!
            val out = ArrayList<Item>()
            fun walk(d: File) {
                val fs = d.listFiles() ?: return
                for (f in fs) {
                    if (f.isDirectory) {
                        if (f.name.startsWith(".") || (d == rootDir && f.name == "Android")) continue
                        walk(f)
                    } else {
                        val ext = f.extension.lowercase()
                        if (typeOf(ext) != null && f.path !in kept)
                            out.add(Item(f.path, f.name, f.length(), f.lastModified(), ext, folderOf(f.path)))
                    }
                }
            }
            walk(rootDir)
            val idx = File(trashDir, "index.tsv")
            if (idx.exists()) idx.readLines().forEach { line ->
                val p = line.split("\t")
                if (p.size == 2 && File(p[0]).exists()) {
                    val o = File(p[1])
                    out.add(Item(p[1], o.name, File(p[0]).length(), 0L, o.extension.lowercase(), folderOf(p[1]), p[0], 2))
                }
            }
            h.post {
                all.clear(); all.addAll(out)
                total = all.count { it.status == 0 }
                folderAd.clear(); folderAd.add("All folders")
                folderAd.addAll(all.map { it.folder }.distinct().sorted())
                scanning = false
                render()
            }
        }.start()
    }

    private fun move(a: File, b: File): Boolean {
        if (a.renameTo(b)) return true
        return try { a.copyTo(b, true); a.delete() } catch (e: Exception) { false }
    }

    private fun binIt(f: Item): Boolean {
        trashDir.mkdirs()
        val t = File(trashDir, System.nanoTime().toString() + "_" + f.name)
        if (!move(File(f.path), t)) return false
        f.trash = t.path; f.status = 2
        return true
    }

    private fun restore(f: Item) {
        var dst = File(f.path)
        if (dst.exists()) dst = File(dst.parentFile, "restored_" + dst.name)
        dst.parentFile?.mkdirs()
        if (move(File(f.trash!!), dst)) { f.path = dst.path; f.trash = null; f.status = 0 }
        else Toast.makeText(this, "Could not restore ${f.name}", Toast.LENGTH_SHORT).show()
    }

    private fun saveIndex() {
        val b = all.filter { it.status == 2 }
        val idx = File(trashDir, "index.tsv")
        if (b.isEmpty()) { idx.delete(); return }
        trashDir.mkdirs()
        idx.writeText(b.joinToString("\n") { it.trash + "\t" + it.path })
    }

    private fun setKept(p: String, on: Boolean) {
        val pr = getSharedPreferences("p", 0)
        val s = HashSet<String>(pr.getStringSet("kept", emptySet<String>())!!)
        if (on) s.add(p) else s.remove(p)
        pr.edit().putStringSet("kept", s).apply()
    }

    // ---------- actions ----------
    private fun queue(): List<Item> {
        val q = all.filter {
            it.status == 0 && (typeF == "All" || typeOf(it.ext) == typeF) && (folderF == "All folders" || it.folder == folderF)
        }
        return when (sortF) {
            0 -> q.sortedByDescending { it.size }
            1 -> q.sortedBy { it.mod }
            else -> q.sortedByDescending { it.mod }
        }
    }

    private fun act(bin: Boolean) {
        val c = card ?: return
        val f = c.tag as Item
        card = null
        c.animate().translationX(if (bin) -1200f else 1200f).rotation(if (bin) -25f else 25f).alpha(0f)
            .setDuration(200).withEndAction {
                if (bin) {
                    if (binIt(f)) { saveIndex(); hist.add(f); snack("Moved to bin: " + f.name) }
                    else Toast.makeText(this, "Could not move ${f.name}", Toast.LENGTH_SHORT).show()
                } else {
                    f.status = 1; setKept(f.path, true); hist.add(f)
                }
                render()
            }.start()
    }

    private fun undo() {
        if (hist.isEmpty()) return
        val f = hist.removeAt(hist.size - 1)
        if (f.status == 2) { restore(f); saveIndex() } else { f.status = 0; setKept(f.path, false) }
        snack.visibility = View.GONE
        render()
    }

    private fun snack(m: String) {
        snackMsg.text = m; snack.visibility = View.VISIBLE
        h.removeCallbacks(hideSnack); h.postDelayed(hideSnack, 5000)
    }

    private fun endSession() {
        val b = all.filter { it.status == 2 }
        if (b.isEmpty()) { Toast.makeText(this, "Bin is empty", Toast.LENGTH_SHORT).show(); return }
        AlertDialog.Builder(this).setTitle("Empty bin?")
            .setMessage("This permanently deletes ${b.size} files (${fmt(b.sumOf { it.size })}). This cannot be undone.")
            .setPositiveButton("Delete forever") { _, _ ->
                var freed = 0L
                b.forEach { f -> f.trash?.let { t -> val x = File(t); freed += x.length(); x.delete() } }
                all.removeAll(b.toSet()); hist.removeAll(b.toSet())
                saveIndex()
                Toast.makeText(this, "Freed " + fmt(freed), Toast.LENGTH_LONG).show()
                showBin(); render()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showBin() {
        binList.removeAllViews()
        val b = all.filter { it.status == 2 }
        binStat.text = "${b.size} files · ${fmt(b.sumOf { it.size })} will be freed"
        b.forEach { f ->
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)); background = rounded(cSurf, 14, cBd)
            }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(tv(f.name, 14f, cTx, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            left.addView(tv("${fmt(f.size)} · from ${f.folder}", 12f, cMut))
            row.addView(left, LinearLayout.LayoutParams(0, W, 1f))
            row.addView(tv("Restore", 13f, accent, true).apply {
                setPadding(dp(12), dp(6), 0, dp(6))
                setOnClickListener { restore(f); saveIndex(); showBin(); render() }
            })
            binList.addView(row, LinearLayout.LayoutParams(M, W).apply { bottomMargin = dp(6) })
        }
        binView.visibility = View.VISIBLE
    }

    // ---------- rendering ----------
    private fun render() {
        if (!started) return
        val q = queue()
        val bin = all.filter { it.status == 2 }
        val left = all.count { it.status == 0 }
        if (left > total) total = left
        statTv.text = if (scanning) "Scanning your files…" else "${q.size} left · ${fmt(bin.sumOf { it.size })} in bin"
        binBtn.text = "🗑 Bin (${bin.size})"
        (pv.layoutParams as LinearLayout.LayoutParams).weight = (total - left).toFloat()
        (pr.layoutParams as LinearLayout.LayoutParams).weight = left.toFloat() + 0.001f
        pv.requestLayout()
        stack.removeAllViews(); card = null
        if (q.isEmpty()) {
            stack.addView(tv(if (scanning) "Scanning…" else "🎉\nNothing left here", 18f, cMut).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(M, M))
            return
        }
        val c = makeCard(q[0])
        stack.addView(c, FrameLayout.LayoutParams(M, M))
        card = c
    }

    private fun makeCard(f: Item): View {
        val c = FrameLayout(this).apply { background = rounded(cSurf, 26, cBd); clipToOutline = true; tag = f; elevation = dp(6).toFloat() }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val (c1, c2) = when (typeOf(f.ext)) {
            "PDF" -> "#FDA4A4" to "#E5575C"
            "Word" -> "#A5BFFD" to "#4C6BE0"
            "Excel" -> "#98E6B5" to "#2A9A58"
            "PPT" -> "#FDC58E" to "#E8752A"
            else -> "#D3D8E0" to "#8892A4"
        }
        val prev = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor(c1), Color.parseColor(c2)))
        }
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(18), dp(18), dp(18), dp(18)); visibility = View.GONE
        }
        val paper = tv("", 12f, Color.parseColor("#222222")).apply {
            typeface = Typeface.MONOSPACE; setPadding(dp(18), dp(18), dp(18), dp(18))
            background = rounded(Color.parseColor("#FDFDFB"), 8); visibility = View.GONE
            maxLines = 22; ellipsize = TextUtils.TruncateAt.END
        }
        val loading = tv("Loading preview…", 14f, Color.WHITE, true)
        prev.addView(img, FrameLayout.LayoutParams(M, M))
        prev.addView(paper, FrameLayout.LayoutParams(M, W, Gravity.CENTER).apply { setMargins(dp(22), dp(22), dp(22), dp(22)) })
        prev.addView(loading, FrameLayout.LayoutParams(W, W, Gravity.CENTER))
        col.addView(prev, LinearLayout.LayoutParams(M, 0, 1f))

        val meta = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(16)) }
        val lft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lft.addView(tv(f.name, 16f, cTx, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        val date = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(f.mod))
        lft.addView(tv("${f.ext.uppercase()} · ${f.folder} · $date", 13f, cMut))
        val rgt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
        rgt.addView(tv(fmt(f.size), 20f, cTx, true))
        rgt.addView(tv("OPEN ↗", 11f, accent, true).apply {
            setPadding(dp(10), dp(6), 0, dp(4)); setOnClickListener { openExt(f) }
        })
        meta.addView(lft, LinearLayout.LayoutParams(0, W, 1f))
        meta.addView(rgt)
        col.addView(meta, LinearLayout.LayoutParams(M, W))
        c.addView(col, FrameLayout.LayoutParams(M, M))

        val tD = tv("BIN", 20f, red, true).apply {
            alpha = 0f; rotation = 12f; setPadding(dp(14), dp(6), dp(14), dp(6)); background = rounded(Color.parseColor("#E6FFFFFF"), 12, red)
        }
        val green = Color.parseColor("#16A34A")
        val tK = tv("KEEP", 20f, green, true).apply {
            alpha = 0f; rotation = -12f; setPadding(dp(14), dp(6), dp(14), dp(6)); background = rounded(Color.parseColor("#E6FFFFFF"), 12, green)
        }
        c.addView(tD, FrameLayout.LayoutParams(W, W, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(24), dp(20), 0) })
        c.addView(tK, FrameLayout.LayoutParams(W, W, Gravity.TOP or Gravity.START).apply { setMargins(dp(20), dp(24), 0, 0) })

        c.setOnTouchListener(object : View.OnTouchListener {
            var x0 = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> x0 = e.rawX
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - x0
                        v.translationX = dx; v.rotation = dx / 40f
                        tK.alpha = (dx / 250f).coerceIn(0f, 1f); tD.alpha = (-dx / 250f).coerceIn(0f, 1f)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val dx = e.rawX - x0
                        if (dx > v.width * 0.3f) act(false)
                        else if (dx < -v.width * 0.3f) act(true)
                        else { v.animate().translationX(0f).rotation(0f).setDuration(150).start(); tK.alpha = 0f; tD.alpha = 0f }
                    }
                }
                return true
            }
        })
        loadPreview(f, c, img, paper, loading)
        return c
    }

    // ---------- previews (lazy, one file at a time) ----------
    private fun loadPreview(f: Item, c: View, img: ImageView, paper: TextView, loading: TextView) {
        ex.execute {
            var bmp: Bitmap? = null
            var text: String? = null
            try {
                when (f.ext) {
                    "pdf" -> bmp = renderPdf(f.path)
                    "docx" -> text = zipText(f.path, "word/document.xml", "</w:p>")
                    "pptx" -> text = zipText(f.path, "ppt/slides/slide1.xml", "</a:p>")
                    "xlsx" -> text = zipText(f.path, "xl/sharedStrings.xml", "</si>")
                    "txt", "csv" -> text = File(f.path).inputStream().use { s ->
                        val b = ByteArray(1500); val n = s.read(b); if (n > 0) String(b, 0, n) else ""
                    }
                    else -> text = "No preview for old .${f.ext} files.\nTap OPEN to view it."
                }
            } catch (e: Exception) {
                text = "Could not read this file.\n(${e.javaClass.simpleName})"
            }
            h.post {
                if (card !== c) return@post
                loading.visibility = View.GONE
                if (bmp != null) { img.setImageBitmap(bmp); img.visibility = View.VISIBLE }
                else { paper.text = if (text.isNullOrBlank()) "No readable text found.\nTap OPEN to view it." else text; paper.visibility = View.VISIBLE }
            }
        }
    }

    private fun renderPdf(p: String): Bitmap {
        val pfd = ParcelFileDescriptor.open(File(p), ParcelFileDescriptor.MODE_READ_ONLY)
        try {
            val r = PdfRenderer(pfd)
            try {
                val pg = r.openPage(0)
                try {
                    val w = resources.displayMetrics.widthPixels
                    val hh = (w.toFloat() * pg.height / pg.width).toInt()
                    val bm = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888)
                    bm.eraseColor(Color.WHITE)
                    pg.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return bm
                } finally { pg.close() }
            } finally { r.close() }
        } finally { pfd.close() }
    }

    private fun zipText(p: String, entry: String, brk: String): String =
        ZipFile(p).use { z ->
            val e = z.getEntry(entry) ?: return@use ""
            val raw = z.getInputStream(e).use { s ->
                val buf = ByteArray(300_000); var n = 0
                while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                String(buf, 0, n, Charsets.UTF_8)
            }
            raw.replace(brk, "\n").replace(Regex("<[^>]+>"), " ").replace("&amp;", "&")
                .replace(Regex("[ \\t]+"), " ").replace(Regex("\\n\\s*\\n+"), "\n").trim().take(900)
        }

    private fun openExt(f: Item) {
        val mime = when (f.ext) {
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "doc" -> "application/msword"
            "xls" -> "application/vnd.ms-excel"
            "ppt" -> "application/vnd.ms-powerpoint"
            "csv" -> "text/csv"
            else -> "text/plain"
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fp", File(f.path))
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: Exception) {
            Toast.makeText(this, "No app found to open this file", Toast.LENGTH_SHORT).show()
        }
    }
}
