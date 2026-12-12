package com.memorec.app

import android.location.Geocoder
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.Toast
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.json.JSONObject
import java.util.Locale

/** Job template: pickup, drop-off, fare and customer. Places are suggested from earlier jobs. */
class QuickJobActivity : QuickBaseActivity() {

    override val defaultCategory: String
        get() = Categories.all(this).firstOrNull { it.name.equals("Job", true) }?.name
            ?: Categories.all(this).firstOrNull { it.kind == Categories.INCOME }?.name ?: ""

    private lateinit var pickup: AutoCompleteTextView
    private lateinit var drop: AutoCompleteTextView
    private lateinit var fare: EditText
    private lateinit var customer: AutoCompleteTextView
    private lateinit var note: EditText
    /** The place box the user last touched (chips and "My location" fill this one). */
    private var target: AutoCompleteTextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_job)
        pickup = findViewById(R.id.pickup)
        drop = findViewById(R.id.drop)
        fare = findViewById(R.id.fare)
        NumPad.attach(fare, money = true)
        customer = findViewById(R.id.customer)
        note = findViewById(R.id.note)
        setupExtras { save(it) }
        // the fare box replaces the generic amount box
        findViewById<View>(R.id.amount).visibility = View.GONE

        val history = JobHistory.load(this)
        setupSuggest(pickup, history.places)
        setupSuggest(drop, history.places)
        setupSuggest(customer, history.customers)
        pickup.setOnFocusChangeListener { _, f -> if (f) target = pickup }
        drop.setOnFocusChangeListener { _, f -> if (f) target = drop }

        // after picking a pickup, jump to drop-off; after drop-off, jump to fare
        pickup.setOnItemClickListener { _, _, _, _ -> drop.requestFocus() }
        drop.setOnItemClickListener { _, _, _, _ ->
            fare.requestFocus()
            history.usualFare(pickup.text.toString(), drop.text.toString())?.let {
                if (fare.text.isBlank()) fare.setText(String.format(Locale.US, "%.2f", it))
            }
        }

        val chips = findViewById<ChipGroup>(R.id.recentPlaces)
        for (p in history.places.take(10)) {
            val chip = LayoutInflater.from(this).inflate(R.layout.item_chip, chips, false) as Chip
            chip.text = p
            chip.isCheckable = false
            chip.setOnClickListener { Ui.haptic(it); fill(p) }
            chips.addView(chip)
        }
        if (history.places.isEmpty()) {
            findViewById<View>(R.id.recentLabel).visibility = View.GONE
            chips.visibility = View.GONE
        }

        findViewById<View>(R.id.btnSwap).setOnClickListener {
            Ui.haptic(it)
            val a = pickup.text.toString()
            pickup.setText(drop.text.toString(), false)
            drop.setText(a, false)
        }
        findViewById<View>(R.id.btnHere).setOnClickListener { Ui.haptic(it); fillMyLocation() }

        pickup.requestFocus()
        target = pickup
    }

    private fun setupSuggest(view: AutoCompleteTextView, list: List<String>) {
        view.setAdapter(ArrayAdapter(this, R.layout.item_suggestion, list))
        view.setDropDownBackgroundResource(R.drawable.bg_card)
        view.threshold = 1
    }

    /** Fills the place box you were typing in (or the first empty one). */
    private fun fill(place: String) {
        val box = when {
            target == drop -> drop
            pickup.text.isBlank() -> pickup
            target == pickup && drop.text.isNotBlank() -> pickup
            else -> drop
        }
        box.setText(place, false)
        box.setSelection(box.text.length)
        if (box == pickup && drop.text.isBlank()) {
            drop.requestFocus(); target = drop
        } else fare.requestFocus()
    }

    @Suppress("DEPRECATION")
    private fun fillMyLocation() {
        val loc = location
        if (loc == null) {
            Toast.makeText(this, "Still getting your location… try again in a moment", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "Finding place name…", Toast.LENGTH_SHORT).show()
        Thread {
            val name = try {
                Geocoder(this, Locale("ms", "MY")).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()?.let { a ->
                    listOfNotNull(a.subLocality ?: a.thoroughfare ?: a.featureName, a.locality)
                        .distinct().filter { !it.matches(Regex("[0-9A-Z+]{4,}\\+.*")) }.joinToString(", ")
                }
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (name.isNullOrBlank()) {
                    Toast.makeText(this, "Couldn't get the place name (needs internet)", Toast.LENGTH_LONG).show()
                } else fill(name)
            }
        }.start()
    }

    private fun save(action: Action) {
        val p = pickup.text.toString().trim()
        val d = drop.text.toString().trim()
        val f = fare.text.toString().replace(",", ".").toDoubleOrNull()
        val cu = customer.text.toString().trim()
        val n = note.text.toString().trim()
        if (p.isEmpty() && d.isEmpty() && f == null) {
            pickup.error = "Enter pickup, drop-off or fare"
            return
        }
        val title = listOf(p, d).filter { it.isNotEmpty() }.joinToString(" → ")
        val text = buildString {
            append(title.ifEmpty { "Job" })
            if (cu.isNotEmpty()) append("\n👤 ").append(cu)
            if (n.isNotEmpty()) append("\n").append(n)
        }
        val extra = JSONObject().apply {
            put("pickup", p); put("drop", d); put("customer", cu)
        }.toString()
        complete(
            Memo(type = MemoType.JOB, text = text, amount = f, flow = if (f != null) 1 else 0, extra = extra),
            action
        )
    }
}

/** Places, customers and usual fares learned from earlier job memos. */
class JobHistory(val places: List<String>, val customers: List<String>, private val fares: Map<String, Double>) {

    fun usualFare(pickup: String, drop: String): Double? = fares[key(pickup, drop)]

    companion object {
        private fun key(a: String, b: String) = a.trim().lowercase() + "→" + b.trim().lowercase()

        fun load(c: android.content.Context): JobHistory {
            val placeScore = LinkedHashMap<String, Double>()
            val names = HashMap<String, String>()
            val custScore = LinkedHashMap<String, Double>()
            val custNames = HashMap<String, String>()
            val fareSum = HashMap<String, MutableList<Double>>()
            val now = System.currentTimeMillis()
            val jobs = MemoDb(c).all().filter { it.type == MemoType.JOB && it.extra.isNotBlank() }
            for (m in jobs) {
                val o = try {
                    JSONObject(m.extra)
                } catch (e: Exception) {
                    continue
                }
                // recent jobs count more than old ones
                val ageDays = ((now - m.createdAt) / 86_400_000.0).coerceAtLeast(0.0)
                val w = 1.0 + 3.0 / (1.0 + ageDays)
                for (k in listOf("pickup", "drop")) {
                    val v = o.optString(k).trim()
                    if (v.isEmpty()) continue
                    val lk = v.lowercase()
                    placeScore[lk] = (placeScore[lk] ?: 0.0) + w
                    names.putIfAbsent(lk, v)
                }
                val cu = o.optString("customer").trim()
                if (cu.isNotEmpty()) {
                    val lk = cu.lowercase()
                    custScore[lk] = (custScore[lk] ?: 0.0) + w
                    custNames.putIfAbsent(lk, cu)
                }
                val a = m.amount
                val p = o.optString("pickup")
                val d = o.optString("drop")
                if (a != null && p.isNotBlank() && d.isNotBlank()) fareSum.getOrPut(key(p, d)) { mutableListOf() } += a
            }
            val places = placeScore.entries.sortedByDescending { it.value }.mapNotNull { names[it.key] }
            val customers = custScore.entries.sortedByDescending { it.value }.mapNotNull { custNames[it.key] }
            // most recent fare for the same route (list is newest-first)
            val fares = fareSum.mapValues { it.value.first() }
            return JobHistory(places, customers, fares)
        }
    }
}
