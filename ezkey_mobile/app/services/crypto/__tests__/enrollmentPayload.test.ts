import {
  buildBindPayload,
  buildInstanceInfoPayload,
  buildVerifyDevicePayload,
  buildVerifyResultPayload,
} from '../enrollmentPayload';

describe('enrollmentPayload', () => {
  it('buildBindPayload joins fields and NFC-normalizes user-facing segments', () => {
    const p = buildBindPayload({
      enrollmentProofToken: 'pt',
      enrollmentId: 1,
      integrationPublicKey: 'pk',
      integrationKeyAlgorithm: 'ed25519',
      integrationName: 'caf\u0065\u0301',
      integrationDescription: 'd',
      enrollmentName: 'n',
      tenantId: 2,
      tenantName: 'tn',
      tenantDescription: 'td',
    });
    expect(p.startsWith('pt|1|pk|ed25519|')).toBe(true);
    expect(p.endsWith('|d|n|2|tn|td|false|')).toBe(true);
    expect(p).toContain('caf\u00e9');
  });

  it('buildBindPayload appends system-integration and admin-type literals', () => {
    const p = buildBindPayload({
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
    });
    expect(p).toBe('pt|1|pk|ed25519|n|d|Marie|2|tn|td|true|GLOBAL_ADMIN');
  });

  it('buildVerifyDevicePayload matches server format', () => {
    expect(buildVerifyDevicePayload('tok', 42, 123456, 'spki', 'ec-p256')).toBe(
      'tok|42|123456|spki|ec-p256',
    );
  });

  it('buildVerifyResultPayload NFC-normalizes message', () => {
    const p = buildVerifyResultPayload('tok', 9, 'VERIFIED', 'caf\u0301');
    expect(p).toBe(`tok|9|VERIFIED|${'caf\u0301'.normalize('NFC')}`);
  });

  it('buildInstanceInfoPayload matches server format with INSTANCE_INFO purpose', () => {
    const p = buildInstanceInfoPayload({
      enrollmentProofToken: 'pt',
      enrollmentId: 7,
      authApiPublicBaseUrl: 'https://auth.example',
      instanceName: 'caf\u0301e',
      instanceDescription: 'desc',
      aboutUrl: 'https://about.example',
    });
    expect(p).toBe(
      `pt|7|INSTANCE_INFO|https://auth.example|${'caf\u0301e'.normalize('NFC')}|desc|https://about.example`,
    );
  });

  it('buildInstanceInfoPayload maps null branding segments to empty strings', () => {
    expect(
      buildInstanceInfoPayload({
        enrollmentProofToken: 'pt',
        enrollmentId: 1,
        authApiPublicBaseUrl: null,
        instanceName: null,
        instanceDescription: null,
        aboutUrl: null,
      }),
    ).toBe('pt|1|INSTANCE_INFO||||');
  });
});
