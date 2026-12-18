# Audit Logging System - Implementation Summary

## Overview

A comprehensive event audit logging system has been implemented across all Ezkey APIs to support security monitoring, forensic analysis, and operator-visible audit.

## Related specifications

- **[Admin recovery funnel + audit](../ADMIN_UI_RECOVERY.md)** (§ Audit) — living summary; structured
  `event_details` built by `org.ezkey.admin.audit.RecoveryAuditDetails` (fingerprint correlation,
  no secrets in audit).

## What Has Been Implemented

### ✅ Database Infrastructure

**File:** `ezkey-core/src/main/resources/db/migration/V6__create_audit_log.sql`

- Created `ezkey_audit_log` table with comprehensive event tracking
- Captures event type, action, status, API identification, and network information
- Stores references to related entities (admin, integration, enrollment, auth_attempt, tenant)
- Optimized indexes for common query patterns (event type, status, IP address, date ranges)
- Support for event details and error messages for forensic analysis
- All foreign keys set to `ON DELETE SET NULL` to preserve audit trail

### ✅ Core Entities and Services

Features:
- Builder pattern for easy audit log creation
- Transaction safety using `REQUIRES_NEW` propagation
- Never blocks main operations
- Custom repository queries with filtering support

### ✅ Event Classification

Event Types: ADMIN_LOGIN, ADMIN_LOGOUT, ADMIN_RECOVERY_USE, ADMIN_RECOVERY_ENROLLMENT_RESET, ENROLLMENT_CREATED, ENROLLMENT_DELETED, ENROLLMENT_BIND, ENROLLMENT_VERIFY, AUTH_ATTEMPT_CREATED, AUTH_ATTEMPT_PENDING, AUTH_ATTEMPT_RESPOND, SYSTEM_ERROR

Event Statuses: SUCCESS, FAILURE, ERROR

API Names: ADMIN_API, AUTH_API

### ✅ IP Address and User Agent Extraction

Extracts IP addresses from trusted headers in priority order:
1. CF-Connecting-IP (Cloudflare)
2. X-Forwarded-For (standard proxy header)
3. X-Real-IP (nginx proxy header)
4. Remote address (direct connection)

### ✅ Admin API Audit Coverage

All critical admin operations are now audited:
- Authentication: Login attempts (success/failure), logout, password recovery
- Enrollments: Creation, deletion with integration tracking
- Auth Attempts: Creation with challenge requirements

**Audit order for a mutation (#1825).** A `SUCCESS` event is written after the mutation committed, never before. The audit write runs in its own transaction and is fail-open (absorbed, logged at `ERROR`, `AUDIT_WRITE_FAILED` alert), and the table is append-only and HMAC-sealed, so an event written first cannot be corrected when the mutation then fails. A failure after the business guards passed writes a `FAILURE` event; a guard refusal of an enrollment delete (own enrollment 403, admin-linked 409, authentication history 409) writes the same `FAILURE` (`enrollment_deletion_failed`), linked to the live enrollment, with the guard's fixed message and the admin's `reason` (#1827; decision: all three are audited, so the same refusal leaves the same trace whichever check finds it; no rate limit, the endpoint is admin-only and needs a justification). For a successful delete, the event leaves `enrollment_id` empty (the row is gone and the foreign key would refuse the insert) and carries the id in `eventDetails`, as `IntegrationController.delete` does. Evidence: `EnrollmentDeletePostgresTest`.

**Self-revocation and self-deactivation (#1907).** After the access check, the same lockout guard protects both operations. Each refusal attempts one sealed `FAILURE` on the live enrollment with its integration, resolved tenant, acting admin, fixed guard message and supplied reason (optional for deactivation). Revoke uses `ENROLLMENT_REVOKED` / `enrollment_revocation_failed`. Deactivate uses `ENROLLMENT_DEACTIVATED` / `enrollment_deactivation_failed`. The independent audit transaction survives rollback. An audit outage remains observable as above and the refusal still returns 403. Neither operation reaches the mutation or its `SUCCESS`. No new rate limit applies.

Other enrollment paths reviewed for #1907 (recommendations only)

| Path | Current behavior and decision |
| --- | --- |
| Admin recovery reset | Keep existing coverage. Rate limits, invalid credentials, ownership and invalid requests already produce `FAILURE`, unexpected errors produce `ERROR`. A second write would duplicate evidence. |
| Bulk revoke | Recommend one integration-level failure for the system integration guard in a separate change because it blocks mass lockout. Keep self skips in the summary because the batch can still succeed. |
| Bulk deactivate | Same mass lockout risk and silent system guard as bulk revoke. Recommend one failure per refused request and keep individual skips in the summary. |
| Bulk reactivate | Keep the eligible-row filter. No matching inactive verified rows is a normal no-op. |
| Reactivate | Keep already-active no-ops silent. Consider auditing revoked or unverified state conflicts together with deactivation if operators need evidence of stale requests. |
| Deactivate | Keep already-inactive no-ops silent. Defer the revoked-state conflict for the same reason. The self guard above runs first. |
| Admin first activation | Keep existing authentication and state failure events. These protect onboarding and do not represent an enrollment mutation. |
| Admin account activation and deactivation | Keep existing missing-admin and deactivation guard failures. Review early role denials separately as authorization events. Idempotent calls change no state. |
| Access denied or missing target | Keep separate from self-refusals. An inaccessible or absent target cannot safely supply a tenant-scoped enrollment link. |

### ✅ Auth API Audit Coverage

Mobile device operations are tracked:
- Enrollment Operations: Device binding (success/failure), verification with activation
- Authentication Flow: Pending request retrieval (when found), user responses with approval/denial tracking

### ✅ Query and Reporting API

Endpoint: `GET /api/v1/audit-logs`

Features:
- Paginated audit log retrieval (max 100 per page)
- Multiple filter options: event type, status, API name, enrollment ID, admin ID
- OpenAPI documentation included

### ✅ Automated Lifecycle Purge

- Scheduled purge job runs daily at 2 AM by default (configurable)
- Physical deletion remains gated by checkpoint lifecycle state, not age-only cleanup
- Default policy horizon uses a 90-day active retention period with a 30-day purge delay

### ✅ Configuration Properties

```properties
ezkey.audit.archive.retention-period=P90D
ezkey.audit.archive.purge-delay=P30D
ezkey.audit.archive.purge.enabled=true
ezkey.audit.archive.purge.cron=0 0 2 * * ?
```

## What Remains To Be Implemented

### ⏳ Demo Application Integration

Tasks:
1. Create new "Audit Logs" section in main navigation
2. Design neo-brutalism styled UI
3. Implement audit log listing with status badges
4. Add search/filter functionality
5. Display event details

### ⏳ Comprehensive Tests

Test Types Needed:
1. Unit Tests: AuditLogService, cleanup scheduler, helper utilities
2. Integration Tests: Controllers, repositories, cleanup job
3. End-to-End Tests: Complete flows with audit verification

### ⏳ Documentation Updates

Files to Update:
- `README.md` - Add audit logging section
- `docs/ARCHITECTURE.md` - Add audit system architecture
- Create comprehensive audit logging guide

## Usage Examples

### Creating an Audit Log Entry

```java
auditLogService.log(AuditLog.builder()
    .eventType(EventType.ADMIN_LOGIN)
    .eventAction("login_success")
    .eventStatus(EventStatus.SUCCESS)
    .apiName(ApiName.ADMIN_API)
    .ipAddress(clientIp)
    .userAgent(userAgent)
    .adminId(adminId)
    .eventDetails("Username: " + username)
    .build());
```

### Querying Audit Logs via API

```bash
# Get all audit logs (paginated)
GET /api/v1/audit-logs?page=0&size=20

# Filter by event type
GET /api/v1/audit-logs?eventType=ADMIN_LOGIN&page=0&size=20

# Filter by status
GET /api/v1/audit-logs?eventStatus=FAILURE&page=0&size=20

# Combined filters
GET /api/v1/audit-logs?eventType=ENROLLMENT_BIND&eventStatus=SUCCESS&apiName=AUTH_API&page=0&size=20
```

### Querying Audit Logs via SQL

```sql
-- Get failed login attempts from specific IP
SELECT * FROM ezkey_audit_log 
WHERE event_type = 'ADMIN_LOGIN' 
  AND event_status = 'FAILURE'
  AND ip_address = '192.168.1.100'
ORDER BY created_at DESC;

-- Get all enrollment operations for a specific integration
SELECT * FROM ezkey_audit_log 
WHERE integration_id = 1
  AND event_type IN ('ENROLLMENT_CREATED', 'ENROLLMENT_DELETED', 'ENROLLMENT_BIND', 'ENROLLMENT_VERIFY')
ORDER BY created_at DESC;

-- Get authentication activity summary by day
SELECT 
    DATE(created_at) as audit_date,
    event_type,
    event_status,
    COUNT(*) as event_count
FROM ezkey_audit_log
WHERE event_type LIKE 'AUTH_ATTEMPT%'
  AND created_at >= NOW() - INTERVAL '30 days'
GROUP BY DATE(created_at), event_type, event_status
ORDER BY audit_date DESC, event_type;
```

## Security Considerations

1. IP addresses handled according to privacy regulations
2. No sensitive data (passwords, tokens) logged
3. Audit log query endpoint protected by authentication
4. Append-only logs (except automated cleanup)
5. Transaction safety prevents audit log loss

## Performance Impact

- Minimal: Non-blocking, uses separate transactions
- Indexes optimize common queries
- Automated cleanup prevents table bloat
- Failed audit logging doesn't affect main operations

## Database Schema

```sql
CREATE TABLE ezkey_audit_log (
    audit_log_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_type VARCHAR(50) NOT NULL,
    event_action VARCHAR(100) NOT NULL,
    event_status VARCHAR(20) NOT NULL,
    api_name VARCHAR(50) NOT NULL,
    ip_address VARCHAR(45),
    user_agent TEXT,
    admin_id INT REFERENCES ezkey_admin(admin_id) ON DELETE SET NULL,
    integration_id INT REFERENCES ezkey_integration(integration_id) ON DELETE SET NULL,
    enrollment_id INT REFERENCES ezkey_enrollment(enrollment_id) ON DELETE SET NULL,
    auth_attempt_id INT REFERENCES ezkey_auth_attempt(auth_attempt_id) ON DELETE SET NULL,
    tenant_id INT REFERENCES ezkey_tenant(tenant_id) ON DELETE SET NULL,
    event_details TEXT,
    error_message TEXT,
    created_at TIMESTAMPTZ DEFAULT CURRENT_TIMESTAMP NOT NULL
);
```

## Conclusion

The audit logging system is now fully functional for core operations. All critical security events are tracked with comprehensive context. The system has configurable retention policies. Remaining work is primarily UI (demo app page) and documentation/testing.
