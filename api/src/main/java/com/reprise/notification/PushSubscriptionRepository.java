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

interface PushSubscriptionRepository extends JpaRepository<PushSubscription, UUID> {

  Optional<PushSubscription> findByEndpoint(String endpoint);

  Optional<PushSubscription> findByIdAndUserId(UUID id, UUID userId);

  List<PushSubscription> findByUserId(UUID userId);

  List<PushSubscription> findByUserIdOrderByCreatedAtAscIdAsc(UUID userId);

  // Bulk updates skip auditing, so updated_at is set by hand.
  @Modifying
  @Transactional
  @Query(
      "update PushSubscription s set s.lastSuccessAt = :now, s.updatedAt = :now where s.id = :id")
  int markSuccess(@Param("id") UUID id, @Param("now") Instant now);

  @Modifying
  @Transactional
  @Query(
      "update PushSubscription s set s.lastFailureAt = :now, s.updatedAt = :now where s.id = :id")
  int markFailure(@Param("id") UUID id, @Param("now") Instant now);
}
