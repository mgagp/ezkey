# Ezkey JavaScript/TypeScript SDK

Two parts, for two kinds of callers:

- **`EzkeyIntegrationClient`** — what an application back end uses to sign its users in: the
  **Integration API** (API key, machine to machine) to create an authentication attempt, wait for the
  answer and cancel it. Fetch only, no dependency; Node 18+ or any runtime with `fetch`. Keep it on
  the server: it holds the secret key. Reference app: [`ezkey-demo-login`](../../ezkey-demo-login/).
- **`EzkeyClient`** — generated clients for the Admin API and the Auth API (operators, devices).

## Sign users in (Integration API)

```typescript
import { EzkeyIntegrationClient, EzkeyIntegrationError } from 'ezkey-javascript-sdk';

const ezkey = new EzkeyIntegrationClient({
  baseUrl: process.env.EZKEY_INTEGRATION_API_URL!, // e.g. http://localhost:7080
  integrationKey: process.env.EZKEY_INTEGRATION_KEY!,
  secretKey: process.env.EZKEY_SECRET_KEY!,
});

// 1. Your app knows the user; Ezkey resolves the enrollment by its User ID within the key's integration.
const attempt = await ezkey.createAuthAttemptByUserIdentifier('alice');
// Show attempt.authAttemptChallenge to the user; they enter it on their device.

// 2. Long-poll until the user answers (call again while not completed and not expired).
const result = await ezkey.waitForAuthAttempt(attempt.authAttemptId, { timeoutSeconds: 25 });
if (result.status === 'ACCEPTED') {
  // open your session
}

// 3. The user gave up: withdraw the request from the device.
await ezkey.cancelAuthAttempt(attempt.authAttemptId);
```

Errors are `EzkeyIntegrationError` with `status` (0 when the server could not be reached),
`problemType`, `title` and `detail` from the RFC 9457 problem document. Statuses: `ACCEPTED`,
`REJECTED`, `INVALID` (wrong code or signature), `EXPIRED` (also after a cancel), `PENDING`, `READ`.

### Sign in by QR, and the known-browser signal

Keep the code visible. When the optional QR fields are present, display `authAttemptQrSvg`
as an image beside it. Keep the SVG, `authAttemptQrPayload`, code and cookie out of logs.
A relayed QR can approve someone else's login. On a browser previously approved for that
account, scanning may suffice. Read [consent and residual risk](../../docs/QR_SIGN_IN.md).

The browser signal belongs to the application. Never take `knownBrowser` from a request
body. Without a server-side store, omit the flag. With one, use these three steps. This
illustrative server code assumes your application's authenticated account lookup,
per-attempt flow cookie, expiring pending store and transaction functions.

```ts
import { beginBrowserLogin, prepareBrowserLogin, forgetAllBrowsers } from 'ezkey-javascript-sdk';

// 1. Starting the login. Capture the context before sending the request to Ezkey.
const started = await beginBrowserLogin(startRequest, user.username, store);
const attempt = await ezkey.createAuthAttemptByUserIdentifier(user.ezkeyUserIdentifier, {
  knownBrowser: started.knownBrowser,
});
// Persist started on the server with this pending login and a hash of a fresh flow nonce.
// Send that nonce in a separate HttpOnly cookie. Require it on wait AND cancel.

// 2. Only after the server's wait returns ACCEPTED for that exact pending login.
verifyFlowCookie(waitRequest, pending);
const finish = await prepareBrowserLogin(waitRequest, pending.started);
const headers = db.transaction(() => {
  consumeOnce(pending);
  requireSameActiveUser(pending);
  const browserCookie = finish(store);
  const sessionCookie = issueSession(pending.userId);
  return browserCookie ? [sessionCookie, browserCookie] : [sessionCookie];
});
response.setHeader('Set-Cookie', headers); // only after commit, also expire the flow cookie

// 3. In a separate, authenticated "Forget all browsers" handler.
db.transaction(() => {
  forgetAllBrowsers(currentUser.username, store);
  closeOtherSessions(currentUser.id, currentSession);
});
```

Use one synchronous, transaction-bound `KnownBrowserStore`. Every mutation must return
`true` when its expected change took effect, or throw. A missing write confirmation aborts
sign-in. Never pass an async store to this interface. Store only SHA-256 hashes of
the `__Host-ezkey_known_browser` values, keyed by normalized username as well. The cookie
uses Secure, HttpOnly, SameSite=Strict and Path=/, with no Domain. With `{ secure: false }`
on both calls for local HTTP, no browser is known or remembered. Keep flow binding enabled.
`readKnownBrowser` is a read-only diagnostic. It does not capture a login context.

The generation is persistent and unique to an account lifetime. Rotate it on revocation,
including when no row exists. Keep the check, session writes and any association changes in
the same transaction serialized with revocation. Never await in its callback. Other persistence
models must implement equivalent atomicity. Fail the transaction on any write error.
`BrowserLoginInvalidated` requires a new login. Never retry a known attempt as explicit.

A known login can update only the same live row. The idle deadline is 30 days after the last
approval and the absolute deadline is 90 days after the first. Opening a login refreshes
neither. Only a fresh explicit path can establish a new period. A lookup failure at start
allows an explicit login without remembering it. Missing generation blocks the login.
See the [server](../../ezkey-demo-login/src/server/http.ts) and
[SQLite adapter](../../ezkey-demo-login/src/server/known-browser-store.ts) for the complete flow.

Tests: `npm test` (after `npm run build`).

`generated/` and `dist/` are committed: after a change under `specs/admin-api` or `specs/auth-api`,
run `npm ci && npm run build` here and commit the result. The `demo-login` CI job rebuilds them and
fails on any difference (they had silently fallen behind the specs). A TypeScript bump from
Dependabot may need the same rebuild committed on its PR.

## Admin and Auth API clients

### Features

- **TypeScript Support**: Full TypeScript definitions and type safety
- **Zero runtime dependencies**: uses the platform `fetch`
- **Configurable Endpoints**: Support for custom Admin and Auth API URLs
- **Complete API Coverage**: All Admin and Auth API operations
- **Promise-Based**: Modern async/await API
- **Browser Compatible**: Works in both Node.js and browser environments
- **Node.js 18+**: uses the global `fetch`

## Quick Start

### 1. Build the SDK

```bash
npm install
npm run build
```

### 2. Use in Your Project

#### Node.js/TypeScript

```typescript
import { EzkeyClient, EzkeyException } from './dist';

// Initialize client with default localhost URLs
const client = EzkeyClient.create();

// Or with custom URLs
const client = EzkeyClient.createWithUrls(
  'https://admin.yourcompany.com',
  'https://auth.yourcompany.com'
);

try {
  // Use Admin API
  const integration = await client.admin().createIntegration(
    'my-app',
    'My App',
    'My application description'
  );

  // Use Auth API
  const binding = await client.auth().bindEnrollment(enrollmentProofToken);
} catch (error) {
  if (error instanceof EzkeyException) {
    console.error(`API Error: ${error.message}`);
    console.error(`Status: ${error.statusCode}`);
  }
}
```

#### JavaScript (Node.js)

```javascript
const { EzkeyClient, EzkeyException } = require('./dist');

const client = EzkeyClient.create();

client.admin().createIntegration(
  'my-app',
  'My App',
  'My application description'
).then(integration => {
  console.log('Created integration:', integration.id);
}).catch(error => {
  console.error('Error:', error.message);
});
```

## API Reference

### EzkeyClient

Main entry point for the SDK:

```typescript
// Create with default config (localhost)
const client = EzkeyClient.create();

// Create with custom URLs
const client = EzkeyClient.createWithUrls(adminUrl, authUrl);

// Access APIs
const adminAPI = client.admin();
const authAPI = client.auth();
```

### Admin API Operations

```typescript
// Integration management
const integration = await adminAPI.createIntegration(code, name, description);
const integrations = await adminAPI.getAllIntegrations();
const integration = await adminAPI.getIntegration(integrationId);
await adminAPI.deleteIntegration(integrationId);

// Enrollment management
const enrollment = await adminAPI.createEnrollment(integrationId, name);
const enrollments = await adminAPI.getAllEnrollments();
const enrollment = await adminAPI.getEnrollment(enrollmentId);
await adminAPI.deleteEnrollment(enrollmentId);

// Auth attempt management
const authAttempt = await adminAPI.createAuthAttempt(enrollmentId);
const authAttempts = await adminAPI.getAllAuthAttempts();
const authAttempt = await adminAPI.getAuthAttempt(authAttemptId);

// Wait for authentication completion
const result = await adminAPI.waitForResponse(authAttemptId);
const result = await adminAPI.waitForResponseWithOptions(authAttemptId, '60', '5'); // Custom timeout/polling

await adminAPI.deleteAuthAttempt(authAttemptId);
```

### Auth API Operations

```typescript
// Enrollment operations
const binding = await authAPI.bindEnrollment(enrollmentProofToken);

const verification = await authAPI.verifyEnrollment(
  enrollmentId, challengeResponse, devicePublicKey, "ec-p256", enrollmentProofTokenSigned
);

// Authentication operations
// The device signs `deviceProofToken|code`; the code the person typed selects the attempt.
const pending = await authAPI.checkPendingAuth(
  enrollmentId, enrollmentProofToken, deviceProofToken, deviceProofTokenSigned, code
);

const response = await authAPI.respondToAuth(
  authAttemptId, authAttemptProofTokenSigned, accepted
);

const response = await authAPI.respondToAuth(
  authAttemptId, authAttemptProofTokenSigned, accepted, challengeResponse
);
```

## Configuration

### Default Configuration

By default, the SDK connects to:
- Admin API: `http://localhost:9080`
- Auth API: `http://localhost:8080`

### Custom Configuration

```typescript
import { EzkeyConfig } from './dist';

const config: EzkeyConfig = {
  adminApiUrl: 'https://admin-api.yourcompany.com',
  authApiUrl: 'https://auth-api.yourcompany.com'
};

const client = new EzkeyClient(config);
```

## Error Handling

All SDK operations can throw `EzkeyException`:

```typescript
try {
  const integration = await client.admin().createIntegration(code, name, description);
} catch (error) {
  if (error instanceof EzkeyException) {
    console.error(`Error: ${error.message}`);
    console.error(`Status code: ${error.statusCode}`);
    console.error(`Response body: ${error.responseBody}`);
    
    if (error.isClientError()) {
      // Handle 4xx errors (bad request, etc.)
    } else if (error.isServerError()) {
      // Handle 5xx errors (server issues)
    }
  }
}
```

## Security Considerations

### Production Recommendations

- Use HTTPS endpoints in production
- Store private keys securely
- Implement proper key rotation
- Validate all signatures server-side
- Use secure random number generation

## Browser Support

To use in browsers, you may need to polyfill Node.js APIs:

```html
<!-- Include crypto polyfill for browsers -->
<script src="https://cdn.jsdelivr.net/npm/crypto-browserify@3.12.0/index.js"></script>
```

For modern bundlers (webpack, vite, etc.), configure Node.js polyfills as needed.

## Dependencies

No runtime dependency: HTTP goes through the platform `fetch`. Development only: TypeScript,
`@types/node`, and the OpenAPI generator for the Admin and Auth clients.

## Package.json Integration

Add to your package.json dependencies:

```json
{
  "dependencies": {
    "ezkey-javascript-sdk": "file:./path/to/ezkey-sdk/javascript"
  }
}
```

## Requirements

- Node.js 18+ (24 in this repository)
- TypeScript 6 (for development)

## License

MIT License - see LICENSE file in the project root.