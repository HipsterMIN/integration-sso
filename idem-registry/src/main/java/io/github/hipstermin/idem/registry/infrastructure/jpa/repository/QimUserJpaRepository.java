package io.github.hipstermin.idem.registry.infrastructure.jpa.repository;

import io.github.hipstermin.idem.registry.infrastructure.jpa.entity.QimUserJpaEntity;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Q-IM 사용자 Spring Data JPA Repository
 * — identifierHash 기반 조회는 auth_mean_mapping JOIN 필요
 *
 * [DB] NHN Cloud RDS for MariaDB (PoC: Docker MariaDB 11.x)
 */
public interface QimUserJpaRepository extends JpaRepository<QimUserJpaEntity, String> {

    /**
     * identifierHash 로 사용자 조회 (Q-Sign 인증 후 식별 단계)
     * auth_mean_mapping.identifier_hash → qim_user JOIN
     */
    @Query("""
        SELECT u FROM QimUserJpaEntity u
        JOIN u.authMeanMappings m
        WHERE m.identifierHash = :identifierHash
          AND m.status = 'ACTIVE'
        """)
    Optional<QimUserJpaEntity> findByIdentifierHash(@Param("identifierHash") String identifierHash);

    /**
     * WITHDRAWAL_SCHEDULED 상태이고 예약 일시가 지난 사용자 조회
     * (스케줄러 → processExpiredScheduledWithdrawals 용)
     */
    @Query("""
        SELECT u FROM QimUserJpaEntity u
        WHERE u.status = 'WITHDRAWAL_SCHEDULED'
          AND u.withdrawalScheduledAt <= :now
        """)
    List<QimUserJpaEntity> findExpiredScheduledWithdrawals(@Param("now") Instant now);

    /**
     * 사용자 상태 즉시 갱신 (탈퇴 처리용 — JPA flush 없이 직접 UPDATE)
     */
    @Modifying(clearAutomatically = true)
    @Query("""
        UPDATE QimUserJpaEntity u
        SET u.status            = :status,
            u.withdrawnAt       = :withdrawnAt,
            u.withdrawalReason  = :reason,
            u.withdrawalType    = :type,
            u.updatedAt         = :now,
            u.eventVersion      = u.eventVersion + 1
        WHERE u.qimUserId = :qimUserId
        """)
    int markWithdrawn(@Param("qimUserId")   String qimUserId,
                      @Param("status")      String status,
                      @Param("withdrawnAt") Instant withdrawnAt,
                      @Param("reason")      String reason,
                      @Param("type")        String type,
                      @Param("now")         Instant now);
}
