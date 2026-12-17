import 'package:ezkey_dart/ezkey_dart.dart';
import 'package:test/test.dart';

/// Golden vectors shared with `ezkey-core` (`EnrollmentSignaturePayload`,
/// `AuthAttemptSignaturePayload`) and the mobile app's payload tests. The live E2E suite also
/// compares every builder with the JVM `payload-helper` oracle.
void main() {
  group('auth attempt payloads', () {
    test('pending request: deviceProofToken|code, decimal, no padding', () {
      expect(buildPendingRequestPayload('dev', 42), 'dev|42');
      expect(buildPendingRequestPayload('dev', 123456), 'dev|123456');
    });

    test('pending response: proofToken|authAttemptId|code', () {
      expect(buildPendingPayload('tok', 7, 42), 'tok|7|42');
    });

    test('scanned pending request: deviceProofToken|code|selector (#1892)', () {
      expect(
        buildScannedPendingRequestPayload('dev', 42, 'q3JtU1b7x0V2m9aKd8s4Zw'),
        'dev|42|q3JtU1b7x0V2m9aKd8s4Zw',
      );
      // the typed form is unchanged
      expect(buildPendingRequestPayload('dev', 42), 'dev|42');
    });

    test('scanned pending response: four segments, literal eligible (#1892)', () {
      expect(buildScannedPendingPayload('tok', 7, 42, true), 'tok|7|42|true');
      expect(buildScannedPendingPayload('tok', 7, 42, false), 'tok|7|42|false');
      expect(buildPendingPayload('tok', 7, 42), 'tok|7|42');
    });

    test('auto respond: proofToken|true|auto (#1892)', () {
      expect(buildAutoRespondPayload('tok'), 'tok|true|auto');
      expect(buildRespondPayload('tok', true), 'tok|true');
    });

    test('respond: token and lowercase decision', () {
      expect(buildRespondPayload('tok', true), 'tok|true');
      expect(buildRespondPayload('tok', false), 'tok|false');
    });

    test('respond-result: message NFC-normalized', () {
      expect(
        buildRespondResultPayload('tok', '42', 'APPROVED', 'Cafe\u0301'),
        'tok|42|APPROVED|Caf\u00e9',
      );
      expect(
        buildRespondResultPayload('tok', '42', 'FAILED', null),
        'tok|42|FAILED|',
      );
    });
  });

  group('enrollment payloads', () {
    test('bind: twelve segments, mobile golden vector', () {
      expect(
        buildEnrollmentBindPayload(
          enrollmentProofToken: 'pt',
          enrollmentId: 1,
          integrationPublicKey: 'pk',
          integrationKeyAlgorithm: 'ed25519',
          integrationName: 'n',
          integrationDescription: 'd',
          enrollmentName: 'Marie',
          tenantId: 2,
          tenantName: 'tn',
          tenantDescription: 'td',
          isSystemIntegration: true,
          adminType: 'GLOBAL_ADMIN',
        ),
        'pt|1|pk|ed25519|n|d|Marie|2|tn|td|true|GLOBAL_ADMIN',
      );
    });

    test(
      'bind: optional fields empty, isSystemIntegration defaults to false',
      () {
        final payload = buildEnrollmentBindPayload(
          enrollmentProofToken: 't',
          enrollmentId: 1,
          integrationPublicKey: 'ipk',
          integrationKeyAlgorithm: 'ed25519',
          integrationName: 'Cafe\u0301',
          tenantId: 9,
        );
        expect(payload, 't|1|ipk|ed25519|Caf\u00e9|||9|||false|');
        expect(payload.split('|'), hasLength(12));
      },
    );

    test('verify device payload', () {
      expect(
        buildEnrollmentVerifyDevicePayload(
          'pt',
          7,
          123456,
          'spki',
          deviceKeyAlgorithmEcP256,
        ),
        'pt|7|123456|spki|ec-p256',
      );
    });

    test('verify result payload', () {
      expect(
        buildEnrollmentVerifyResultPayload(
          'pt',
          2,
          enrollmentVerifiedOutcome,
          'Cafe\u0301',
        ),
        'pt|2|VERIFIED|Caf\u00e9',
      );
    });

    test('instance-info payload: purpose literal, URL not normalized', () {
      expect(
        buildEnrollmentInstanceInfoPayload(
          enrollmentProofToken: 'pt',
          enrollmentId: 3,
          authApiPublicBaseUrl: 'https://auth.example.org',
          instanceName: 'Cafe\u0301',
          aboutUrl: 'https://example.org/a',
        ),
        'pt|3|INSTANCE_INFO|https://auth.example.org|Caf\u00e9||https://example.org/a',
      );
      expect(
        buildEnrollmentInstanceInfoPayload(
          enrollmentProofToken: 'pt',
          enrollmentId: 3,
        ),
        'pt|3|$instanceInfoPurpose||||',
      );
    });
  });
}
