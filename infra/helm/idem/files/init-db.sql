-- ──────────────────────────────────────────────────────────────────────────────
-- 통합인증 플랫폼 — PostgreSQL 스키마 네임스페이스 초기화
--
-- ⚠️  compose: postgres 컨테이너 최초 기동 시 1회만 실행됩니다 (docker-entrypoint-initdb.d — pg-data 볼륨이 비어있을 때만).
--     Helm:    pre-install/pre-upgrade Job 이 매번 실행합니다 (infra/helm/idem/files/init-db.sql — 사본, CI 가 대조).
--
-- [역할 제한]
--   스키마(네임스페이스) 생성만 담당합니다.
--   테이블·인덱스·시드 데이터는 각 서비스 Flyway 마이그레이션이 전담합니다:
--     · idem-hub/src/main/resources/db/migration/V*.sql
--     · idem-gate/src/main/resources/db/migration/V*.sql
--     · idem-tenant-sample/src/main/resources/db/migration/V*.sql
--     · idem-registry/src/main/resources/db/migration/postgresql/V*.sql (D1 부터 PostgreSQL)
--
-- [DB 구조] PostgreSQL 16 하나: idem_gate / idem_hub / idem_registry / idem_authz / agency_stub 스키마 (D1: MariaDB 제거, S9 PR-2 개명 5단계)
-- ──────────────────────────────────────────────────────────────────────────────

-- 앱 스키마 (2.0: 0.x 의 구 스키마를 옮기던 가드는 없어졌다 — 새 설치만 지원한다)
CREATE SCHEMA IF NOT EXISTS idem_gate;
CREATE SCHEMA IF NOT EXISTS idem_hub;
CREATE SCHEMA IF NOT EXISTS idem_registry;
CREATE SCHEMA IF NOT EXISTS idem_authz;

-- Agency-Stub 스키마
CREATE SCHEMA IF NOT EXISTS agency_stub;

