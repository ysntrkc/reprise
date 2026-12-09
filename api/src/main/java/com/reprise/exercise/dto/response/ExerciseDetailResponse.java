package com.reprise.exercise.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.reprise.exercise.ExerciseKind;
import com.reprise.exercise.ExerciseSource;

/**
 * One exercise in full.
 *
 * <p>{@code licenseCode}, {@code licenseAuthor} and {@code sourceUrl} are null for every non-WGER
 * row; the sync feed serialises this record, so attribution reaches the offline mirror.
 *
 * <p>{@code imagePaths} are stored relative names ({@code Barbell_Squat/0.jpg}), never URLs, so
 * offline data records no host; the PWA builds {@code /media/exercises/<name>}. Empty, never null.
 *
 * <p>{@code version} is not decoration: BR-07 makes {@code If-Match} mandatory on PATCH and DELETE,
 * and this response is the only place a client can learn the value it must send back.
 */
public record ExerciseDetailResponse(
    UUID id,
    String name,
    String force,
    String level,
    String mechanic,
    String equipment,
    String category,
    ExerciseKind defaultKind,
    List<String> primaryMuscles,
    List<String> secondaryMuscles,
    List<String> instructions,
    List<String> imagePaths,
    ExerciseSource source,
    UUID ownerId,
    String licenseCode,
    String licenseAuthor,
    String sourceUrl,
    int version,
    Instant updatedAt) {}
