jest.mock('../nativeCrypto', () => ({
  isNativeCryptoLinked: true,
  nativeCrypto: {getPublicKey: jest.fn()},
}));

import {cryptoService} from '../cryptoService';
import {nativeCrypto} from '../nativeCrypto';

const mockGetPublicKey = jest.mocked(nativeCrypto.getPublicKey);

describe('cryptoService.requireEnrollmentKeyPair', () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  it('resolves when the key pair exists', async () => {
    mockGetPublicKey.mockResolvedValue('spki');

    await expect(cryptoService.requireEnrollmentKeyPair('e1')).resolves.toBeUndefined();
  });

  it('reports a missing key only for EZK_KEY_NOT_FOUND', async () => {
    mockGetPublicKey.mockRejectedValue(Object.assign(new Error('gone'), {code: 'EZK_KEY_NOT_FOUND'}));

    await expect(cryptoService.requireEnrollmentKeyPair('e1')).rejects.toMatchObject({
      name: 'ENROLLMENT_KEY_MISSING',
      message: 'ENROLLMENT_KEY_MISSING',
    });
  });

  it('rethrows any other native failure unchanged (a locked Keychain is not a lost key)', async () => {
    const locked = Object.assign(new Error('Keychain locked'), {code: 'EZK_PUBLIC_KEY_ERROR'});
    mockGetPublicKey.mockRejectedValue(locked);

    await expect(cryptoService.requireEnrollmentKeyPair('e1')).rejects.toBe(locked);
  });

  it('rethrows an error that carries no native code', async () => {
    const plain = new Error('bridge down');
    mockGetPublicKey.mockRejectedValue(plain);

    await expect(cryptoService.requireEnrollmentKeyPair('e1')).rejects.toBe(plain);
  });
});
