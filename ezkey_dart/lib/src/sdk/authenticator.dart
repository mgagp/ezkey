import 'dart:async';

import 'package:http/http.dart' as http;

import '../ec_p256.dart';
import '../ed25519.dart';
import '../encoding.dart';
import '../payload.dart';
import '../secure_random.dart';
import 'auth_api_client.dart';
import 'auth_api_models.dart';
import 'enrollment_store.dart';
import 'errors.dart';
import 'key_store.dart';
import 'models.dart';
import 'url_policy.dart';

/// Builds the transport for one Auth API base URL.
typedef EzkeyAuthApiFactory = EzkeyAuthApi Function(Uri authApiBaseUri);

/// The only integration key algorithm the protocol defines. Anything else fails closed.
const String supportedIntegrationKeyAlgorithm = 'ed25519';

/// Result of the first enrollment step: the invitation was bound to this device and the bind
/// answer was authenticated. Show [integrationName] / [tenantName] / [enrollmentName] to the user
/// and ask for the enrollment challenge, then call [EzkeyAuthenticator.completeEnrollment].
///
/// Binding is one-shot on the server: if the user abandons here, the invitation cannot be bound
/// again (a new invitation is required).
class EzkeyBoundEnrollment {
  EzkeyBoundEnrollment._({
    required this.authApiBaseUrl,
    required this.response,
  });

  final String authApiBaseUrl;
  final EnrollmentBindResponse response;

  int get enrollmentId => response.enrollmentId;
  String? get integrationName => response.integrationName;
  String? get integrationDescription => response.integrationDescription;
  String? get enrollmentName => response.enrollmentName;
  String? get tenantName => response.tenantName;
  bool get isSystemIntegration => response.isSystemIntegration;
  String? get adminType => response.adminType;

  @override
  String toString() =>
      'EzkeyBoundEnrollment(enrollmentId: $enrollmentId, integrationName: $integrationName)';
}

/// Device-side Ezkey protocol engine for an authenticator app.
///
/// Every server answer that the protocol signs is verified before it is returned; any mismatch
/// throws [EzkeyIntegrityException] (fail closed). The facade holds no secrets itself: keys live
/// in [keyStore], enrollment records in [enrollmentStore].
class EzkeyAuthenticator {
  EzkeyAuthenticator({
    required this.keyStore,
    required this.enrollmentStore,
    EzkeyAuthApiFactory? apiFactory,
    http.Client? httpClient,
    Duration requestTimeout = const Duration(seconds: 15),
    this.urlPolicy = const EzkeyUrlPolicy(),
    DateTime Function()? clock,
    String Function(int enrollmentId)? keyAliasFactory,
  }) : _apiFactory =
           apiFactory ??
           ((uri) =>
               AuthApiClient(uri, client: httpClient, timeout: requestTimeout)),
       _clock = clock ?? DateTime.now,
       _keyAliasFactory = keyAliasFactory ?? _defaultKeyAlias;

  final EzkeyDeviceKeyStore keyStore;
  final EzkeyEnrollmentStore enrollmentStore;
  final EzkeyUrlPolicy urlPolicy;
  final EzkeyAuthApiFactory _apiFactory;
  final DateTime Function() _clock;
  final String Function(int enrollmentId) _keyAliasFactory;
  final Map<String, EzkeyAuthApi> _apis = <String, EzkeyAuthApi>{};

  // ---------------------------------------------------------------------------------------------
  // Enrollment
  // ---------------------------------------------------------------------------------------------

  /// Step 1: bind the invitation in [code] to this device and authenticate the answer.
  ///
  /// The Auth API URL is [authApiBaseUrlOverride] when the caller gives one (an explicit choice of
  /// the integrating app), else the code's `authUrl` (always present, #1300); it must pass
  /// [urlPolicy]. Throws [EzkeyValidationException] when the URL is refused or the enrollment
  /// already exists locally.
  Future<EzkeyBoundEnrollment> bindEnrollment(
    EnrollmentCode code, {
    String? authApiBaseUrlOverride,
  }) async {
    final rawUrl = authApiBaseUrlOverride ?? code.authUrl;
    final baseUrl = urlPolicy.require(rawUrl).toString();

    final response = await _api(baseUrl).bind(
      EnrollmentBindRequest(enrollmentProofToken: code.enrollmentProofToken),
    );

    if (response.enrollmentProofToken != code.enrollmentProofToken) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.bindConsistency,
        'Bind answer does not match the scanned invitation',
      );
    }
    final localId = EzkeyEnrollment.localIdFor(baseUrl, response.enrollmentId);
    if (await enrollmentStore.load(localId) != null) {
      throw const EzkeyValidationException(
        'This enrollment already exists on this device',
      );
    }
    if (response.integrationKeyAlgorithm != supportedIntegrationKeyAlgorithm) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.unsupportedIntegrationKeyAlgorithm,
        'Unsupported integration key algorithm',
      );
    }
    final payload = buildEnrollmentBindPayload(
      enrollmentProofToken: response.enrollmentProofToken,
      enrollmentId: response.enrollmentId,
      integrationPublicKey: response.integrationPublicKey,
      integrationKeyAlgorithm: response.integrationKeyAlgorithm,
      integrationName: response.integrationName,
      integrationDescription: response.integrationDescription,
      enrollmentName: response.enrollmentName,
      tenantId: response.tenantId,
      tenantName: response.tenantName,
      tenantDescription: response.tenantDescription,
      isSystemIntegration: response.isSystemIntegration,
      adminType: response.adminType,
    );
    if (!await verifyEd25519(
      payload,
      response.enrollmentBindPayloadSignedByIntegration,
      response.integrationPublicKey,
    )) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.bindSignature,
        'Bind answer integration signature is invalid',
      );
    }
    return EzkeyBoundEnrollment._(authApiBaseUrl: baseUrl, response: response);
  }

  /// Step 2: create the device key, prove possession with the user-typed [enrollmentChallenge],
  /// and persist the enrollment once the server confirmed it with a valid signature.
  ///
  /// A wrong challenge invalidates the invitation server-side (HTTP 400
  /// `enrollment-verify-failed`). On any failure the freshly generated key is deleted and nothing
  /// is persisted.
  Future<EzkeyEnrollment> completeEnrollment(
    EzkeyBoundEnrollment bound, {
    required int enrollmentChallenge,
  }) async {
    final bind = bound.response;
    final alias = _keyAliasFactory(bind.enrollmentId);
    final devicePublicKey = await keyStore.generateKeyPair(alias);
    try {
      final devicePayload = buildEnrollmentVerifyDevicePayload(
        bind.enrollmentProofToken,
        bind.enrollmentId,
        enrollmentChallenge,
        devicePublicKey,
        deviceKeyAlgorithmEcP256,
      );
      final signed = await _signLowS(alias, devicePayload);
      final response = await _api(bound.authApiBaseUrl).verify(
        EnrollmentVerifyRequest(
          enrollmentId: bind.enrollmentId,
          challengeResponse: enrollmentChallenge,
          devicePublicKey: devicePublicKey,
          deviceKeyAlgorithm: deviceKeyAlgorithmEcP256,
          enrollmentProofTokenSigned: signed,
          devicePrivateKeyStorageTier: keyStore.storageTier.wireValue,
        ),
      );
      final resultPayload = buildEnrollmentVerifyResultPayload(
        bind.enrollmentProofToken,
        bind.enrollmentId,
        enrollmentVerifiedOutcome,
        response.enrollmentVerifyMessage,
      );
      if (!await verifyEd25519(
        resultPayload,
        response.enrollmentVerifyPayloadSignedByIntegration,
        bind.integrationPublicKey,
      )) {
        throw const EzkeyIntegrityException(
          EzkeyIntegrityCheck.verifySignature,
          'Verify answer integration signature is invalid',
        );
      }
      if (!response.active) {
        throw const EzkeyIntegrityException(
          EzkeyIntegrityCheck.verifyNotActive,
          'Verify answer did not activate the enrollment',
        );
      }
      final enrollment = EzkeyEnrollment(
        authApiBaseUrl: bound.authApiBaseUrl,
        enrollmentId: bind.enrollmentId,
        enrollmentProofToken: bind.enrollmentProofToken,
        integrationPublicKey: bind.integrationPublicKey,
        integrationKeyAlgorithm: bind.integrationKeyAlgorithm,
        deviceKeyAlias: alias,
        devicePublicKey: devicePublicKey,
        devicePrivateKeyStorageTier: keyStore.storageTier,
        enrolledAt: _clock().toUtc(),
        integrationName: bind.integrationName,
        integrationDescription: bind.integrationDescription,
        enrollmentName: bind.enrollmentName,
        tenantId: bind.tenantId,
        tenantName: bind.tenantName,
        tenantDescription: bind.tenantDescription,
        isSystemIntegration: bind.isSystemIntegration,
        adminType: bind.adminType,
      );
      await enrollmentStore.save(enrollment);
      return enrollment;
    } catch (_) {
      await _deleteKeyQuietly(alias);
      rethrow;
    }
  }

  /// Convenience: [bindEnrollment] then [completeEnrollment] (use when the challenge is already
  /// known, e.g. typed on the same screen as the scan).
  Future<EzkeyEnrollment> enroll(
    EnrollmentCode code, {
    required int enrollmentChallenge,
    String? authApiBaseUrlOverride,
  }) async {
    final bound = await bindEnrollment(
      code,
      authApiBaseUrlOverride: authApiBaseUrlOverride,
    );
    return completeEnrollment(bound, enrollmentChallenge: enrollmentChallenge);
  }

  /// Signed installation branding for an existing enrollment.
  Future<EzkeyInstanceInfo> fetchInstanceInfo(
    EzkeyEnrollment enrollment,
  ) async {
    final response = await _api(enrollment.authApiBaseUrl).instanceInfo(
      InstanceInfoRequest(
        enrollmentProofToken: enrollment.enrollmentProofToken,
      ),
    );
    if (response.enrollmentId != enrollment.enrollmentId) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.instanceInfoConsistency,
        'Instance-info answer belongs to another enrollment',
      );
    }
    final payload = buildEnrollmentInstanceInfoPayload(
      enrollmentProofToken: enrollment.enrollmentProofToken,
      enrollmentId: enrollment.enrollmentId,
      authApiPublicBaseUrl: response.authApiPublicBaseUrl,
      instanceName: response.instanceName,
      instanceDescription: response.instanceDescription,
      aboutUrl: response.aboutUrl,
    );
    if (!await verifyEd25519(
      payload,
      response.instanceInfoPayloadSignedByIntegration,
      enrollment.integrationPublicKey,
    )) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.instanceInfoSignature,
        'Instance-info integration signature is invalid',
      );
    }
    return EzkeyInstanceInfo(
      enrollmentId: response.enrollmentId,
      authApiPublicBaseUrl: response.authApiPublicBaseUrl,
      instanceName: response.instanceName,
      instanceDescription: response.instanceDescription,
      aboutUrl: response.aboutUrl,
    );
  }

  Future<List<EzkeyEnrollment>> listEnrollments() => enrollmentStore.list();

  /// Removes the enrollment record and its device key locally. The server-side enrollment stays
  /// active until an administrator revokes it (there is no device-initiated unenroll endpoint).
  Future<void> forget(EzkeyEnrollment enrollment) async {
    await enrollmentStore.delete(enrollment.localId);
    await _deleteKeyQuietly(enrollment.deviceKeyAlias);
  }

  // ---------------------------------------------------------------------------------------------
  // Auth attempts
  // ---------------------------------------------------------------------------------------------

  /// Claims the live pending auth attempt of [enrollment] that carries [code] (the number the
  /// person reads on the initiating screen, 2 to 6 digits), or returns `null` (HTTP 204) when none
  /// matches.
  ///
  /// One-shot: a returned attempt moved to `READ` on the server and will not be returned again.
  /// Each call signs a fresh random device proof token joined to the code (`token|code`); replays
  /// are rejected server-side. Never log [code].
  Future<PendingAuthAttempt?> checkPending(
    EzkeyEnrollment enrollment,
    int code,
  ) async {
    if (code < 10 || code > 999999) {
      throw const EzkeyValidationException(
        'The code must have 2 to 6 digits and no leading zero',
      );
    }
    final deviceProofToken = generateProofToken();
    final signed = await _signLowS(
      enrollment.deviceKeyAlias,
      buildPendingRequestPayload(deviceProofToken, code),
    );
    final response = await _api(enrollment.authApiBaseUrl).pending(
      PendingAuthRequest(
        enrollmentId: enrollment.enrollmentId,
        enrollmentProofToken: enrollment.enrollmentProofToken,
        deviceProofToken: deviceProofToken,
        deviceProofTokenSigned: signed,
        authAttemptChallengeResponse: code,
      ),
    );
    if (response == null) {
      return null;
    }
    final payload = buildPendingPayload(
      response.authAttemptProofToken,
      response.authAttemptId,
      code,
    );
    if (!await verifyEd25519(
      payload,
      response.authAttemptProofTokenSignedByIntegration,
      enrollment.integrationPublicKey,
    )) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.pendingSignature,
        'Pending answer integration signature is invalid',
      );
    }
    return PendingAuthAttempt(
      enrollmentLocalId: enrollment.localId,
      authAttemptId: response.authAttemptId,
      authAttemptProofToken: response.authAttemptProofToken,
      challengeCode: code,
      receivedAt: _clock().toUtc(),
    );
  }

  /// Claims the live pending auth attempt that a scanned QR designates (#1892): [code] and
  /// [selector] come from the `EZKA1` payload. Returns `null` (HTTP 204) when none matches,
  /// including a QR that was already scanned.
  ///
  /// The device signs `token|code|selector` and verifies the four-segment answer
  /// `proofToken|authAttemptId|code|eligible`; there is no fallback to the typed form. The answer
  /// must carry `authAttemptAutoAcceptEligible`, otherwise it is not an answer to a scanned pull.
  /// Never log [code] or [selector].
  Future<PendingAuthAttempt?> checkPendingScanned(
    EzkeyEnrollment enrollment,
    int code,
    String selector,
  ) async {
    if (code < 10 || code > 999999) {
      throw const EzkeyValidationException(
        'The code must have 2 to 6 digits and no leading zero',
      );
    }
    if (!RegExp(r'^[A-Za-z0-9_-]{22}$').hasMatch(selector)) {
      throw const EzkeyValidationException(
        'The selector must have 22 characters of A-Z, a-z, 0-9, _ or -',
      );
    }
    final deviceProofToken = generateProofToken();
    final signed = await _signLowS(
      enrollment.deviceKeyAlias,
      buildScannedPendingRequestPayload(deviceProofToken, code, selector),
    );
    final response = await _api(enrollment.authApiBaseUrl).pending(
      PendingAuthRequest(
        enrollmentId: enrollment.enrollmentId,
        enrollmentProofToken: enrollment.enrollmentProofToken,
        deviceProofToken: deviceProofToken,
        deviceProofTokenSigned: signed,
        authAttemptChallengeResponse: code,
        authAttemptSelector: selector,
      ),
    );
    if (response == null) {
      return null;
    }
    final eligible = response.authAttemptAutoAcceptEligible;
    if (eligible == null) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.malformedResponse,
        'Scanned pull answered without authAttemptAutoAcceptEligible',
      );
    }
    final payload = buildScannedPendingPayload(
      response.authAttemptProofToken,
      response.authAttemptId,
      code,
      eligible,
    );
    if (!await verifyEd25519(
      payload,
      response.authAttemptProofTokenSignedByIntegration,
      enrollment.integrationPublicKey,
    )) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.pendingSignature,
        'Pending answer integration signature is invalid',
      );
    }
    return PendingAuthAttempt(
      enrollmentLocalId: enrollment.localId,
      authAttemptId: response.authAttemptId,
      authAttemptProofToken: response.authAttemptProofToken,
      challengeCode: code,
      receivedAt: _clock().toUtc(),
      autoAcceptEligible: eligible,
    );
  }

  /// Polls [checkPending] every [interval] until an attempt arrives or [timeout] elapses
  /// (returns `null`). Transient [EzkeyNetworkException]s are retried; other errors propagate.
  ///
  /// The reference mobile app polls only on user action ("Check now") or while a dedicated screen
  /// is open; do not poll in the background indefinitely (battery, rate limits).
  Future<PendingAuthAttempt?> pollPending(
    EzkeyEnrollment enrollment,
    int code, {
    Duration interval = const Duration(seconds: 2),
    Duration timeout = const Duration(seconds: 60),
  }) async {
    final deadline = _clock().add(timeout);
    while (true) {
      try {
        final attempt = await checkPending(enrollment, code);
        if (attempt != null) {
          return attempt;
        }
      } on EzkeyNetworkException {
        // Retry until the deadline.
      }
      final now = _clock();
      if (!now.isBefore(deadline)) {
        return null;
      }
      final remaining = deadline.difference(now);
      await Future<void>.delayed(remaining < interval ? remaining : interval);
    }
  }

  /// Stream of claimed attempts, polling every [interval] while listened to. Cancel the
  /// subscription to stop polling. Network errors are skipped; other errors end the stream.
  Stream<PendingAuthAttempt> watchPending(
    EzkeyEnrollment enrollment,
    int code, {
    Duration interval = const Duration(seconds: 2),
  }) async* {
    while (true) {
      PendingAuthAttempt? attempt;
      try {
        attempt = await checkPending(enrollment, code);
      } on EzkeyNetworkException {
        attempt = null;
      }
      if (attempt != null) {
        yield attempt;
      }
      await Future<void>.delayed(interval);
    }
  }

  /// Approves [attempt], sending the code that selected it ([PendingAuthAttempt.challengeCode]).
  ///
  /// Returns the signed server outcome: [AuthAttemptResult.approved], or
  /// [AuthAttemptResult.failed] when the code was wrong (the attempt is then invalid). Throws
  /// [EzkeyApiException] with [EzkeyApiException.isAttemptNoLongerActionable] when the attempt was
  /// cancelled, already answered or expired.
  ///
  /// Decision lock (client behaviour contract §2): while the call runs, [attempt] is
  /// [AuthAttemptDecisionState.sending]; afterwards it is `locked` once the server answered, the
  /// outcome is unknown ([EzkeyRespondOutcomeUnknownException]) or the error is final. It goes back
  /// to `open` only when nothing was sent (signing failed) or the server refused with a retryable,
  /// classified error (429, 503 `integration-signing-unavailable`). A decision on an attempt that is
  /// not [PendingAuthAttempt.canDecide] throws [EzkeyValidationException] and sends nothing.
  Future<AuthAttemptOutcome> approve(
    EzkeyEnrollment enrollment,
    PendingAuthAttempt attempt,
  ) {
    return _respond(enrollment, attempt, accepted: true);
  }

  /// Approves [attempt] with the automatic form `proofToken|true|auto` (#1892).
  ///
  /// Allowed only when [attempt] came from [checkPendingScanned] with
  /// [PendingAuthAttempt.autoAcceptEligible] `true`; otherwise throws [EzkeyValidationException] and
  /// sends nothing. The person's opt-in on the enrollment and the protected-approval prompt are the
  /// caller's job, before this call.
  Future<AuthAttemptOutcome> approveAutomatically(
    EzkeyEnrollment enrollment,
    PendingAuthAttempt attempt,
  ) {
    if (!attempt.autoAcceptEligible) {
      throw const EzkeyValidationException(
        'The server did not offer the automatic sign-in for this attempt',
      );
    }
    return _respond(enrollment, attempt, accepted: true, automatic: true);
  }

  /// Denies [attempt]. A denial sends no code.
  Future<AuthAttemptOutcome> deny(
    EzkeyEnrollment enrollment,
    PendingAuthAttempt attempt,
  ) {
    return _respond(enrollment, attempt, accepted: false);
  }

  Future<AuthAttemptOutcome> _respond(
    EzkeyEnrollment enrollment,
    PendingAuthAttempt attempt, {
    required bool accepted,
    bool automatic = false,
  }) async {
    if (attempt.enrollmentLocalId != enrollment.localId) {
      throw const EzkeyValidationException(
        'Attempt belongs to another enrollment',
      );
    }
    if (!attempt.canDecide) {
      throw const EzkeyValidationException(
        'A decision for this attempt was already sent or is in progress',
      );
    }
    // Set synchronously, before the first await, so a second tap or a leave-as-deny that races
    // this call is refused above.
    setAuthAttemptDecisionState(attempt, AuthAttemptDecisionState.sending);

    final String signed;
    try {
      signed = await _signLowS(
        enrollment.deviceKeyAlias,
        automatic
            ? buildAutoRespondPayload(attempt.authAttemptProofToken)
            : buildRespondPayload(attempt.authAttemptProofToken, accepted),
      );
    } catch (_) {
      // Nothing was sent: the user may decide again.
      setAuthAttemptDecisionState(attempt, AuthAttemptDecisionState.open);
      rethrow;
    }

    final RespondAuthResponse response;
    try {
      response = await _api(enrollment.authApiBaseUrl).respond(
        RespondAuthRequest(
          authAttemptId: attempt.authAttemptId,
          authAttemptAccepted: accepted,
          authAttemptProofTokenSignedByDevice: signed,
          authAttemptChallengeResponse: accepted ? attempt.challengeCode : null,
          authAttemptAutoAccepted: automatic ? true : null,
        ),
      );
    } on EzkeyNetworkException catch (error) {
      // The request was handed to the transport; the server may have recorded it (Q10).
      throw _outcomeUnknown(attempt, accepted, error);
    } on EzkeyApiException catch (error) {
      if (_isAmbiguousServerError(error)) {
        throw _outcomeUnknown(attempt, accepted, error);
      }
      setAuthAttemptDecisionState(
        attempt,
        error.retryable
            ? AuthAttemptDecisionState.open
            : AuthAttemptDecisionState.locked,
      );
      rethrow;
    } catch (_) {
      setAuthAttemptDecisionState(attempt, AuthAttemptDecisionState.locked);
      rethrow;
    }
    // HTTP 200: lock before checking the result signature (contract §2.2, Q2).
    setAuthAttemptDecisionState(attempt, AuthAttemptDecisionState.locked);

    final signature = response.authAttemptProofTokenResultSignedByIntegration;
    if (signature == null) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.respondSignature,
        'Respond answer is not signed by the integration',
      );
    }
    final payload = buildRespondResultPayload(
      attempt.authAttemptProofToken,
      '${attempt.authAttemptId}',
      response.authAttemptResult,
      response.authAttemptMessage,
    );
    if (!await verifyEd25519(
      payload,
      signature,
      enrollment.integrationPublicKey,
    )) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.respondSignature,
        'Respond answer integration signature is invalid',
      );
    }
    final result = AuthAttemptResult.fromWire(response.authAttemptResult);
    if (response.authAttemptId != attempt.authAttemptId || result == null) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.respondConsistency,
        'Respond answer does not match the attempt',
      );
    }
    if (!accepted && result == AuthAttemptResult.approved) {
      throw const EzkeyIntegrityException(
        EzkeyIntegrityCheck.respondConsistency,
        'Server reported APPROVED for a denial',
      );
    }
    return AuthAttemptOutcome(
      authAttemptId: attempt.authAttemptId,
      accepted: accepted,
      result: result,
      message: response.authAttemptMessage,
    );
  }

  /// Signs [payload] with the device key [alias] and normalizes the result to low-S DER.
  ///
  /// Platform keystores (Android Keystore) return high-S for about half of all signatures, and the
  /// Auth API rejects those (SEC-012). Normalizing here means no key-store implementation has to.
  /// A malformed signature from the key store is a local-state problem: nothing is sent.
  Future<String> _signLowS(String alias, String payload) async {
    final signature = await keyStore.sign(alias, payload);
    try {
      return normalizeEcdsaDerSignatureLowS(signature);
    } on FormatException {
      throw const EzkeyLocalStateException(
        'Device key store returned a malformed signature',
      );
    }
  }

  EzkeyRespondOutcomeUnknownException _outcomeUnknown(
    PendingAuthAttempt attempt,
    bool accepted,
    EzkeyException cause,
  ) {
    setAuthAttemptDecisionState(attempt, AuthAttemptDecisionState.locked);
    return EzkeyRespondOutcomeUnknownException(
      authAttemptId: attempt.authAttemptId,
      accepted: accepted,
      cause: cause,
    );
  }

  /// A 5xx after respond was sent may follow a committed decision (contract §2.4). The two typed
  /// 503s are not ambiguous: `integration-signing-unavailable` rolls the transaction back (#844),
  /// and `audit-chain-heartbeat-degraded` rejects the request before it is processed.
  static bool _isAmbiguousServerError(EzkeyApiException error) =>
      error.statusCode >= 500 &&
      error.kind != EzkeyProblemKind.integrationSigningUnavailable &&
      error.kind != EzkeyProblemKind.auditChainDegraded;

  EzkeyAuthApi _api(String baseUrl) =>
      _apis.putIfAbsent(baseUrl, () => _apiFactory(Uri.parse(baseUrl)));

  Future<void> _deleteKeyQuietly(String alias) async {
    try {
      await keyStore.deleteKeyPair(alias);
    } on Object {
      // Best effort: a leftover key without an enrollment record is harmless.
    }
  }
}

String _defaultKeyAlias(int enrollmentId) =>
    'ezkey-device-$enrollmentId-${base64UrlEncodeBytes(generateSecureRandomBytes(9))}';
