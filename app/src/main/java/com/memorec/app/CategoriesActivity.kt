package com.memorec.app

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Collections
import java.util.Locale

/** Add, edit, colour, reorder (drag) and delete categories. */
class CategoriesActivity : ThemedActivity() {

    private lateinit var db: MemoDb
    private val items = mutableListOf<Category>()
    private lateinit var list: RecyclerView
    private lateinit var touch: ItemTouchHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scroll)
        findViewById<TextView>(R.id.screenTitle).text = "Categories"
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.bottomNav).visibility = View.GONE
        val add = findViewById<ImageButton>(R.id.btnAction)
        add.visibility = View.VISIBLE
        add.setImageResource(R.drawable.ic_add)
        add.setOnClickListener { edit(null) }
        db = MemoDb(this)

        val root = findViewById<LinearLayout>(R.id.container)
        Ui.hint(root, "Drag ≡ to reorder. Tap a category to edit it. Income and Expense categories ask for an RM amount and count in Stats.")
        list = RecyclerView(this)
        list.isNestedScrollingEnabled = false
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = Adapter()
        root.addView(list, Ui.lp(this, 8))
        Ui.button(root, "Add category", icon = R.drawable.ic_add) { edit(null) }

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
                db.saveOrder(items)
                Categories.invalidate()
            }
        })
        touch.attachToRecyclerView(list)
        load()
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun load() {
        Categories.invalidate()
        items.clear()
        items += Categories.all(this)
        list.adapter?.notifyDataSetChanged()
        list.requestLayout() // the list sits inside a scroll view: make it grow for the new row
    }

    private inner class VH(v: View) : RecyclerView.ViewHolder(v)

    private inner class Adapter : RecyclerView.Adapter<VH>() {
        override fun getItemCount() = items.size

        @SuppressLint("ClickableViewAccessibility")
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val c = this@CategoriesActivity
            val row = LinearLayout(c)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setBackgroundResource(R.drawable.bg_card)
            val p = Ui.dp(c, 12)
            row.setPadding(p, p, Ui.dp(c, 4), p)
            row.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = Ui.dp(c, 4); bottomMargin = Ui.dp(c, 4) }

            val dot = View(c).apply { id = R.id.catDot }
            row.addView(dot, LinearLayout.LayoutParams(Ui.dp(c, 12), Ui.dp(c, 12)))
            val emoji = TextView(c).apply { id = R.id.catEmoji; textSize = 24f }
            row.addView(emoji, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginStart = Ui.dp(c, 12) })
            val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(c).apply {
                id = R.id.catName; textSize = 16f; setTypeface(Typeface.DEFAULT, Typeface.BOLD); setTextColor(c.c(R.attr.mrText))
            })
            texts.addView(TextView(c).apply { id = R.id.catSub; textSize = 12.5f; setTextColor(c.c(R.attr.mrText2)) })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = Ui.dp(c, 12) })
            val handle = ImageView(c).apply {
                id = R.id.catHandle
                setImageResource(R.drawable.ic_drag)
                imageTintList = ColorStateList.valueOf(c.c(R.attr.mrText2))
                val q = Ui.dp(c, 12)
                setPadding(q, q, q, q)
            }
            row.addView(handle, LinearLayout.LayoutParams(Ui.dp(c, 48), Ui.dp(c, 48)))
            val vh = VH(row)
            handle.setOnTouchListener { _, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN) touch.startDrag(vh)
                false
            }
            return vh
        }

        override fun onBindViewHolder(h: VH, position: Int) {
            val cat = items[position]
            val v = h.itemView
            v.findViewById<View>(R.id.catDot).background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(cat.color)
            }
            v.findViewById<TextView>(R.id.catEmoji).text = cat.emoji.ifBlank { "•" }
            v.findViewById<TextView>(R.id.catName).text = cat.name
            v.findViewById<TextView>(R.id.catSub).text = buildString {
                append(cat.kindLabel)
                if (cat.kind == Categories.EXPENSE && cat.budget > 0)
                    append(" · budget ").append(ShareUtil.money(cat.budget)).append("/month")
            }
            v.setOnClickListener { edit(cat) }
        }
    }

    /** Add (cat == null) or edit a category. */
    private fun edit(cat: Category?) {
        val c = this
        val box = LinearLayout(c)
        box.orientation = LinearLayout.VERTICAL
        val p = Ui.dp(c, 20)
        box.setPadding(p, Ui.dp(c, 8), p, 0)

        val nameRow = LinearLayout(c)
        nameRow.gravity = Gravity.CENTER_VERTICAL
        val emoji = EditText(c).apply {
            setText(cat?.emoji ?: "🍜"); textSize = 22f; gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_input)
        }
        nameRow.addView(emoji, LinearLayout.LayoutParams(Ui.dp(c, 64), Ui.dp(c, 54)))
        val name = EditText(c).apply {
            setText(cat?.name ?: ""); hint = "Name (e.g. Toll, Parking, Food)"
            setBackgroundResource(R.drawable.bg_input)
            setPadding(Ui.dp(c, 12), 0, Ui.dp(c, 12), 0)
            setTextColor(c.c(R.attr.mrText)); setHintTextColor(c.c(R.attr.mrText2))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        nameRow.addView(name, LinearLayout.LayoutParams(0, Ui.dp(c, 54), 1f).apply { marginStart = Ui.dp(c, 8) })
        box.addView(nameRow)
        Ui.hint(box, "Tip: tap the emoji box and pick any emoji from your keyboard.")

        // colours
        var color = cat?.color ?: Categories.PALETTE[(items.size * 3) % Categories.PALETTE.size]
        val scroll = HorizontalScrollView(c)
        scroll.isHorizontalScrollBarEnabled = false
        val swatches = LinearLayout(c)
        scroll.addView(swatches)
        fun paint() {
            for (i in 0 until swatches.childCount) {
                val sw = swatches.getChildAt(i)
                val col = sw.tag as Int
                sw.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(col)
                    if (col == color) setStroke(Ui.dp(c, 3), c.c(R.attr.mrText))
                }
            }
        }
        for (col in Categories.PALETTE) {
            val sw = View(c)
            sw.tag = col
            sw.setOnClickListener { color = col; paint() }
            swatches.addView(sw, LinearLayout.LayoutParams(Ui.dp(c, 36), Ui.dp(c, 36)).apply { marginEnd = Ui.dp(c, 8) })
        }
        paint()
        box.addView(scroll, Ui.lp(c, 14))

        // kind
        val group = MaterialButtonToggleGroup(c)
        group.isSingleSelection = true
        group.isSelectionRequired = true
        val kinds = listOf(Categories.NONE to "Note", Categories.INCOME to "Income", Categories.EXPENSE to "Expense")
        val ids = HashMap<Int, Int>()
        for ((k, label) in kinds) {
            val b = MaterialButton(c, null, com.google.android.material.R.attr.materialButtonOutlinedStyle)
            b.id = View.generateViewId()
            b.text = label
            ids[b.id] = k
            group.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(group, Ui.lp(c, 14))
        val budget = Ui.field(box, "Monthly budget RM (optional)",
            if ((cat?.budget ?: 0.0) > 0) String.format(Locale.US, "%.0f", cat!!.budget) else "", decimal = true) {}
        val budgetHint = Ui.hint(box, "You'll get an alert at 80% and when the budget is passed.")
        group.addOnButtonCheckedListener { _, id, checked ->
            if (!checked) return@addOnButtonCheckedListener
            val exp = ids[id] == Categories.EXPENSE
            budget.visibility = if (exp) View.VISIBLE else View.GONE
            budgetHint.visibility = budget.visibility
        }
        group.check(ids.entries.first { it.value == (cat?.kind ?: Categories.EXPENSE) }.key)

        val dialog = MaterialAlertDialogBuilder(c)
            .setTitle(if (cat == null) "New category" else "Edit category")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
        if (cat != null) dialog.setNeutralButton("Delete") { _, _ -> confirmDelete(cat) }
        val d = dialog.show()
        d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val n = name.text.toString().trim()
            if (n.isEmpty()) {
                name.error = "Enter a name"; return@setOnClickListener
            }
            val kind = ids[group.checkedButtonId] ?: Categories.NONE
            val b = if (kind == Categories.EXPENSE) budget.text.toString().replace(",", ".").toDoubleOrNull() ?: 0.0 else 0.0
            val e = emoji.text.toString().trim().take(4)
            // check against ALL categories, including hidden delivery ones (Job, Fuel, Car)
            val same = db.categories().firstOrNull { it.name.equals(n, true) && it.id != cat?.id }
            if (same != null && items.any { it.id == same.id }) {
                name.error = "Already exists"; return@setOnClickListener
            }
            if (same != null && cat == null) {
                // it was hidden: bring it back with what was just typed
                db.updateCategory(same.copy(emoji = e.ifBlank { same.emoji }, color = color, kind = kind, budget = b))
                Categories.unhide(this, same.name)
                load(); d.dismiss()
                Toast.makeText(this, "${same.name} added", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (cat == null) {
                db.insertCategory(Category(name = n, emoji = e, color = color, kind = kind, budget = b, sort = items.size))
            } else {
                db.updateCategory(cat.copy(name = n, emoji = e, color = color, kind = kind, budget = b))
                if (cat.name != n) db.renameTag(cat.name, n)
            }
            load()
            d.dismiss()
        }
    }

    private fun confirmDelete(cat: Category) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${cat.label}?")
            .setMessage("Memos keep the name \"${cat.name}\" but lose its emoji and colour.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                db.deleteCategory(cat)
                load()
                Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show()
            }
            .show()
    }
}
