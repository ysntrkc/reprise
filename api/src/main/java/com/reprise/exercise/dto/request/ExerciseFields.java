package com.reprise.exercise.dto.request;

import java.util.List;

import com.reprise.exercise.ExerciseKind;

/**
 * The fields a caller may set on a user-owned exercise. Both write requests carry them, so both
 * implement this and the service applies them in one place.
 *
 * <p>The alternative — a second overload, or building one request record out of the other — copies
 * nine values of which six are same-typed strings, and a crossed pair there is invisible: it
 * compiles, and it round-trips through the entity because the write and the read are wrong in the
 * same direction. {@code ExerciseMappingIT} documents that trap for the {@code @Column} names;
 * named accessors are how this end of it is avoided rather than tested for.
 */
public interface ExerciseFields {

  String name();

  String force();

  String level();

  String mechanic();

  String equipment();

  String category();

  List<String> primaryMuscles();

  List<String> secondaryMuscles();

  List<String> instructions();

  ExerciseKind defaultKind();
}
