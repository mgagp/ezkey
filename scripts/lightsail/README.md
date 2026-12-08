# Lightsail VM lifecycle scripts (community / ezkey.online)

Self-contained AWS CLI helpers for **creating and bootstrapping** the Lightsail VM for the ezkey.online community host. Dry-run by default for create / ports / delete.

**Owns:** instance create, firewall ports, Docker bootstrap, the operator SSH key-exchange drop-in (#1177: hybrid PQ key exchange on the operator SSH channel; authentication still classical), status, delete.

**Does not own:** Compose/Caddy/app images — reuse [`experimental-hybrid/lightsail/`](../../experimental-hybrid/lightsail/) and [`export-backend-images-to-lightsail.sh`](../../experimental-hybrid/scripts/export-backend-images-to-lightsail.sh) with **`--target community`** (or `LIGHTSAIL_SSH_HOST`). No silent SSH host default (#812). With **`EZKEY_ENABLE_JAVA_MELODY=true`**, that export script builds/ships `ezkey-javamelody-collector:<version>` and remote-up uses **`--no-build`** (Lightsail JM overlay is image-only). The `<version>` is the tag on the overlay's `image:` line, the single source (a literal tag or `${JAVAMELODY_VERSION:-<version>}`; anything else stops the export, #893). Like every other exported image, the collector is built for the workstation's architecture without `--platform`: builds run on amd64 (#893). **`EZKEY_ENABLE_CONNECTOR_SMTP=true`** does the same for the SMTP delivery connector (#1206 step 7).

**Runbook:** [`docs/lightsail/community-host.md`](../../docs/lightsail/community-host.md).

**Kept-DB upgrade windows:** step-by-step playbook
[`docs/lightsail/community/UPGRADE-PLAYBOOK.md`](../../docs/lightsail/community/UPGRADE-PLAYBOOK.md);
reusable scripts under [`window/`](window/) (parameterized by `--sha` / `--prev` / `--ts`; see
[`window/README.md`](window/README.md)).

**Live public IPv4 (2026-10-19):** static IP `ezkey-online-community` → `<static-ip ezkey-online-community>` on instance `ezkey-online` (resolve with `aws lightsail get-static-ip --static-ip-name ezkey-online-community --profile ezkey-lightsail --region ca-central-1`; origin IPv4 is never versioned — defense in depth). These scripts never allocate, attach, or release static IPs; see the runbook decision lines and deploy pitfall on attach/detach. `delete-instance.sh --apply` requires explicit `--name`; deleting `ezkey-online` also needs `EZKEY_CONFIRM_DELETE=ezkey-online`.

**Monorepo now, extractable later:** shipping here is pragmatic. After e2e validation, this directory (+ the runbook) may move to a **private** ops repo for the Marc-operated `ezkey.online` community host. Keep community-only secrets and site-specific DNS out of the public OSS compose tree. Do not create that private repo from these scripts.

```bash
export AWS_PROFILE=ezkey-lightsail
./scripts/lightsail/create-instance.sh --target community
./scripts/lightsail/open-ports.sh
./scripts/lightsail/bootstrap-host.sh --target community --dry-run
./scripts/lightsail/os-patch-check.sh --target community --dry-run
./scripts/lightsail/tls-pq-probe.sh
./scripts/lightsail/tls-pq-probe.sh --origin --target community --dry-run
./scripts/lightsail/status.sh --help
./scripts/lightsail/delete-instance.sh --help
# Target + delete-guard tests (fake aws; never hits real AWS):
./scripts/lightsail/target-aware.test.sh
```

Read-only Host OS signal (`os-patch-check.sh`, #909): installed vs latest AL2023 release and
cumulative Critical/Important advisories on that latest dated release (`RELEASE_UPDATE=…`). See
[`product-docs/global/hygiene/host-os/README.md`](../../product-docs/global/hygiene/host-os/README.md).
Rootbeer-local only; never updates packages.

Read-only hybrid post-quantum TLS probe (`tls-pq-probe.sh`, #1174): offers only X25519MLKEM768,
then only X25519 as a negative control, per public hostname (edge) or on the host against
`127.0.0.1:443` with SNI (`--origin --target community`, plus Caddy version and digest). Needs
OpenSSL ≥ 3.5. Results go to [`docs/lightsail/community/DEPLOYED.md`](../../docs/lightsail/community/DEPLOYED.md)
§ Transport TLS. Never changes TLS, Caddy, or Cloudflare configuration.
