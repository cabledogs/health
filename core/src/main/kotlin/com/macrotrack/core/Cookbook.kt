package com.macrotrack.core

/** Common allergens and foods people leave out. [no] is matched against plain ingredient names. */
enum class Avoid(val label: String, internal val no: String) {
    GLUTEN("Gluten", "(?!.*corn tortilla)(?:.*\\b)?(?:bread(?:crumbs?)?|crumbs|(?:flour )?tortillas?|wraps?|pasta|penne|spaghetti|macaroni|lasagna|noodles?|buns?|rolls?|bagels?|toast|crackers?|flour|wheat|barley|couscous|granola|oats|oatmeal|soy sauce|croutons|pancakes?|waffles?|biscuits?|veggie burger|breaded|cornbread)"),
    DAIRY("Dairy", "(?:.*\\b)?(?:(?<!soy )(?<!almond )(?<!oat )(?<!coconut )milk|cheese|(?<!peanut )(?<!almond )(?<!cashew )butter|(?<!coconut )cream|yogurt|parmesan|mozzarella|cheddar|feta|ranch dressing|caesar dressing|whey|mashed potatoes)"),
    EGGS("Eggs", "(?:.*\\b)?(?:eggs?|mayonnaise|mayo|ranch dressing|caesar dressing|veggie burger)"),
    NUTS("Tree nuts", "(?:.*\\b)?(?:almonds?|walnuts?|pecans?|cashews?|pistachios?|hazelnuts?|granola|(?:mixed |tree )?nuts)"),
    PEANUTS("Peanuts", "(?:.*\\b)?(?:peanuts?|granola|mixed nuts)"),
    SOY("Soy", "(?:.*\\b)?(?:soy|tofu|edamame|tempeh|miso|veggie burger)"),
    FISH("Fish", "(?:.*\\b)?(?:fish|salmon|tuna|cod|tilapia|trout|catfish|grouper|anchov(?:y|ies)|caesar dressing)"),
    SHELLFISH("Shellfish", "(?:.*\\b)?(?:shrimp|crab|lobster|scallops?|clams?|oysters?|mussels?|crawfish)"),
    SESAME("Sesame", "(?:.*\\b)?(?:sesame|tahini|hummus)"),
    PORK("Pork", "(?:.*\\b)?(?:pork|(?<!turkey )bacon|ham|(?<!turkey )(?<!chicken )sausages?|chorizo|pepperoni|carnitas|baked beans)"),
    BEEF("Beef", "(?:.*\\b)?(?:beef|steak|hamburger|veal)(?! bun)");
}

/** What someone won't eat: [kinds], and [words] such as "mushrooms, cilantro". */
@kotlinx.serialization.Serializable
data class Avoided(val kinds: Set<Avoid> = emptySet(), val words: String = "") {
    private val own get() = words.lowercase().split(Regex("[,;\n]|\\band\\b")).map { it.trim() }.filter { it.length > 1 }
    val isEmpty get() = kinds.isEmpty() && own.isEmpty()
    fun forbids(foods: List<String>) = foods.map { it.lowercase() }.any { f ->
        kinds.any { Regex("(?:${it.no})\\b").matchesAt(f, 0) } || own.any { w -> Regex("\\b${Regex.escape(w.removeSuffix("s"))}(?:e?s)?\\b").containsMatchIn(f) }
    }
    fun inWords() = (kinds.map { it.label.lowercase() } + own).joinToString()
}

/** A recipe from the built-in cookbook. [keeps] is in days, zero for what should be eaten right away. */
class BookRecipe(val name: String, val meals: Set<Int>, val cuisine: String, val minutes: Int, val keeps: Int, val freezes: Boolean, val items: List<SpokenItem>, val steps: List<String>) {
    /** One serving with USDA's numbers. */
    val idea by lazy { MealPlan.idea(name, items, steps) }
    val foodNames get() = items.map { it.food }
}

object Cookbook {
    /** The order of the meals in the diary. */
    val MEALS = listOf("Breakfast", "Lunch", "Dinner", "Snacks")

    val all: List<BookRecipe> by lazy {
        Cookbook::class.java.getResourceAsStream("/recipes.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l ->
            val c = l.split('|')
            BookRecipe(c[0], c[1].map { "BLDS".indexOf(it) }.toSet(), c[2], c[3].toInt(), c[4].toInt(), c[5] == "f",
                c[6].split(';').map { i -> i.trim().split(' ', limit = 3).let { (n, unit, food) -> SpokenItem(n.toDouble(), unit.takeIf { it != "each" }, food) } }, c[7].split(';').map { it.trim() })
        }
    }

    val cuisines by lazy { all.map { it.cuisine }.distinct().sorted() }

    fun allowed(r: BookRecipe, diet: Diet, avoid: Avoided) = allowed(r.foodNames, r.idea.total, diet, avoid)

    /** [t] is one serving. */
    fun allowed(foods: List<String>, t: Macros, diet: Diet, avoid: Avoided): Boolean = !diet.forbids(foods) && !avoid.forbids(foods) && run {
        // The rules above only know foods, and these diets are about amounts.
        when (diet) {
            Diet.KETO -> t.carbs * 4 <= t.kcal * 0.22 && t.carbs <= 22
            Diet.LOW_CARB -> t.carbs * 4 <= t.kcal * 0.35 && t.carbs <= 45
            Diet.LOW_FAT -> t.fat * 9 <= t.kcal * 0.36
            Diet.HIGH_PROTEIN -> t.protein * 4 >= t.kcal * 0.2
            Diet.MEDITERRANEAN -> !red.containsMatchIn(foods.joinToString().lowercase())
            Diet.DASH -> !salty.containsMatchIn(foods.joinToString().lowercase())
            else -> true
        }
    }

    private val red = Regex("\\b(?:bacon|(?:smoked|turkey) sausage|beef|pork|bbq sauce)\\b")
    private val salty = Regex("\\b(?:bacon|(?:smoked|turkey) sausage|pulled pork|bbq sauce|smoked salmon|soy sauce|ranch dressing|caesar dressing)\\b")

    /** The words of a search that a recipe has to have. */
    internal fun words(text: String) = text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 1 && it !in setOf("with", "and", "the", "recipe", "recipes") }.map { if (it.length > 3) it.removeSuffix("s") else it }

    /** Recipes with every word of [text] in their name, ingredients or cuisine. */
    fun find(text: String, diet: Diet = Diet.BALANCED, avoid: Avoided = Avoided(), meal: Int? = null, cuisine: String? = null, quick: Boolean = false): List<BookRecipe> {
        val words = words(text)
        return all.filter { r ->
            val inIt = (listOf(r.name, r.cuisine) + r.foodNames).joinToString(" ").lowercase()
            (meal == null || meal in r.meals) && (cuisine == null || r.cuisine == cuisine) && (!quick || r.minutes <= 20) && words.all { it in inIt } && allowed(r, diet, avoid)
        }
    }
}
