package com.tripplanner.push;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface PushSubscriptionRepository extends JpaRepository<PushSubscription, Long> {

    Optional<PushSubscription> findByEndpointHash(String endpointHash);

    List<PushSubscription> findByUserIdOrderByLastSeenAtDesc(Long userId);

    Optional<PushSubscription> findByIdAndUserId(Long id, Long userId);

    @Transactional
    @Modifying
    @Query("DELETE FROM PushSubscription s WHERE s.userId = :userId")
    int deleteAllOfUser(@Param("userId") Long userId);

    @Transactional
    @Modifying
    @Query("UPDATE PushSubscription s SET s.lastSuccessAt = :now, s.failureCount = 0 WHERE s.id = :id")
    int markSuccess(@Param("id") Long id, @Param("now") java.time.Instant now);
}
