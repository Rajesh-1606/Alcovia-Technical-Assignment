package com.alcovia.engine.repository;

import com.alcovia.engine.model.Student;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StudentRepository extends JpaRepository<Student, UUID> {
    Optional<Student> findByExternalEventId(String externalEventId);
    Optional<Student> findByOnboardingToken(String onboardingToken);
    Optional<Student> findByAppToken(String appToken);
    List<Student> findAllByOrderByCreatedAtDesc();

    // Row-locking lookups: serialise concurrent form submits / logins for the same student.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Student s where s.onboardingToken = :token")
    Optional<Student> lockByOnboardingToken(@Param("token") String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Student s where s.appToken = :token")
    Optional<Student> lockByAppToken(@Param("token") String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Student s where s.id = :id")
    Optional<Student> lockById(@Param("id") UUID id);
}