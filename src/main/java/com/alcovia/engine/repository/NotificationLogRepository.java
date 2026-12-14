package com.alcovia.engine.repository;

import com.alcovia.engine.model.NotificationLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NotificationLogRepository extends JpaRepository<NotificationLog, UUID> {
    List<NotificationLog> findByStudentIdOrderByCreatedAtDesc(UUID studentId);
    List<NotificationLog> findTop200ByOrderByCreatedAtDesc();
    List<NotificationLog> findTop200ByStatusOrderByCreatedAtDesc(String status);
    List<NotificationLog> findByStatusAndAcknowledgedFalseOrderByCreatedAtDesc(String status);
    List<NotificationLog> findTop100ByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(String status, Instant now);
    boolean existsByDedupKey(String dedupKey);
    long countByStatus(String status);

    @Query(value = "SELECT * FROM notification_logs WHERE id = :id AND status = 'QUEUED' FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    Optional<NotificationLog> lockQueued(@Param("id") UUID id);
}