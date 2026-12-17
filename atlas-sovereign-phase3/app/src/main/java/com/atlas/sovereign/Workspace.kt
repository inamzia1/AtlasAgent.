package com.atlas.sovereign

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.atlas.sovereign.core.*
import java.util.UUID

internal data class PlanDraft(val title: String = "", val body: String = "", val original: Plan? = null)

@Composable internal fun PlanEditor(draft: PlanDraft, close: () -> Unit, save: (Plan) -> Unit) {
    var title by remember(draft) { mutableStateOf(draft.title) }
    var body by remember(draft) { mutableStateOf(draft.body) }
    var issue by remember(draft) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (draft.original == null) "New plan" else "Edit plan") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(title, { title = it.take(Plan.MAX_TITLE) }, label = { Text("Goal") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("goal"))
                OutlinedTextField(body, { body = it }, label = { Text("One step per line") },
                    minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth().testTag("steps"))
                Text("Up to 12 steps. Saved on this phone.", color = Muted, fontSize = 13.sp)
                issue?.let { Text(it, color = Amber) }
            }
        },
        confirmButton = {
            Button(onClick = {
                try {
                    val id = draft.original?.id ?: UUID.randomUUID().toString()
                    save(Plan.edited(id, title, body, draft.original))
                } catch (e: Exception) { issue = e.message ?: "Could not save this plan." }
            }) { Text("Save plan") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } }
    )
}

@Composable internal fun PlansScreen(
    plans: List<Plan>, edit: (PlanDraft) -> Unit, remove: (Plan) -> Unit,
    update: (Plan) -> Unit, ask: () -> Unit, modelReady: Boolean
) {
    var toDelete by remember { mutableStateOf<Plan?>(null) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("My plans", Modifier.weight(1f), fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Button(onClick = { edit(PlanDraft()) }, enabled = plans.size < Plan.MAX_PLANS) { Text("New plan") }
    }
    if (plans.isEmpty()) Text("Start with a goal, then add one step per line. Check off each step as you finish it.", color = Muted)
    if (plans.size >= Plan.MAX_PLANS) Text("Delete a plan to make room for another.", color = Amber)
    else OutlinedButton(onClick = ask, modifier = Modifier.fillMaxWidth()) {
        Text(if (modelReady) "Draft a plan in chat" else "Set up AI planning")
    }
    plans.forEach { plan ->
        key(plan.id) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(plan.title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    val fraction = plan.completed.toFloat() / plan.entries.size
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = Mint, trackColor = Panel2)
                    Text(plan.completed.toString() + " of " + plan.entries.size + " complete", color = Mint, fontSize = 13.sp)
                    val next = plan.entries.indexOfFirst { !it.done }
                    plan.entries.forEachIndexed { index, step ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("step-" + index)
                            .toggleable(step.done, role = Role.Checkbox) { update(plan.toggle(index)) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = step.done, onCheckedChange = null)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                if (next == index) Text("Next step", color = Mint, fontSize = 12.sp)
                                Text(step.text, color = if (step.done) Muted else White,
                                    textDecoration = if (step.done) TextDecoration.LineThrough else TextDecoration.None)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { edit(PlanDraft(plan.title, plan.entries.joinToString("\n") { it.text }, plan)) }) { Text("Edit") }
                        TextButton(onClick = { toDelete = plan }) { Text("Delete", color = Amber) }
                    }
                }
            }
        }
    }
    toDelete?.let { plan ->
        AlertDialog(onDismissRequest = { toDelete = null }, title = { Text("Delete plan?") },
            text = { Text(plan.title + " and its progress will be removed from this phone.") },
            confirmButton = { TextButton(onClick = { remove(plan); toDelete = null }) { Text("Delete", color = Amber) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancel") } })
    }
}

internal data class RowDraft(val name: String = "", val weight: Int = 3, val a: Int = 0, val b: Int = 0)
internal data class DecisionDraft(val left: String = "", val right: String = "", val rows: List<RowDraft> = listOf(RowDraft()))

@Composable private fun RatingScale(label: String, id: String, value: Int, change: (Int) -> Unit) {
    Text(label, fontSize = 14.sp, color = Muted)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        (1..5).forEach { i ->
            val selected = i == value
            Surface(onClick = { change(i) }, shape = MaterialTheme.shapes.small,
                modifier = Modifier.weight(1f).height(48.dp).testTag(id + "-" + i),
                color = if (selected) Mint else Panel2, contentColor = if (selected) Ink else White) {
                Box(contentAlignment = Alignment.Center) {
                    Text(i.toString(), fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
    }
}

@Composable internal fun DecideScreen(draft: DecisionDraft, set: (DecisionDraft) -> Unit) {
    val left = draft.left.trim()
    val right = draft.right.trim()
    var reset by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Compare options", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 23.sp)
        TextButton(onClick = { reset = true }, enabled = draft != DecisionDraft()) { Text("Reset") }
    }
    Text("Use 1 for a poor fit and 5 for a great fit. More important criteria carry more weight.", color = Muted, fontSize = 14.sp)
    OutlinedTextField(draft.left, { set(draft.copy(left = it.take(48))) }, label = { Text("Option A") },
        modifier = Modifier.fillMaxWidth().testTag("left"), singleLine = true)
    OutlinedTextField(draft.right, { set(draft.copy(right = it.take(48))) }, label = { Text("Option B") },
        modifier = Modifier.fillMaxWidth().testTag("right"), singleLine = true)
    draft.rows.forEachIndexed { index, row ->
        fun replace(next: RowDraft) = set(draft.copy(rows = draft.rows.mapIndexed { i, old -> if (i == index) next else old }))
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(row.name, { replace(row.copy(name = it.take(60))) },
                    label = { Text("Criterion") }, placeholder = { Text("e.g. Ease of use") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag("criterion-" + index))
                RatingScale("Importance", "weight-" + index, row.weight) { replace(row.copy(weight = it)) }
                RatingScale(left.ifBlank { "Option A" }, "a-" + index, row.a) { replace(row.copy(a = it)) }
                RatingScale(right.ifBlank { "Option B" }, "b-" + index, row.b) { replace(row.copy(b = it)) }
                if (draft.rows.size > 1) TextButton(onClick = {
                    set(draft.copy(rows = draft.rows.filterIndexed { i, _ -> i != index }))
                }) { Text("Remove criterion", color = Amber) }
            }
        }
    }
    if (draft.rows.size < 6) OutlinedButton(onClick = { set(draft.copy(rows = draft.rows + RowDraft())) },
        modifier = Modifier.fillMaxWidth()) { Text("Add criterion") }
    val score = runCatching {
        require(left.isNotEmpty() && right.isNotEmpty() && !left.equals(right, true)) { "Enter two different options." }
        Choices.score(draft.rows.map { Rating(it.name, it.weight, it.a, it.b) })
    }
    score.onSuccess { result ->
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Panel)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val top = when (result.winner) { 1 -> left + " leads"; -1 -> right + " leads"; else -> "Equal scores" }
                Text(top, Modifier.testTag("verdict"), color = Mint, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                listOf(left to result.a, right to result.b).forEach { (name, points) ->
                    Text(name + "  ·  " + points + " / " + result.possible)
                    LinearProgressIndicator(progress = { points.toFloat() / result.possible }, modifier = Modifier.fillMaxWidth(), color = Mint, trackColor = Panel2)
                }
                result.impact?.let { Text("Biggest advantage — " + it, color = White) }
                if (result.close) Text("Changing one rating by one point could tie or reverse this result.", color = Amber)
                Text("Each score is the sum of rating × importance. Based only on your entries.", color = Muted, fontSize = 13.sp)
            }
        }
    }.onFailure { Text(it.message ?: "Check the ratings.", color = Muted) }
    Text("This comparison lasts for this session.", color = Muted, fontSize = 12.sp)
    if (reset) AlertDialog(onDismissRequest = { reset = false }, title = { Text("Clear this comparison?") },
        confirmButton = { Button(onClick = { set(DecisionDraft()); reset = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { reset = false }) { Text("Cancel") } })
}
