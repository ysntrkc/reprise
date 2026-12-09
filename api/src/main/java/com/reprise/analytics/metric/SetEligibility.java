package com.reprise.analytics.metric;

import com.reprise.session.dto.response.SetEntry;

/**
 * The one eligibility rule every metric shares, in one place so that four implementations cannot
 * disagree about it.
 *
 * <p>{@code WARMUP} is excluded; {@code DROP} and {@code FAILURE} are not, both being real working
 * sets — the rule {@code LastValuesReader} already established for top sets. Everything else a
 * metric needs present is its own business, because the four disagree about it.
 *
 * <p>Public so that {@code PersonalRecordService} in the parent package can reuse the same rule
 * rather than duplicating it — a record must not disagree with a metric about what counts as a
 * working set.
 */
public final class SetEligibility {

  private static final String WARMUP = "WARMUP";

  private SetEligibility() {}

  public static boolean isWorking(SetEntry set) {
    return isWorking(set.setType());
  }

  public static boolean isWorking(String setType) {
    return !WARMUP.equals(setType);
  }
}
