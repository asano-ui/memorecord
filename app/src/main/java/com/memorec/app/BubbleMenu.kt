package com.memorec.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.Collections

/** Buttons that can appear in the floating menu, and the user's order / visibility. */
object BubbleMenu {
    data class Item(val key: String, val label: String, val icon: Int, val color: Int, val target: Class<*>) {
        /** Text shown next to the icon in the floating menu. */
        val short get() = when (key) {
            "voice" -> "Voice"
            "expense" -> "Expense"
            "say" -> "Say expense"
            "check" -> "Checklist"
            "ai" -> "Ask AI"
            "job" -> "Job"
            "text" -> "Text"
            "photo" -> "Photo"
            "video" -> "Video"
            "proof" -> "Proof"
            "trip" -> if (TripService.running) "Stop trip" else "Start trip"
            "drive" -> "Driving mode"
            else -> "Open app"
        }
    }

    val ALL = listOf(
        Item("voice", "Voice memo", R.drawable.ic_mic, R.color.type_voice, QuickVoiceActivity::class.java),
        Item("expense", "Expense", R.drawable.ic_wallet, R.color.type_video, QuickExpenseActivity::class.java),
        Item("say", "Say an expense (\"makan 12\")", R.drawable.ic_mic, R.color.type_video, QuickExpenseActivity::class.java),
        Item("ai", "Ask AI (✨ Gemini)", R.drawable.ic_ai, R.color.type_photo, AssistantActivity::class.java),
        Item("check", "Checklist", R.drawable.ic_list, R.color.type_photo, QuickChecklistActivity::class.java),
        Item("job", "Job memo", R.drawable.ic_box, R.color.type_job, QuickJobActivity::class.java),
        Item("text", "Text memo", R.drawable.ic_edit, R.color.type_text, QuickTextActivity::class.java),
        Item("photo", "Photo memo", R.drawable.ic_camera, R.color.type_photo, QuickCameraActivity::class.java),
        Item("video", "Video memo", R.drawable.ic_video, R.color.type_video, QuickVideoActivity::class.java),
        Item("proof", "Proof of delivery", R.drawable.ic_verified, R.color.type_proof, ProofActivity::class.java),
        Item("trip", "Start / stop trip", R.drawable.ic_route, R.color.type_trip, MainActivity::class.java),
        Item("drive", "Driving mode", R.drawable.ic_car, 0, DrivingActivity::class.java),
        Item("app", "Open Memo Rec", R.drawable.ic_list, 0, MainActivity::class.java)
    )

    private const val DEFAULT = "voice,expense,job,text,photo,video,ai,-say,-check,-proof,-trip,-drive,app"

    /** Items added in updates that start visible. */
    private val NEW_VISIBLE = setOf("expense", "ai")

    /** Delivery-only buttons, hidden unless the secret "driver features" switch is on. */
    val DRIVER_KEYS = setOf("job", "proof", "trip", "drive")

    /** Items the user may see (driver items removed when driver features are off). */
    fun load(c: Context): MutableList<Pair<Item, Boolean>> {
        val all = loadAll(c)
        if (!Prefs.driver(c)) all.removeAll { it.first.key in DRIVER_KEYS }
        return all
    }

    /** All items in saved order, with on/off. Newly added items appear at the end, hidden. */
    fun loadAll(c: Context): MutableList<Pair<Item, Boolean>> {
        val saved = Prefs.bubbleMenu(c).ifBlank { DEFAULT }.split(",").filter { it.isNotBlank() }
        val out = mutableListOf<Pair<Item, Boolean>>()
        for (s in saved) {
            val key = s.removePrefix("-")
            ALL.firstOrNull { it.key == key }?.let { out += it to !s.startsWith("-") }
        }
        for (i in ALL) if (out.none { it.first.key == i.key }) out += i to (i.key in NEW_VISIBLE)
        return out
    }

    fun save(c: Context, list: List<Pair<Item, Boolean>>) {
        // keep hidden (driver) items' saved state so they come back as they were
        val keys = list.map { it.first.key }.toSet()
        val full = list + loadAll(c).filter { it.first.key !in keys }
        Prefs.setString(c, "bubble_menu", full.joinToString(",") { (i, on) -> (if (on) "" else "-") + i.key })
    }

    fun visible(c: Context): List<Item> = load(c).filter { it.second }.map { it.first }.filter { i ->
        when (i.key) {
            "expense", "say" -> Features.on(c, Features.MONEY)
            "ai" -> Features.on(c, Features.AI)
            else -> true
        }
    }
}

/** Settings → Floating menu: drag to reorder, switch to show / hide. */
class BubbleMenuActivity : ThemedActivity() {

    private lateinit var items: MutableList<Pair<BubbleMenu.Item, Boolean>>
    private lateinit var touch: ItemTouchHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "Floating menu"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.bottomNav).visibility = View.GONE
        items = BubbleMenu.load(this)

        val root = findViewById<LinearLayout>(R.id.container)
        Ui.hint(root, "Drag ≡ to change the order (top = closest to the floating button). Switch off the buttons you don't use.")
        val list = RecyclerView(this)
        list.isNestedScrollingEnabled = false
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = Adapter()
        root.addView(list, Ui.lp(this, 8))
        Ui.button(root, "Reset to default", outlined = true) {
            Prefs.setString(this, "bubble_menu", "")
            items = BubbleMenu.load(this)
            list.adapter?.notifyDataSetChanged()
            refreshBubble()
        }

        touch = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                val from = vh.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                Collections.swap(items, from, to)
                rv.adapter?.notifyItemMoved(from, to)
                return true
            }

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}

            override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
                super.clearView(rv, vh)
                saveAndRefresh()
            }
        })
        touch.attachToRecyclerView(list)
    }

    private fun saveAndRefresh() {
        BubbleMenu.save(this, items)
        refreshBubble()
    }

    private fun refreshBubble() {
        if (BubbleService.isRunning) {
            startService(
                Intent(this, BubbleService::class.java).setAction(BubbleService.ACTION_REFRESH)
                    .putExtra(BubbleService.EXTRA_FROM_UI, true)
            )
        }
    }

    private inner class VH(v: View) : RecyclerView.ViewHolder(v)

    private inner class Adapter : RecyclerView.Adapter<VH>() {
        override fun getItemCount() = items.size

        @SuppressLint("ClickableViewAccessibility")
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val c = this@BubbleMenuActivity
            val row = LinearLayout(c)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setBackgroundResource(R.drawable.bg_card)
            row.setPadding(Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 12), Ui.dp(c, 6))
            row.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = Ui.dp(c, 4); bottomMargin = Ui.dp(c, 4) }

            val handle = ImageView(c).apply {
                id = R.id.catHandle
                setImageResource(R.drawable.ic_drag)
                imageTintList = ColorStateList.valueOf(c.c(R.attr.mrText2))
                val q = Ui.dp(c, 12)
                setPadding(q, q, q, q)
            }
            row.addView(handle, LinearLayout.LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48)))
            val icon = ImageView(c).apply {
                id = R.id.catDot
                setBackgroundResource(R.drawable.bg_menu_btn)
                val q = Ui.dp(c, 9)
                setPadding(q, q, q, q)
            }
            row.addView(icon, LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)))
            val label = TextView(c).apply {
                id = R.id.catName; textSize = 16f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(c.c(R.attr.mrText))
            }
            row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dp(c, 12) })
            val sw = MaterialSwitch(c).apply { id = R.id.catSub }
            row.addView(sw)

            val vh = VH(row)
            handle.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) touch.startDrag(vh)
                false
            }
            return vh
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val (item, on) = items[position]
            val v = h.itemView
            val c = this@BubbleMenuActivity
            v.findViewById<ImageView>(R.id.catDot).apply {
                setImageResource(item.icon)
                imageTintList = ColorStateList.valueOf(
                    if (item.color != 0) ContextCompat.getColor(c, item.color) else c.c(R.attr.mrAccent)
                )
            }
            v.findViewById<TextView>(R.id.catName).text = item.label
            v.alpha = if (on) 1f else 0.55f
            val sw = v.findViewById<MaterialSwitch>(R.id.catSub)
            sw.setOnCheckedChangeListener(null)
            sw.isChecked = on
            sw.setOnCheckedChangeListener { _, checked ->
                val pos = h.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return@setOnCheckedChangeListener
                if (!checked && items.count { it.second } <= 1) {
                    sw.isChecked = true
                    android.widget.Toast.makeText(c, "Keep at least one button", android.widget.Toast.LENGTH_SHORT).show()
                    return@setOnCheckedChangeListener
                }
                items[pos] = items[pos].first to checked
                v.alpha = if (checked) 1f else 0.55f
                saveAndRefresh()
            }
        }
    }
}
