# Admin API Specifications

This directory contains the centralized OpenAPI specification for the Ezkey Admin API.

## Files

- `openapi-spec.json` - Current Admin API specification
- `openapi-spec.json.backup` - Automatic backup of previous version

## Usage

This specification is used by:
- `ezkey-sdk` - SDK generation for all languages

## Update Process

CI fails when this file no longer matches the code (`AdminOpenApiSpecDriftTest`, #698). Regenerate it
from code, without a stack (Maven and Docker for Testcontainers):

```bash
./scripts/update-specs.sh --admin-from-build
```

or from the running Admin API (port 9080) after a clean-start:

```bash
./scripts/update-specs.sh --admin-only
```

## Manual Update

To manually update from a running API:

```bash
curl http://localhost:9080/api-docs -o openapi-spec.json
```

## Validation

The specification is automatically validated during the update process to ensure it's valid JSON and contains the expected OpenAPI structure.
