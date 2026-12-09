package com.reprise.account;

import java.time.Instant;

/** The scheduled deletion timestamp as returned after a successful deletion request. */
record DeletionScheduleResponse(Instant deletionScheduledFor) {}
