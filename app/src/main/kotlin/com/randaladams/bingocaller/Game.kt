package com.randaladams.bingocaller

import kotlin.random.Random

/** One 75-ball game: a shuffled deck and how far through it we are. */
class Game(val deck: List<Int> = (1..75).shuffled(Random.Default), count: Int = 0) {
    var count = count
        private set

    val called: List<Int> get() = deck.subList(0, count)
    val current: Int? get() = called.lastOrNull()
    val finished: Boolean get() = count == deck.size

    fun next(): Int? = if (finished) null else deck[count++]
    fun wasCalled(n: Int) = n in called

    fun save() = "$count:" + deck.joinToString(",")

    companion object {
        fun letter(n: Int) = "BINGO"[(n - 1) / 15].toString()
        fun label(n: Int) = "${letter(n)} $n"

        /** Restores a saved game, or returns null if the text is not a valid one. */
        fun load(text: String?): Game? {
            val parts = text?.split(":") ?: return null
            if (parts.size != 2) return null
            val count = parts[0].toIntOrNull() ?: return null
            val deck = parts[1].split(",").mapNotNull { it.toIntOrNull() }
            return if (deck.sorted() == (1..75).toList() && count in 0..75) Game(deck, count) else null
        }

        private val digits = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")

        /** What the caller says, for example "B, 14. B, one four." */
        fun phrase(n: Int, twice: Boolean): String {
            val first = "${letter(n)}, $n."
            if (!twice) return first
            return first + " ${letter(n)}, " + n.toString().map { digits[it - '0'] }.joinToString(" ") + "."
        }
    }
}
