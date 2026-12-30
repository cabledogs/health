package com.macrotrack.core

import kotlinx.serialization.Serializable

/**
 * Something one person sends another: a recipe, or a meal as it was eaten when [recipe] is false.
 * The server fills in [id], [from] and [at], so they can't be made up.
 */
@Serializable data class Shared(val idea: PlanIdea, val recipe: Boolean = true, val note: String = "", val id: Long = 0, val from: String = "", val at: Long = 0) {
    /** What to call it on the other phone, where "Dinner" alone would say little. */
    val title get() = if (recipe) idea.name else "${idea.name} from $from"
    /** Everything that says what's in it, for checking against foods to avoid. */
    val contents get() = listOf(idea.name) + idea.foods.map { it.name } + idea.items.map { it.food } + idea.uncounted + idea.page?.ingredients.orEmpty()
}

/** Does one thing, or nothing when all are empty, and always gets the current [FriendsState] back. [add] also accepts a request, and [remove] also declines one. */
@Serializable data class FriendsRequest(val find: String? = null, val add: String? = null, val remove: String? = null, val send: Shared? = null, val to: List<String> = emptyList(), val delete: Long? = null)

/** [requests] came from others and wait for an answer, and [asked] were sent to others. [found] answers a search. */
@Serializable data class FriendsState(val friends: List<String> = emptyList(), val requests: List<String> = emptyList(), val asked: List<String> = emptyList(), val inbox: List<Shared> = emptyList(), val found: List<String> = emptyList())
