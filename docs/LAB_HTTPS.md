# Lab HTTPS for Clean Start

An opt-in Clean Start that serves the browser surfaces over verified TLS 1.3 on this machine. It is
milestone H1 of Lab A ([#2005](https://github.com/mgagp/ezkey/issues/2005)): an experiment, not a
deployment guide. The ordinary Clean Start is unchanged
([ports](LOCAL_STACK_PORTS.md)).

| Browser origin (loopback only) | Single Caddy forwards to |
|---|---|
| `https://admin.ezkey.test:8443` | Admin UI files, and `/api/*` → `admin-api:9080` |
| `https://login.ezkey.test:8443` | `demo-login:8082` |
| `https://device.ezkey.test:8443` | `demo-device:8083` |
| `https://auth.ezkey.test:8443` | `auth-api:8080`, the public Auth URL written in QR codes |

**Decisions (#2005).** mkcert with a CA dedicated to the lab, kept outside Docker and Git, and one
Caddy. The manual browser is a **Firefox profile reserved for the lab**: Firefox keeps its own
certificate store, so the CA never enters the Windows store that Chrome and Edge trust. Chromium was
exercised by hand in a container with its own store; no script for that walk is in the repository.

## What it does and does not show

- The four origins accept TLS 1.3 only, with the operator's leaf. The preflight checks that it names
  all four; it does not reject extra names.
- No business port is published on the host, the Integration API, Crypto API and PostgreSQL included.
  Management ports stay on `127.0.0.1`. On native Linux, a local process can still reach the
  containers by their Docker network address, and `verify` does not look for that.
- Session cookies are `Secure`. The Admin UI keeps its session in an `HttpOnly` cookie
  ([token security](admin-ui-security.md)).
- The public Auth URL is fixed in the overlay. A tunnel URL left in `docker/.env` is ignored.
- **Still plain HTTP, inside the Docker network:** Caddy → each of the four upstreams, Demo Login →
  Integration API, Demo Device → Auth API, bootstrap → Auth API and Crypto API. Encrypting them is
  milestone H2.
- Demo Login compares the `Origin` host with the forwarded host, and accepts a request without
  `Origin` (machine clients). That behaviour is unchanged here.
- Through Docker Desktop, Caddy sees the Docker gateway as the client. Per-address limits then count
  every local browser as one client.

## Set up once

The operator does this by hand. In Git Bash, with [mkcert](https://github.com/FiloSottile/mkcert)
installed:

```bash
export CAROOT="$HOME/.ezkey-lab-https/ca"
mkdir -p "$CAROOT" "$HOME/.ezkey-lab-https/leaf"
cd "$HOME/.ezkey-lab-https"
mkcert -cert-file leaf/leaf.pem -key-file leaf/leaf-key.pem \
  admin.ezkey.test login.ezkey.test device.ezkey.test auth.ezkey.test
openssl x509 -in ca/rootCA.pem -noout -fingerprint -sha256 | sed 's/.*=//' > root.sha256
```

- **Never run `mkcert -install`.** It adds the CA to the system store. The first `mkcert` command
  creates the CA without it, and says the CA is not installed: that is the intended state.
- Write the fingerprint down somewhere else too. `root.sha256` detects a change between two starts;
  it does not protect against someone who can edit that folder.
- `ca/rootCA-key.pem` can sign for any site, for every browser that trusts this CA. Keep the folder
  readable by your account only, and never copy the key anywhere.

Set `EZKEY_LAB_HTTPS_DIR` to use another folder. It must stay outside any Git repository.

**Firefox.** Create a profile for the lab (`about:profiles`). In that profile only, open Settings →
Privacy & Security → Certificates → View Certificates → Authorities → Import, compare the SHA-256
fingerprint with your record, and trust `ca/rootCA.pem` to identify websites. The four names must
also resolve to `127.0.0.1`: one line in the hosts file, or the profile preference
`network.dns.localDomains` (not exercised yet).

## Run

```bash
cd ezkey-tests
./clean-start.sh --lab-https     # removes the local test volumes, like every Clean Start
../docker/lab-https.sh verify    # already run at the end of the start; repeat it at will
```

`--lab-https` combines with `--prod-safe` (rate limits on) and `--runtime`, nothing else. The
preflight runs before any volume is removed. It stops on a missing file, a changed CA, a leaf that
is expired or misses a name, a key that does not match, or CA material in `leaf/`. It needs OpenSSL 3
or later. `curl.exe` on Windows checks revocation, which a local CA does not offer: use
`--cacert ca/rootCA.pem --ssl-revoke-best-effort`, never `-k`.

Do not run `docker/restart-admin-api.sh` or `docker/manage.sh start` on this stack: they apply the
base Compose file alone, which publishes the HTTP ports again and turns the Admin cookie off. Use
`docker compose -p ezkey restart <service>`.

Sign-in to the Admin UI works at once: user `admin.docker`, approved on the Demo Device. Demo Login
needs an API key first ([steps](../ezkey-demo-login/README.md#run-it-with-the-clean-start)). Pass the
overlay again when you give it the key, otherwise Compose republishes its HTTP port:

```bash
cd docker
export EZKEY_LAB_HTTPS_DIR="$(cygpath -m "$HOME/.ezkey-lab-https")"   # plain $HOME/... outside Windows
EZKEY_INTEGRATION_KEY=... EZKEY_SECRET_KEY=... docker compose \
  -f docker-compose.yml -f docker-compose.lab-https.yml up -d --no-deps demo-login
```

## Renew, rotate, remove

| Situation | Do |
|---|---|
| Leaf expired or a name changed | Run the `mkcert -cert-file …` command again with the same `CAROOT`, then restart `ezkey-lab-caddy`. The CA and its fingerprint stay the same. |
| The preflight reports another CA | Stop. Do not update `root.sha256` until you know why it changed. |
| CA key exposed, or planned rotation | Remove the CA from the Firefox profile first, delete the folder, then set up again. |
| Back to the ordinary stack | `./clean-start.sh` from `ezkey-tests/`. |
| Remove the lab | Delete the Firefox profile, the hosts line if you added one, and `~/.ezkey-lab-https`. Nothing was added to the system store. |
