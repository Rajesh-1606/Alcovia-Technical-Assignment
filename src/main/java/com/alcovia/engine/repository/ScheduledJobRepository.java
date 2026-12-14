package com.alcovia.engine.repository;

import com.alcovia.engine.model.ScheduledJob;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ScheduledJobRepository extends JpaRepository<ScheduledJob, UUID> {

    List<ScheduledJob> findTop50ByStatusAndRunAtLessThanEqualOrderByRunAtAsc(String status, Instant now);

    /** Claims one pending job; a second worker skips it instead of waiting (no double processing). */
    @Query(value = "SELECT * FROM scheduled_jobs WHERE id = :id AND status = 'PENDING' FOR UPDATE SKIP LOCKED",
            nativeQuery = true)
    Optional<ScheduledJob> lockPending(@Param("id") UUID id);

    List<ScheduledJob> findByStatusOrderByRunAtAsc(String status);
    List<ScheduledJob> findByStudentIdAndStatus(UUID studentId, String status);
    boolean existsByIdempotencyKey(String idempotencyKey);
}