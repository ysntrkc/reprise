package com.reprise.core.balance

/** The fixed catalogue vocabulary used to determine which muscles received no training. */
val CANONICAL_MUSCLES =
    listOf(
        "abdominals",
        "abductors",
        "adductors",
        "biceps",
        "calves",
        "chest",
        "forearms",
        "glutes",
        "hamstrings",
        "lats",
        "lower back",
        "middle back",
        "neck",
        "quadriceps",
        "shoulders",
        "traps",
        "triceps",
    )

fun muscleLabel(name: String): String = name.replaceFirstChar { it.uppercase() }
