package com.macrotrack.server

import com.macrotrack.core.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** [from] asked [to]. They're friends once [accepted]. */
@Serializable data class Link(val from: String, val to: String, val accepted: Boolean = false) {
    fun joins(a: String, b: String) = from == a && to == b || from == b && to == a
    fun has(who: String) = from == who || to == who
    fun other(who: String) = if (from == who) to else from
}
@Serializable data class FriendBook(val links: List<Link> = emptyList(), val inbox: Map<String, List<Shared>> = emptyMap(), val lastId: Long = 0)

/** Who is friends with whom and what they sent each other, in friends.json. Things only go between two people who both agreed. */
class Friends(folder: File, private val people: () -> Set<String>, private val clock: () -> Long = System::currentTimeMillis) {
    private val file = File(folder, "friends.json")
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized fun handle(me: String, r: FriendsRequest): FriendsState {
        val all = people()
        val saved = if (file.exists()) json.decodeFromString(FriendBook.serializer(), file.readText()) else FriendBook()
        // Whoever gets the username of a deleted account later mustn't find its friends and messages.
        var book = saved.copy(links = saved.links.filter { it.from in all && it.to in all }, inbox = saved.inbox.filterKeys { it in all })
        fun clean(name: String) = name.trim().lowercase()
        r.add?.let(::clean)?.let { who ->
            if (who == me) throw LookupException("That's your own username.")
            if (who !in all) throw LookupException("Nobody on your server is called $who.")
            val old = book.links.firstOrNull { it.joins(me, who) }
            book = when {
                old == null -> book.copy(links = book.links + Link(me, who))
                old.to == me -> book.copy(links = book.links - old + old.copy(accepted = true))
                else -> book
            }
        }
        r.remove?.let(::clean)?.let { who -> book = book.copy(links = book.links.filterNot { it.joins(me, who) }) }
        r.delete?.let { id -> book = book.copy(inbox = book.inbox + (me to book.inbox[me].orEmpty().filter { it.id != id })) }
        r.send?.let { s ->
            val to = r.to.map(::clean).distinct().ifEmpty { throw LookupException("Pick who to send it to.") }
            to.firstOrNull { who -> book.links.none { it.accepted && it.joins(me, who) } }?.let { throw LookupException("You and $it aren't friends yet.") }
            val sent = tidy(s).copy(id = maxOf(book.lastId + 1, clock()), from = me, at = clock())
            book = book.copy(lastId = sent.id, inbox = book.inbox + to.map { it to (listOf(sent) + book.inbox[it].orEmpty()).take(MAX_INBOX) })
        }
        if (book != saved) replaceFile(file, json.encodeToString(FriendBook.serializer(), book))

        val mine = book.links.filter { it.has(me) }
        val typed = r.find?.let(::clean).orEmpty()
        return FriendsState(
            friends = mine.filter { it.accepted }.map { it.other(me) }.sorted(),
            requests = mine.filter { !it.accepted && it.to == me }.map { it.from }, asked = mine.filter { !it.accepted && it.from == me }.map { it.to },
            inbox = book.inbox[me].orEmpty(),
            found = if (typed.length < 2) emptyList() else all.filter { it != me && typed in it }.sortedBy { !it.startsWith(typed) }.take(10),
        )
    }

    /** Keeps what's sent to a sensible size, and its links to ordinary web pages. */
    private fun tidy(s: Shared): Shared {
        fun String.cut(n: Int) = trim().take(n)
        fun web(link: String) = link.length <= 2000 && link.startsWith("https://")
        fun Double.sane(max: Double) = coerceIn(0.0, max)
        val i = s.idea
        if (i.foods.isEmpty() || i.name.isBlank()) throw LookupException("There's nothing to send.")
        if (i.foods.size > 60) throw LookupException("That has too many foods to send at once.")
        return Shared(PlanIdea(i.name.cut(120),
            i.foods.map { f -> Food(f.name.cut(200), f.serving.cut(100), f.perServing.let { m -> Macros(m.kcal.sane(20_000.0), m.carbs.sane(5000.0), m.fat.sane(5000.0), m.protein.sane(5000.0)) }, f.quantity.sane(1000.0), f.source.cut(200)) },
            i.steps.take(40).map { it.cut(600) }, uncounted = i.uncounted.take(60).map { it.cut(100) }, items = i.items.take(60).map { it.copy(food = it.food.cut(100), unit = it.unit?.cut(40)) },
            page = i.page?.takeIf { web(it.link) }?.let { p -> p.copy(site = p.site.cut(80), image = p.image?.takeIf(::web), ingredients = p.ingredients.take(80).map { it.cut(200) }) }),
            s.recipe, s.note.cut(300))
    }

    companion object { const val MAX_INBOX = 50 }
}
