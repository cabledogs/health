package com.macrotrack.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.macrotrack.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun Food.line() = (if (quantity != 1.0) "${quantity.show()} × " else "") + name + (if (note == "Estimated") " (estimated)" else "")

/** One usual order and its higher-protein version. Tapping it shows how to order. */
@Composable
internal fun SwapCard(s: OrderSwap, startOpen: Boolean = false, onLog: () -> Unit) = key(s.place, s.name) {
    var open by rememberSaveable { mutableStateOf(startOpen) }
    Panel {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide" else "Show how to order") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Muted("Usual: ${s.before.kcal.roundToInt()} cal, ${s.before.protein.roundToInt()} g protein")
                Text("This way: ${s.after.kcal.roundToInt()} cal, ${s.after.protein.roundToInt()} g protein", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            }
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
        }
        if (open) {
            Text("How to order", fontWeight = FontWeight.Medium)
            s.say.forEach { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Text("•"); Text(it) } }
            Text("What you get", fontWeight = FontWeight.Medium)
            s.better.forEach { f -> Muted("${f.line()}: ${f.total.kcal.roundToInt()} cal, ${f.total.protein.roundToInt()} g protein") }
            Muted(if (s.typical) "Based on usual restaurant portions and ${s.source}. This restaurant's own numbers will differ." else (if (s.estimated) "The estimated parts aren't published by the restaurant. " else "") + "Numbers from ${s.source}. Menus vary by location.")
            Button(onLog) { Text("Log it") }
        }
    }
}

/** Shown as soon as a restaurant is typed, since it needs no lookup. */
@Composable
internal fun OrderSwaps(m: AppModel, restaurant: String) {
    val name = restaurant.trim()
    if (name.length < 3) return
    val own = remember(name) { Swaps.at(name) }
    // Chains without swaps have their own numbers, so typical ones would only confuse.
    if (own.isEmpty() && remember(name) { LocalFoods.menu(name).isNotEmpty() }) return
    // A search for a place that isn't on file asks what they serve, and the answer goes on the end of its name.
    val looked = m.restaurant?.takeIf { it.name.startsWith(name, true) }
    var chosen by rememberSaveable(name) { mutableStateOf<String?>(null) }
    val picked = chosen ?: remember(name, looked?.name) { Swaps.kindOf(name) ?: looked?.let { Swaps.kindOf(it.name) } }
    val asking = looked?.unknown == true
    if (own.isEmpty() && picked == null && asking) return
    var all by rememberSaveable(name) { mutableStateOf(false) }
    Heading("More protein, fewer calories")
    if (own.isEmpty()) {
        Muted(if (picked == null) "What kind of food do they serve?" else "Usual swaps for this kind of food. The numbers are typical, not this restaurant's own.")
        if (!asking) Choices(Swaps.kinds, picked, { it ?: "" }) { chosen = it }
    }
    val swaps = own.ifEmpty { picked?.let(Swaps::ofKind).orEmpty() }
    swaps.take(if (all) swaps.size else 3).forEach { s -> SwapCard(s) { m.useSwap(s) } }
    if (!all && swaps.size > 3) TextButton({ all = true }) { Text("Show ${swaps.size - 3} more") }
}

/** What the sides at a restaurant can be swapped for. */
internal class SideHelp(val byDish: Map<Food, List<SideSwap>> = emptyMap(), val heavy: Food? = null, val lighter: List<Food> = emptyList())

@Composable
internal fun sideHelp(r: RestaurantState): SideHelp = produceState(SideHelp(), r.name, r.results) {
    value = withContext(Dispatchers.Default) {
        val dishes = r.results.map { it.food }
        val saved = LocalFoods.menu(r.name)
        val menu = (dishes + saved).distinctBy { it.name.lowercase() }
        val sitDown = saved.isEmpty() || !Combos.has(menu)
        val by = dishes.take(60).associateWith { Swaps.sides(it, menu, sitDown) }.filterValues { it.isNotEmpty() }
        val heavy = Swaps.heavier(menu)
        SideHelp(by, heavy, if (dishes.isEmpty()) emptyList() else Swaps.lighter(menu, sitDown).filter { heavy == null || it.total.kcal + 50 <= heavy.total.kcal })
    }
}.value

/** Offers lighter sides for a dish that comes with a heavy one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SideSwaps(m: AppModel, swaps: List<SideSwap>) {
    val side = swaps.firstOrNull()?.side ?: return
    Muted("Comes with ${side.name.lowercase()}, about ${side.total.kcal.roundToInt()} cal. Ask for one of these instead:")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        swaps.take(3).forEach { s -> AssistChip({ m.open(s.swapped) }, { Text("${s.other.name}, saves ${s.saves.roundToInt()} cal") }) }
    }
}

/** For dishes whose menu doesn't say what comes with them. */
@Composable
internal fun LighterSides(m: AppModel, h: SideHelp) {
    if (h.lighter.isEmpty()) return
    Heading("If your meal comes with a side")
    val typical = h.lighter.all { it.note == "Typical numbers" }
    Muted(when {
        h.heavy != null -> "Ask for one of these in place of ${h.heavy.name.lowercase()} (${h.heavy.total.kcal.roundToInt()} cal)."
        typical -> "Most places will swap fries or potatoes for one of these. The numbers are typical, not this restaurant's own."
        else -> "The lighter sides on this menu:"
    })
    h.lighter.forEach { f -> FoodRow(f.name, f.serving, f.total) { TextButton({ m.open(f) }) { Text("Add") } } }
}
