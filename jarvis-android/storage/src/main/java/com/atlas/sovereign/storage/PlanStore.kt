package com.atlas.sovereign.storage

import android.content.Context
import com.atlas.sovereign.core.Plan
import com.atlas.sovereign.core.Step
import org.json.JSONArray
import org.json.JSONObject

/** Only user-saved checklists are persisted. No prompt history or model reviews are saved. */
class PlanStore(context: Context, namespace: String = "main") {
    init { require(namespace.matches(Regex("^[a-zA-Z0-9_-]{1,80}$"))) }
    private val prefs = context.getSharedPreferences("atlas-plans-$namespace", Context.MODE_PRIVATE)
    fun read(): List<Plan> {
        val data = JSONArray(prefs.getString("v1", "[]") ?: "[]")
        require(data.length() <= Plan.MAX_PLANS)
        val plans = List(data.length()) { i ->
            val plan = data.getJSONObject(i)
            val steps = plan.getJSONArray("entries")
            Plan(plan.getString("id"), plan.getString("title"), List(steps.length()) { j ->
                val step = steps.getJSONObject(j)
                Step(step.getString("text"), step.getBoolean("done"))
            })
        }
        require(plans.distinctBy { it.id }.size == plans.size)
        return plans
    }
    fun save(plans: List<Plan>) {
        require(plans.size <= Plan.MAX_PLANS) { "Delete a plan to make room for another." }
        require(plans.distinctBy { it.id }.size == plans.size)
        val data = JSONArray()
        for (plan in plans) {
            val entries = JSONArray()
            for (s in plan.entries) entries.put(JSONObject().put("text",s.text).put("done",s.done))
            data.put(JSONObject().put("id",plan.id).put("title",plan.title).put("entries",entries))
        }
        prefs.edit().putString("v1", data.toString()).apply()
    }
}
