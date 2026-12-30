package com.macrotrack.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.macrotrack.core.*
import kotlinx.coroutines.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Friends on the same home server, and the recipes and meals they send each other. */
class Friends(private val m: AppModel, private val prefs: Prefs, private val scope: CoroutineScope, private val ask: (FriendsRequest) -> FriendsState) {
    /** Null until the server has answered. */
    var state by mutableStateOf<FriendsState?>(null); private set
    var busy by mutableStateOf(false); private set
    /** Why the last request failed, for the Friends page. */
    var problem by mutableStateOf<String?>(null); private set
    var text by mutableStateOf("")
    /** The name last searched for, or null before any search. */
    var searched by mutableStateOf<String?>(null); private set
    /** What's about to be sent, while its window is open. */
    var sending by mutableStateOf<Shared?>(null)
    private var seen by mutableStateOf(prefs.seenShared)
    private var checked = 0L
    internal var askForTest: ((FriendsRequest) -> FriendsState)? = null
    val ready get() = m.hasServer || askForTest != null

    val news get() = state?.inbox.orEmpty().filter { it.id > seen }
    fun sawAll() { state?.inbox?.maxOfOrNull { it.id }?.let { if (it > seen) { seen = it; prefs.seenShared = it } } }

    /** Looks for news quietly when the app is opened, at most once a minute. */
    fun check() {
        val now = System.currentTimeMillis()
        if (!ready || now - checked < 60_000) return
        checked = now; go(FriendsRequest(find = searched), quiet = true)
    }
    fun load() = go(FriendsRequest(find = searched))
    fun search() { val t = text.trim(); if (t.length < 2) m.message = "Type at least 2 letters of the username." else go(FriendsRequest(find = t)) { searched = t } }
    fun add(who: String) = go(FriendsRequest(add = who, find = searched)) { s -> m.message = if (who in s.friends) "You and $who are friends now" else "Asked $who to be friends" }
    fun remove(who: String) = go(FriendsRequest(remove = who, find = searched))
    fun delete(s: Shared) = go(FriendsRequest(delete = s.id, find = searched))

    /** Opens the window to pick friends. */
    fun send(i: PlanIdea, recipe: Boolean = true) {
        if (!ready) { m.message = "Sign in to your home server under Goals to send things to friends."; return }
        problem = null; sending = Shared(i, recipe); if (state == null) load()
    }
    fun send(s: Shared, to: List<String>) = go(FriendsRequest(send = s, to = to, find = searched)) { sending = null; m.message = "Sent to ${to.joinToString(" and ")}" }

    /** Called when someone signs in or out, since this belongs to the account. */
    fun forget() { state = null; problem = null; searched = null; text = ""; sending = null; checked = 0; seen = 0; prefs.seenShared = 0 }

    private fun go(r: FriendsRequest, quiet: Boolean = false, then: (FriendsState) -> Unit = {}) {
        if (!ready || busy && !quiet) return
        if (!quiet) { busy = true; problem = null }
        val user = m.serverUser
        scope.launch {
            var failed: String? = null
            try {
                val s = withContext(Dispatchers.IO) { (askForTest ?: ask)(r) }
                if (user == m.serverUser && ready) { state = s; then(s) }
            } catch (e: CancellationException) { throw e }
            catch (e: ServerDownException) { failed = "Your server didn't answer. Try again shortly." }
            catch (e: LookupException) { failed = if (e.message == ServerClient.OLD_SERVER) "Your home server needs its update before friends work." else e.message }
            if (!quiet) { busy = false; problem = failed }
        }
    }
}

private fun sentAt(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().let { d -> (if (d == LocalDate.now()) "today" else dayName(d)) + ", " + clock(ms) }

/** On Today: requests to answer and things that just came in. */
@Composable
internal fun FriendNews(m: AppModel) {
    val f = m.friends; val new = f.news; val requests = f.state?.requests.orEmpty()
    if (new.isEmpty() && requests.isEmpty()) return
    Panel {
        if (requests.isNotEmpty()) Text("${requests.joinToString(" and ")} ${if (requests.size == 1) "wants" else "want"} to be friends", fontWeight = FontWeight.Medium)
        new.take(3).forEach { Text("${it.from} sent you ${if (it.recipe) it.idea.name else "a meal: ${it.idea.name.lowercase()}"}", fontWeight = FontWeight.Medium) }
        if (new.size > 3) Muted("and ${new.size - 3} more")
        Button({ m.go(Tab.FRIENDS) }) { Text("Open") }
    }
}

@Composable
fun FriendsScreen(m: AppModel) = Page("Friends") {
    val f = m.friends
    BackToToday(m)
    if (!f.ready) {
        Text("Friends work through your home server. Sign in with your username there first.")
        Button({ m.go(Tab.GOALS) }) { Text("Go to sign-in") }
        return@Page
    }
    LaunchedEffect(m.serverUser) { f.load() }
    // What's on screen counts as seen once the page is left.
    DisposableEffect(Unit) { onDispose { f.sawAll() } }
    val s = f.state
    if (f.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    f.problem?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(f::load) { Text("Try again") } }

    s?.requests?.forEach { who ->
        Panel {
            Text("$who wants to be friends", fontWeight = FontWeight.Medium); Muted("Friends can send each other recipes and meals. They can't see your diary.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ f.add(who) }, enabled = !f.busy) { Text("Accept") }; TextButton({ f.remove(who) }, enabled = !f.busy) { Text("Decline") } }
        }
    }

    OutlinedTextField(f.text, { f.text = it }, Modifier.fillMaxWidth(), label = { Text("Find someone by username") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { f.search() }),
        trailingIcon = { IconButton(f::search, enabled = !f.busy) { Icon(Icons.Default.Search, "Search for people") } })
    if (s != null && f.searched != null) {
        if (s.found.isEmpty()) Text("Nobody on your server has \"${f.searched}\" in their username.")
        s.found.forEach { who -> Person(who) {
            when (who) {
                in s.friends -> Muted("Friends"); in s.asked -> Muted("Asked")
                in s.requests -> TextButton({ f.add(who) }, enabled = !f.busy) { Text("Accept") }
                else -> Button({ f.add(who) }, enabled = !f.busy) { Text("Add") }
            }
        } }
    }
    if (m.serverUser.isNotBlank()) Muted("Your username is ${m.serverUser}. You can find anyone with an account on the same home server.")

    if (s == null) return@Page
    if (s.inbox.isNotEmpty()) { Heading("Sent to you"); s.inbox.forEach { SharedCard(m, it) } }
    Heading("Your friends")
    if (s.friends.isEmpty()) Muted("Nobody yet. Search for a username above.")
    var leaving by remember { mutableStateOf<String?>(null) }
    s.friends.forEach { who -> Person(who) { TextButton({ leaving = who }) { Text("Remove") } } }
    s.asked.forEach { who -> Person(who, "Hasn't answered yet") { TextButton({ f.remove(who) }, enabled = !f.busy) { Text("Take back") } } }
    if (s.friends.isNotEmpty()) Muted("To send something, open a recipe in the meal planner and tap Send, or tap the arrow beside a meal on Today.")
    leaving?.let { who ->
        AlertDialog({ leaving = null }, title = { Text("Remove $who?") }, text = { Text("You won't be able to send each other things until one of you asks again.") },
            confirmButton = { TextButton({ f.remove(who); leaving = null }) { Text("Remove") } }, dismissButton = { TextButton({ leaving = null }) { Text("Cancel") } })
    }
}

@Composable
private fun Person(name: String, detail: String? = null, action: @Composable () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(name, fontWeight = FontWeight.Medium); detail?.let { Muted(it) } }
    action()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SharedCard(m: AppModel, s: Shared) = key(s.id) {
    var open by rememberSaveable { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    // Saved under a name that still says whose it was.
    val idea = s.idea.copy(name = s.title)
    val kept = m.keptIdeas.any { it.name == idea.name }
    Panel {
        if (open) BigPicture(s.idea)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).clickable(onClickLabel = if (open) "Hide" else "Show") { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                if (!open) Thumb(s.idea)
                Column {
                    Text(s.idea.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Muted("From ${s.from}, ${sentAt(s.at)}")
                    Text(s.idea.total.inWords())
                }
            }
            IconButton({ m.friends.delete(s) }) { Icon(Icons.Default.Close, "Delete ${s.idea.name} from ${s.from}") }
        }
        if (s.note.isNotBlank()) Text("\"${s.note}\"")
        if (m.planner.avoided.forbids(s.contents)) Text("Has something you avoid", color = MaterialTheme.colorScheme.error)
        if (open) if (s.recipe) RecipeBody(s.idea) else s.idea.foods.forEach { x -> FoodRow(x.name, "${x.quantity.show()} × ${x.serving}", x.total) }
        if (open && s.idea.uncounted.isNotEmpty()) Muted("Not counted: ${s.idea.uncounted.joinToString()}")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ m.useShared(s.idea) }) { Text("Log it") }
            TextButton({ m.keepIdea(idea) }) { Text(if (kept) "Saved" else "Save") }
            TextButton({ adding = true }) { Text("Add to plan") }
        }
    }
    if (adding) AddToPlan(m, idea, null) { adding = false }
}

/** Picks who gets [Friends.sending], over whatever page it was started from. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SendToFriend(m: AppModel) {
    val f = m.friends; val s = f.sending ?: return
    val friends = f.state?.friends
    var to by remember { mutableStateOf(emptySet<String>()) }
    var note by rememberSaveable { mutableStateOf("") }
    // With a single friend there's nothing to pick.
    LaunchedEffect(friends) { friends?.singleOrNull()?.let { to = setOf(it) } }
    BackHandler { f.sending = null }
    Surface(Modifier.fillMaxSize()) { Box(Modifier.safeDrawingPadding().imePadding()) { Page("Send to a friend") {
        Text(s.idea.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(s.idea.total.inWords())
        if (!s.recipe) Muted(s.idea.foods.joinToString { it.name })
        when {
            friends == null -> if (f.busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else { Text(f.problem ?: "Your server didn't answer.", color = MaterialTheme.colorScheme.error); TextButton(f::load) { Text("Try again") } }
            friends.isEmpty() -> { Text("You don't have any friends here yet. Find them by username first."); Button({ f.sending = null; m.recipeSite = null; m.overlay = null; m.go(Tab.FRIENDS) }) { Text("Find friends") } }
            else -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { friends.forEach { who -> FilterChip(who in to, { to = if (who in to) to - who else to + who }, { Text(who) }) } }
                OutlinedTextField(note, { note = it.take(300) }, Modifier.fillMaxWidth(), label = { Text("Message, if you like") }, maxLines = 4, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
                Muted(if (s.recipe) "Sends this recipe and its macros." else "Sends these foods and their macros, not the rest of your diary.")
                f.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button({ f.send(s.copy(note = note.trim()), to.filter { it in friends }) }, Modifier.fillMaxWidth(), enabled = to.isNotEmpty() && !f.busy) { Text(if (f.busy) "Sending" else "Send") }
            }
        }
        TextButton({ f.sending = null }) { Text("Cancel") }
    } } }
}
