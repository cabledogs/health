package com.macrotrack.core

/** A recipe site's photo of a dish like one of the built-in recipes. */
data class BookPicture(val site: String, val title: String, val link: String, val image: String) {
    companion object {
        val all: Map<String, BookPicture> by lazy {
            BookPicture::class.java.getResource("/recipe-pictures.txt")!!.readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }
                .associate { l -> l.split('|').let { it[0] to BookPicture(it[1], it[2], it[3], it[4]) } }
        }
        fun of(recipe: String) = all[recipe]
    }
}
