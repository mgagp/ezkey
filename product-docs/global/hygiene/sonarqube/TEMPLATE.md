# SonarQube local pass — YYYY-MM-DD

- **Branch:** `local/sonarqube-eval`
- **Server:** SonarQube Community Build (pinned in `docker/sonarqube/docker-compose.yml`)
- **Project key:** `ezkey`
- **Scan:** commit analyzed, new-code definition (Previous version)

## Lot

Small. One row per finding that was actually discussed. Leave the rest in the UI.

| # | Rule | Where | Type | Severity | Signal | Decision |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | | | bug / vulnerability / hotspot / subtractive | | | fix / suppress / skip |

## Notes

Why this one, and whether an existing doctor lane already covers it. A duplicate of
`java-doctor-curated` is a skip, with the other lane named.

## Keep-or-drop scratch

One or two lines: incremental signal, or overlap only.
