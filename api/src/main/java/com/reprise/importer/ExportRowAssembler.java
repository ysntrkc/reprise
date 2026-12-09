package com.reprise.importer;

import com.reprise.export.ExportColumn;
import com.reprise.session.SessionExerciseKind;
import com.reprise.session.SetType;
import com.reprise.session.dto.response.SessionExportRow;

/**
 * Turns one record's cells into a {@link SessionExportRow}.
 *
 * <p>This class holds one method and will only ever hold one: the record takes 38 components, so
 * the call that fans them out is longer than any method in this codebase is allowed to be. Keeping
 * it alone in its own file is what lets the {@code MethodLength} exemption in {@code
 * config/checkstyle/suppressions.xml} name a file that is that one call and nothing else.
 *
 * <p>Columns are addressed through {@link ExportColumn}, never by literal header strings, so the
 * table that decides what a column is called keeps one home. Argument ORDER here is the record's
 * component order, not {@code ExportColumn}'s declaration order -- they agree today and {@code
 * ExportColumnTest} holds them to the same size, but a component inserted in the middle of the
 * record must be inserted here too.
 *
 * <p>{@code targetSetReps} is the one component with no column: it is an array, which only the
 * archive JSON carries, so the JSON parser reads it and the CSV parser passes null.
 */
final class ExportRowAssembler {

  private ExportRowAssembler() {}

  static SessionExportRow assemble(RowCells c, String[] targetSetReps) {
    return new SessionExportRow(
        c.uuid(ExportColumn.SESSION_ID),
        c.uuid(ExportColumn.ROUTINE_ID),
        c.date(ExportColumn.PERFORMED_ON),
        c.text(ExportColumn.PLACE),
        c.statusText(),
        c.instant(ExportColumn.STARTED_AT),
        c.instant(ExportColumn.COMPLETED_AT),
        c.integer(ExportColumn.SESSION_DURATION_SECONDS),
        c.shortValue(ExportColumn.PERCEIVED_EFFORT),
        c.text(ExportColumn.SESSION_NOTE),
        c.uuid(ExportColumn.SESSION_EXERCISE_ID),
        c.shortValue(ExportColumn.ORDER_INDEX),
        c.uuid(ExportColumn.EXERCISE_ID),
        c.text(ExportColumn.EXERCISE_NAME),
        c.enumText(ExportColumn.KIND, SessionExerciseKind.class),
        c.bool(ExportColumn.IS_BODYWEIGHT),
        c.uuid(ExportColumn.SUPERSET_GROUP),
        c.text(ExportColumn.EXERCISE_NOTE),
        c.shortValue(ExportColumn.TARGET_SETS),
        c.shortValue(ExportColumn.TARGET_REPS),
        targetSetReps,
        c.decimal(ExportColumn.TARGET_WEIGHT_KG),
        c.integer(ExportColumn.TARGET_DURATION_SECONDS),
        c.shortValue(ExportColumn.TARGET_REST_SECONDS),
        c.uuid(ExportColumn.SET_ID),
        c.shortValue(ExportColumn.SET_INDEX),
        c.enumText(ExportColumn.SET_TYPE, SetType.class),
        c.shortValue(ExportColumn.REPS),
        c.text(ExportColumn.REPS_LABEL),
        c.decimal(ExportColumn.WEIGHT_KG),
        c.bool(ExportColumn.PER_SIDE),
        c.integer(ExportColumn.SET_DURATION_SECONDS),
        c.decimal(ExportColumn.DISTANCE_KM),
        c.shortValue(ExportColumn.RPM),
        c.decimal(ExportColumn.RIR),
        c.decimal(ExportColumn.RPE),
        c.shortValue(ExportColumn.REST_SECONDS),
        c.bool(ExportColumn.IS_COMPLETED),
        c.text(ExportColumn.SET_NOTE));
  }
}
