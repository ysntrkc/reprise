package com.reprise.exercise;

import java.util.List;

/** Stored primary and secondary muscle names, without normalization. */
public record ExerciseMuscles(List<String> primary, List<String> secondary) {}
