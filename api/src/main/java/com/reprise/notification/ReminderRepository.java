package com.reprise.notification;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

interface ReminderRepository extends JpaRepository<Reminder, UUID> {

  List<Reminder> findByUserIdOrderByCreatedAt(UUID userId);

  Optional<Reminder> findByIdAndUserId(UUID id, UUID userId);

  boolean existsByUserId(UUID userId);

  /** Switched-on reminders of accounts that are not waiting to be deleted. */
  @Query(
      value =
          "select r.* from reminders r where r.is_enabled and not exists"
              + " (select 1 from users u where u.id = r.user_id"
              + " and u.deletion_requested_at is not null)",
      nativeQuery = true)
  List<Reminder> findSendable();

  /**
   * Claims an occurrence only while the selected schedule is unchanged and eligible. It leaves
   * {@code updated_at} alone on purpose: the schedule treats that column as "saved at" and skips
   * occurrences before it, so a claim must not look like an edit.
   */
  @Modifying
  @Transactional
  @Query(
      value =
          "update reminders r set last_sent_at = :occurrence where r.id = :id"
              + " and r.is_enabled and r.updated_at = :selectedUpdatedAt"
              + " and (r.last_sent_at is null or r.last_sent_at < :occurrence)"
              + " and not exists (select 1 from users u where u.id = r.user_id"
              + " and u.deletion_requested_at is not null)",
      nativeQuery = true)
  int claim(
      @Param("id") UUID id,
      @Param("occurrence") Instant occurrence,
      @Param("selectedUpdatedAt") Instant selectedUpdatedAt);
}
