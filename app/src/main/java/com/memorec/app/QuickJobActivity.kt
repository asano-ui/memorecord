package com.memorec.app

import android.os.Bundle
import android.widget.EditText
import org.json.JSONObject

/** Job template: pickup, drop-off, fare and customer in one tap. Fare counts as income. */
class QuickJobActivity : QuickBaseActivity() {

    override val defaultCategory: String
        get() = Categories.all(this).firstOrNull { it.name.equals("Job", true) }?.name
            ?: Categories.all(this).firstOrNull { it.kind == Categories.INCOME }?.name ?: ""

    private lateinit var pickup: EditText
    private lateinit var drop: EditText
    private lateinit var fare: EditText
    private lateinit var customer: EditText
    private lateinit var note: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_job)
        pickup = findViewById(R.id.pickup)
        drop = findViewById(R.id.drop)
        fare = findViewById(R.id.fare)
        customer = findViewById(R.id.customer)
        note = findViewById(R.id.note)
        setupExtras { save(it) }
        // the fare box replaces the generic amount box
        findViewById<android.view.View>(R.id.amount).visibility = android.view.View.GONE
        pickup.requestFocus()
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
