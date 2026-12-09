package com.reprise.routine;

/**
 * A share's stored status, plus {@link #EXPIRED}, which is never stored: a PENDING row past {@code
 * expires_at} is reported as EXPIRED on read (plan R3), and {@code chk_routine_shares_status} would
 * refuse it as a value.
 */
public enum RoutineShareStatus {
  PENDING,
  ACCEPTED,
  DECLINED,
  REVOKED,
  EXPIRED
}
