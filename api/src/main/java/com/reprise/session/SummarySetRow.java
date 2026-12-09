package com.reprise.session;

import java.util.UUID;

/** Spring Data projection over the training summary's native set query. */
interface SummarySetRow {

  UUID getSessionId();

  UUID getExerciseId();

  String getKind();

  String getSetType();
}
