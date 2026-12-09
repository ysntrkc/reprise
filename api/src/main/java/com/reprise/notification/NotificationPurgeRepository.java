package com.reprise.notification;

import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
class NotificationPurgeRepository {

  private final EntityManager entityManager;

  int deleteReminders(UUID userId) {
    return entityManager
        .createNativeQuery("DELETE FROM reminders WHERE user_id = :userId")
        .setParameter("userId", userId)
        .executeUpdate();
  }

  int deleteSubscriptions(UUID userId) {
    return entityManager
        .createNativeQuery("DELETE FROM push_subscriptions WHERE user_id = :userId")
        .setParameter("userId", userId)
        .executeUpdate();
  }
}
