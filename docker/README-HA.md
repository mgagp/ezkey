# Ezkey Docker HA Deployment

This directory contains Docker configuration files and scripts to run the Ezkey stack in High Availability (HA) mode with load balancing for testing ShedLock distributed locking.

## Overview

The HA stack runs **2 instances** of each API (**admin-api**, **auth-api**, and **integration-api**) behind **HAProxy load balancers**, plus **Crypto API**, **Demo Device**, and **Demo Login**. This setup allows testing ShedLock distributed locking and multi-instance request routing. Management Actuator binds `0.0.0.0` inside containers (`MANAGEMENT_SERVER_ADDRESS` / `application-docker.properties`) so HAProxy healthchecks reach `:9081` / `:8085` / `:7081`; API replicas use `expose` only. HAProxy **stats** host publishes are `127.0.0.1:9081|8085|7081` only (#905).

## Architecture

```
┌─────────────────────────────────────────────────────────┐
│              Docker Compose HA Stack                     │
├─────────────────────────────────────────────────────────┤
│                                                          │
│  PostgreSQL (shared) ──► 2× Admin API ──► HAProxy :9080 │
│                      ──► 2× Auth API  ──► HAProxy :8080 │
│                      ──► 2× Integration API ──► :7080   │
│                      ──► Crypto API :9090                │
│                      ──► Demo Device :8083               │
│                      ──► Demo Login :8082                │
│                                                          │
│  HAProxy stats (127.0.0.1 only): :9081 / :8085 / :7081   │
│  docker-dev override (127.0.0.1 only) per-instance Actuator: │
│    Admin 19081/29081, Auth 18085/28085, Integ 17081/27081│
└─────────────────────────────────────────────────────────┘
```

## Quick Start

### Prerequisites

- **Docker Desktop** (or Docker Engine + Docker Compose)
- **Encryption keys generated** (if not already done)

### Start the HA Stack

Preferred entry from a clean test baseline:

```bash
./ezkey-tests/clean-start.sh --ha
```

Or start the HA compose stack directly:

```bash
./docker/start-ha.sh
```

The script will:
1. Build Docker images for all services
2. Start PostgreSQL database
3. Run database migrations (including ShedLock table `ezkey_shedlock` in V5)
4. Start 2 instances each of admin-api, auth-api, and integration-api
5. Start HAProxy load balancers (Admin, Auth, Integration)
6. Start Crypto API, Demo Device, and Demo Login
7. Wait for all services to be healthy
8. Run bootstrap-init (Demo Device enrollment seed)

### Access the Services

Once started, you can access:

- **Admin API** (via HAProxy): http://localhost:9080
- **Auth API** (via HAProxy): http://localhost:8080
- **Integration API** (via HAProxy): http://localhost:7080
- **Crypto API**: http://localhost:9090
- **Demo Device**: http://localhost:8083
- **Demo Login**: http://localhost:8082

**HAProxy Statistics Pages:**
- **Admin API Load Balancer Stats**: http://localhost:9081/stats
- **Auth API Load Balancer Stats**: http://localhost:8085/stats
- **Integration API Load Balancer Stats**: http://localhost:7081/stats

See the [HAProxy Statistics](#haproxy-statistics) section below for detailed information about these monitoring pages.

**JavaMelody (opt-in):** `./ezkey-tests/clean-start.sh --ha --with-java-melody` adds a collector at
http://localhost:8088. Each of `admin-api`, `auth-api`, and `integration-api` aggregates **both**
replicas. Crypto API is excluded. See [`README.md`](README.md) § JavaMelody collector.

**Functional / operational-churn tests:** host ports `9081` / `8085` / `7081` are HAProxy **stats**, not Actuator. `DockerStackConfig` auto-probes HA docker-dev management ports (`19081`, `18085`, …) then public `instance-info` through the LBs so `./ezkey-tests/scripts/run-operational-churn.sh --init` works against `./clean-start.sh --ha` without extra env vars.

## Services

### PostgreSQL (postgres)
- **Container**: `ezkey-postgres-ha`
- **Port**: `5432` (internal only)
- **Database**: `ezkey_db`
- **Shared by**: All API instances (ShedLock table shared)

### Migration (migration)
- **Type**: One-time job
- **Purpose**: Runs Flyway database migrations (including `ezkey_shedlock` from V5)
- **Depends on**: PostgreSQL (healthy)

### Admin API Instances

#### Admin API Instance 1 (admin-api-1)
- **Container**: `ezkey-admin-api-1`
- **Internal Port**: `9080` (not exposed to host)
- **Instance ID**: `admin-api-1` (for logging)
- **Access**: Via HAProxy on port 9080

#### Admin API Instance 2 (admin-api-2)
- **Container**: `ezkey-admin-api-2`
- **Internal Port**: `9080` (not exposed to host)
- **Instance ID**: `admin-api-2` (for logging)
- **Access**: Via HAProxy on port 9080

#### Shared login decoy key (#1586 R8)

HAProxy may send an administrator's `POST /login` to one replica and the following
`passwordless-wait` or cancel to the other, with no session affinity. A login refused before MFA
gets a decoy whose waiter secret is sealed with an HMAC key, so both replicas must hold the same
key or the second one answers `401` where a real attempt waits (an enumeration oracle).

- `EZKEY_ADMIN_LOGIN_DECOY_KEY` (in `docker/.env`, Base64 of at least 32 bytes, for example
  `openssl rand -base64 32`) is passed by `docker-compose.ha.yml` to both `admin-api-1` and
  `admin-api-2`. Never commit the value.
- Left blank, each replica derives the key from the audit HMAC key
  (`/etc/ezkey/secrets/audit-hmac.key` on the shared `encryption-secrets-ha` volume), so the
  replicas still agree. Replacing that file, or setting or changing the variable, changes the decoy
  key: restart both replicas together; decoys issued before the change answer `401` once.
- Check the startup log of each replica: `Admin login decoy key derived from source CONFIGURED`
  or `AUDIT_HMAC_KEY`. A `WARN` "Admin login decoy key is local to this process" means the
  replicas do not share it.

**Residual between replicas (#1586 R3, R11):** the key is shared, the decoy's memory is not. A
cancelled decoy, and the live decoys counted against the cap of 3 per username, are remembered
only by the replica that handled the cancel or the login, so across replicas an unknown name can
reach more live decoys than a real one. A real attempt is cancelled in the database, so a wait on either replica ends at its next poll; a decoy wait on
the other replica keeps waiting until the decoy expires. With HAProxy spreading requests across
both replicas, a caller who repeats cancel then wait will see that difference on some tries: on
the HA stack this is an enumeration oracle, not only a theoretical one. Single-replica stacks are
not affected. Open follow-up of #1586; sharing that memory would mean a table or a cache for names
that are not administrators.

Details: `ezkey.security.admin.login-decoy-key` in
[`ezkey-admin-api/CONFIGURATION.md`](../ezkey-admin-api/CONFIGURATION.md) and the #1586 R8 entry
in [`docs/SECURITY_POSTURE.md`](../docs/SECURITY_POSTURE.md).

### Auth API Instances

#### Auth API Instance 1 (auth-api-1)
- **Container**: `ezkey-auth-api-1`
- **Internal Port**: `8080` (not exposed to host)
- **Instance ID**: `auth-api-1` (for logging)
- **Access**: Via HAProxy on port 8080

#### Auth API Instance 2 (auth-api-2)
- **Container**: `ezkey-auth-api-2`
- **Internal Port**: `8080` (not exposed to host)
- **Instance ID**: `auth-api-2` (for logging)
- **Access**: Via HAProxy on port 8080

### HAProxy Load Balancers

#### HAProxy Admin (haproxy-admin)
- **Container**: `ezkey-haproxy-admin`
- **Port**: `9080` (exposed to host)
- **Stats Port**: `9081` (exposed to host)
- **Backends**: admin-api-1:9080, admin-api-2:9080
- **Algorithm**: Round-robin
- **Health Checks**: HTTP GET /actuator/health every 5 seconds

#### HAProxy Auth (haproxy-auth)
- **Container**: `ezkey-haproxy-auth`
- **Port**: `8080` (exposed to host)
- **Stats Port**: `8085` (exposed to host)
- **Backends**: auth-api-1:8080, auth-api-2:8080
- **Algorithm**: Round-robin
- **Health Checks**: HTTP GET /actuator/health every 5 seconds

### Crypto API (crypto-api)
- **Container**: `ezkey-crypto-api-ha`
- **Port**: `9090` (exposed to host)
- **Purpose**: Cryptographic operations service
- **Depends on**: PostgreSQL (healthy), Migration (completed)
- **Health Check (liveness)**: http://localhost:9091/actuator/health/liveness (encryption readiness: `/actuator/health/encryption`; business port remains `9090`)

### Demo Device (demo-device)
- **Container**: `ezkey-demo-device-ha`
- **Port**: `8083` (exposed to host)
- **Purpose**: Demo device application for testing enrollment and authentication flows
- **Depends on**: HAProxy Auth (healthy)
- **Auth API URL**: Points to HAProxy Auth (`http://haproxy-auth:8080`) for load-balanced access
- **Volume**: `demo-device-data-ha` (persistent data storage)
- **Health Check**: http://localhost:8084/actuator/health (management port; business port remains `8083`)

## Management Commands

### Start Services
```bash
./docker/manage-ha.sh start
```

### Stop Services
```bash
./docker/manage-ha.sh stop
```

### View Logs
```bash
# All services
./docker/manage-ha.sh logs

# Specific service
./docker/manage-ha.sh logs admin-api-1
./docker/manage-ha.sh logs admin-api-2
./docker/manage-ha.sh logs haproxy-admin
```

### Check Status
```bash
./docker/manage-ha.sh status
```

### Clean Everything
```bash
./docker/manage-ha.sh clean
```
**Warning**: The `clean` command removes all containers, networks, and volumes, including database data.

## Verifying HA Setup

### Check Both Instances Are Running

```bash
docker ps | grep ezkey-admin-api
```

You should see both `ezkey-admin-api-1` and `ezkey-admin-api-2` running.

### HAProxy Statistics

HAProxy provides real-time statistics pages for monitoring load balancer health and performance. These pages are accessible on dedicated ports and provide comprehensive visibility into the HA setup.

#### Access URLs

- **Admin API Load Balancer**: http://localhost:9081/stats
- **Auth API Load Balancer**: http://localhost:8085/stats
- **Integration API Load Balancer**: http://localhost:7081/stats

#### What You'll See

The stats pages display:

**Backend Servers:**
- List of all backend instances (admin-api-1, admin-api-2 or auth-api-1, auth-api-2)
- Current status: **UP** (healthy) or **DOWN** (unhealthy)
- Health check status and last check time

**Request Distribution:**
- **Sessions**: Number of active sessions per backend
- **Total requests**: Request count distributed across instances
- **Bytes**: Data transferred per backend

**Performance Metrics:**
- **Response time**: Average response time per backend
- **Last check**: Time since last health check
- **Check status**: Success/failure of health checks

**Error Tracking:**
- **4xx errors**: Client errors (bad requests, not found, etc.)
- **5xx errors**: Server errors (internal errors, timeouts, etc.)
- **Connection errors**: Failed connection attempts

**Load Balancing:**
- **Algorithm**: Round-robin (requests distributed evenly)
- **Session distribution**: Visual representation of load distribution

#### Using the Stats Pages

1. **Monitor Health**: Check that all backend servers show **UP** status
2. **Verify Load Balancing**: Make multiple requests and watch the session count increase evenly across instances
3. **Detect Issues**: Look for error counts or DOWN status indicating problems
4. **Performance Analysis**: Monitor response times to identify slow backends

**Note**: The stats pages are read-only in this configuration. For production, consider adding authentication (`stats auth`) and admin actions (`stats admin`) for server management.

### Verify Load Balancing

Make multiple requests to a **business** endpoint (Actuator lives on management ports, not on the HAProxy app ports) and check HAProxy stats:

```bash
# Make 10 requests through the Admin HAProxy frontend
for i in {1..10}; do
  curl -s http://localhost:9080/api/v1/public/instance-info > /dev/null
done

# Check stats - should see requests distributed between admin-api-1 and admin-api-2
curl -s http://localhost:9081/stats | grep admin-api
```

**Health checks:** use HAProxy stats pages, `./docker/manage-ha.sh status`, or per-instance management ports from the `docker-dev` override (`19081`/`29081`, `18085`/`28085`, `17081`/`27081`). Do not expect `/actuator/health` on `9080`/`8080`/`7080` — those are application ports only.

### Check ShedLock Locks

Query the ShedLock table directly:

```bash
docker exec ezkey-postgres-ha psql -U postgres -d ezkey_db -c \
  "SELECT name, locked_by, locked_at, lock_until, \
   CASE WHEN lock_until > NOW() THEN 'ACTIVE' ELSE 'EXPIRED' END as status \
   FROM ezkey_shedlock ORDER BY locked_at DESC;"
```

Expected output:
- One active lock per scheduled job (KEY_PROMOTION, KEY_ROTATION, etc.)
- `locked_by` column shows which instance holds the lock
- `lock_until` is in the future for active locks

## Testing ShedLock

### Run Functional Tests

The HA stack is designed to validate ShedLock distributed locking. Run the functional tests:

```bash
mvn test -pl ezkey-tests -Dtest=ShedLockDistributedTest
```

**Prerequisites:**
- HA stack must be running (`./docker/start-ha.sh`)
- Both instances must be healthy
- PostgreSQL container must be named `ezkey-postgres-ha`

**Tests included:**

1. **Test A: Exclusion Mutuelle**
   - Verifies that scheduled jobs execute only once with 2 instances
   - Validates that only one active lock exists per job
   - Checks that locks change between instances (no affinity)

2. **Test B: Vérification Locks DB**
   - Validates lock structure in PostgreSQL
   - Verifies lock expiration times
   - Checks lock metadata (name, locked_by, locked_at, lock_until)

3. **Test C: Failover**
   - Tests recovery when an instance crashes
   - Verifies lock expiration and re-acquisition
   - Validates that jobs continue after instance failure

### Monitor Scheduled Jobs

Watch logs from both instances to verify only one executes jobs:

```bash
# Terminal 1: Watch admin-api-1 logs
./docker/manage-ha.sh logs admin-api-1 | grep -i "KEY_PROMOTION\|KEY_ROTATION"

# Terminal 2: Watch admin-api-2 logs
./docker/manage-ha.sh logs admin-api-2 | grep -i "KEY_PROMOTION\|KEY_ROTATION"
```

Expected behavior:
- Only one instance logs job execution at a time
- Lock alternates between instances over time (round-robin via HAProxy)

### Query Lock History

Check which instances have held locks:

```bash
docker exec ezkey-postgres-ha psql -U postgres -d ezkey_db -c \
  "SELECT name, locked_by, COUNT(*) as times_held \
   FROM ezkey_shedlock \
   GROUP BY name, locked_by \
   ORDER BY name, times_held DESC;"
```

## Troubleshooting

### Instances Not Starting

1. **Check Docker is running:**
   ```bash
   docker info
   ```

2. **Check for port conflicts:**
   ```bash
   # Linux/Mac
   lsof -i :9080 -i :8080 -i :9081 -i :8085 -i :5432
   
   # Windows
   netstat -ano | findstr "9080 8080 9081 8085 5432"
   ```

3. **View service logs:**
   ```bash
   ./docker/manage-ha.sh logs
   ```

### HAProxy Not Routing Requests

1. **Check HAProxy configuration:**
   ```bash
   docker exec ezkey-haproxy-admin cat /usr/local/etc/haproxy/haproxy.cfg
   ```

2. **Check HAProxy stats:**
   - Open http://localhost:9081/stats (Admin API) or http://localhost:8085/stats (Auth API)
   - Verify both backend servers show "UP" status
   - Check for any error counts or connection issues

3. **Check backend health:**
   ```bash
   docker exec ezkey-admin-api-1 curl http://localhost:9080/actuator/health
   docker exec ezkey-admin-api-2 curl http://localhost:9080/actuator/health
   ```

### ShedLock Not Working

1. **Verify ShedLock table exists:**
   ```bash
   docker exec ezkey-postgres-ha psql -U postgres -d ezkey_db -c \
     "\d ezkey_shedlock"
   ```

2. **Check for locks:**
   ```bash
   docker exec ezkey-postgres-ha psql -U postgres -d ezkey_db -c \
     "SELECT * FROM ezkey_shedlock;"
   ```

3. **Verify both instances can access database:**
   ```bash
   docker exec ezkey-admin-api-1 ping postgres
   docker exec ezkey-admin-api-2 ping postgres
   ```

4. **Check instance logs for ShedLock errors:**
   ```bash
   ./docker/manage-ha.sh logs admin-api-1 | grep -i shedlock
   ./docker/manage-ha.sh logs admin-api-2 | grep -i shedlock
   ```

### Both Instances Executing Jobs

If both instances are executing the same job simultaneously:

1. **Check ShedLock configuration:**
   - Verify `ShedLockConfiguration.java` exists in admin-api
   - Verify `@EnableSchedulerLock` annotation is present
   - Verify `LockProvider` bean is configured

2. **Check database connectivity:**
   - Both instances must be able to write to `ezkey_shedlock` table
   - Verify no database connection issues in logs

3. **Check lock table:**
   ```bash
   docker exec ezkey-postgres-ha psql -U postgres -d ezkey_db -c \
     "SELECT name, locked_by, lock_until > NOW() as active FROM ezkey_shedlock;"
   ```

## Differences from Standard Stack

| Aspect | Standard Stack | HA Stack |
|--------|----------------|----------|
| **Instances** | 1 per API | 2× Admin, 2× Auth, 2× Integration |
| **Ports** | Direct exposure (9080, 8080, 7080, 9090, 8083, 8082) | Via HAProxy (9080, 8080, 7080), Direct (9090, 8083, 8082) |
| **HAProxy stats** | N/A | 9081 (Admin), 8085 (Auth), 7081 (Integration) |
| **Crypto API** | Included | Included |
| **Demo Device** | Included | Included (uses HAProxy Auth) |
| **Demo Login** | Included | Included (uses HAProxy Integration) |
| **Load Balancing** | None | HAProxy round-robin |
| **Long-poll timeouts** | Direct to JVM | HAProxy client/server **180s** (passwordless-wait / auth wait) |
| **Health Checks** | Docker healthchecks | HAProxy + Docker healthchecks |
| **Container Names** | `ezkey-*` | `ezkey-*-ha` or `ezkey-*-1/2` |
| **Network** | `ezkey-network` | `ezkey-network-ha` |
| **Volumes** | `*-data` | `*-data-ha` |
| **PostgreSQL** | `ezkey-postgres` | `ezkey-postgres-ha` |

## Environment Variables

Same as standard stack, with additional instance identification:

- `EZKEY_INSTANCE_ID`: Instance identifier for logging (admin-api-1, admin-api-2, etc.)

## Data Persistence

- **Database**: PostgreSQL data persisted in `postgres-data-ha` volume
- **Encryption Keys**: Shared via `encryption-secrets-ha` volume (all API instances use same keys)
- **Demo Device Data**: Persisted in `demo-device-data-ha` volume

## Production Considerations

⚠️ **This HA setup is designed for development and testing.**

For production HA deployment, consider:

1. **Orchestration**: Use Kubernetes or Docker Swarm for better instance management
2. **Database**: PostgreSQL replication (primary/replica) for true HA
3. **Load Balancer**: Production-grade HAProxy/Nginx with TLS termination
4. **Monitoring**: Prometheus/Grafana for metrics and alerting
5. **Logging**: Centralized logging (ELK stack, Loki)
6. **Secrets**: Use secrets management (Docker secrets, Kubernetes secrets)
7. **Resource Limits**: Set CPU/memory limits per container
8. **Health Checks**: More aggressive health checks and auto-restart policies

## Related Documentation

- [Main Docker README](README.md) - Standard Docker stack documentation
- [HA Job Coordination](../docs/HA-JOB-COORDINATION.md) - ShedLock strategy and shipped implementation notes

## Support

For issues or questions:
- Check the troubleshooting section above
- Review service logs: `./docker/manage-ha.sh logs`
- Check HAProxy stats: 
  - Admin API: http://localhost:9081/stats
  - Auth API: http://localhost:8085/stats
- Review the main project documentation
