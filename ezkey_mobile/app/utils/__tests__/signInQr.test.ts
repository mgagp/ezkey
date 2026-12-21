import {isSignInQrText, parseSignInQr, signInRouteHint} from '../signInQr';

const SELECTOR = 'q3JtU1b7x0V2m9aKd8s4Zw';

describe('parseSignInQr (#1892)', () => {
  it('parses the frozen format, with the Auth API URL as the remainder', () => {
    expect(
      parseSignInQr(`EZKA2|8TwuT20EDLaFxFkYPaqn0A|57|${SELECTOR}|https://auth.example.org/`),
    ).toEqual({
      kind: 'sign_in',
      qr: {
        routeHint: '8TwuT20EDLaFxFkYPaqn0A',
        rawAuthUrl: 'https://auth.example.org/',
        code: 57,
        selector: SELECTOR,
        authUrl: 'https://auth.example.org',
      },
    });
  });

  it('accepts the development loopback URL like an enrollment invitation does', () => {
    const result = parseSignInQr(
      `EZKA2|8TwuT20EDLaFxFkYPaqn0A|123456|${SELECTOR}|http://localhost:8080`,
    );
    expect(result).toEqual({
      kind: 'sign_in',
      qr: {
        routeHint: '8TwuT20EDLaFxFkYPaqn0A',
        rawAuthUrl: 'http://localhost:8080',
        code: 123456,
        selector: SELECTOR,
        authUrl: 'http://localhost:8080',
      },
    });
  });

  it('normalizes the host but hashes the original URL including encoded path data', () => {
    const url = 'https://AUTH.example.org:443/tenant%2F@a/';
    const raw = 'EZKA2|8TwuT20EDLaFxFkYPaqn0A|42|' + SELECTOR + '|';
    expect(parseSignInQr(raw + url)).toMatchObject({
      kind: 'sign_in', qr: {rawAuthUrl: url, authUrl: 'https://auth.example.org/tenant%2F@a'},
    });
    for (const bad of ['name@host', 'host?a', 'host#b', 'host:90000', 'host:xyz', 'host/%ZZ']) {
      expect(parseSignInQr(raw + 'https://' + bad)).toEqual({kind: 'invalid'});
    }
  });

  it('leaves text without the prefix to the other paths', () => {
    expect(parseSignInQr('{"enrollmentProofToken":"x","authUrl":"https://a.example"}')).toEqual({
      kind: 'not_sign_in',
    });
    expect(parseSignInQr('57')).toEqual({kind: 'not_sign_in'});
    expect(parseSignInQr('EZKA1|3|42|old|https://a.example')).toEqual({kind: 'invalid'});
    expect(isSignInQrText('EZKA3|')).toBe(true);
    expect(isSignInQrText('{"a":1}')).toBe(false);
    expect(isSignInQrText(' EZKA2|')).toBe(true);
  });

  it('agrees with the Java renderer on the SPKI text vector', () => {
    const qr = {
      selector: 'AAECAwQFBgcICQoLDA0ODw',
      code: 42,
      rawAuthUrl: 'https://auth.example.org',
    };
    const key =
      'MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEHV3fn1nOPpqTNHs1dZz3hrJEvn40SrGStTfeL2cztynmtzqHlHiOdYI7MQcohE65sKpvC4einoUiPNNWa8FO6Q==';
    expect(signInRouteHint(qr, key)).toBe('8TwuT20EDLaFxFkYPaqn0A');
    expect(signInRouteHint({...qr, selector: SELECTOR}, key)).not.toBe('8TwuT20EDLaFxFkYPaqn0A');
  });

  // Rule 5: a payload that starts with EZKA2 and does not parse is refused, never pulled.
  it.each([
    ['missing segments', `EZKA2|8TwuT20EDLaFxFkYPaqn0A|57|${SELECTOR}`],
    ['prefix glued to the id', `EZKA212|57|${SELECTOR}|https://a.example`],
    ['padded code', `EZKA2|8TwuT20EDLaFxFkYPaqn0A|057|${SELECTOR}|https://a.example`],
    ['one-digit code', `EZKA2|8TwuT20EDLaFxFkYPaqn0A|7|${SELECTOR}|https://a.example`],
    ['seven-digit code', `EZKA2|8TwuT20EDLaFxFkYPaqn0A|1234567|${SELECTOR}|https://a.example`],
    ['non-numeric code', `EZKA2|8TwuT20EDLaFxFkYPaqn0A|5x|${SELECTOR}|https://a.example`],
    ['padded hint', `EZKA2|012|57|${SELECTOR}|https://a.example`],
    ['empty hint', `EZKA2||57|${SELECTOR}|https://a.example`],
    ['short selector', 'EZKA2|8TwuT20EDLaFxFkYPaqn0A|57|q3JtU1b7x0V2m9aKd8s4Z|https://a.example'],
    ['padded selector', 'EZKA2|8TwuT20EDLaFxFkYPaqn0A|57|q3JtU1b7x0V2m9aKd8s4Z=|https://a.example'],
    [
      'non-canonical selector',
      'EZKA2|8TwuT20EDLaFxFkYPaqn0A|57|q3JtU1b7x0V2m9aKd8s4Zx|https://a.example',
    ],
    [
      'non-canonical hint',
      `EZKA2|8TwuT20EDLaFxFkYPaqn0B|57|${SELECTOR}|https://a.example`,
    ],
    [
      'standard Base64 selector',
      'EZKA2|8TwuT20EDLaFxFkYPaqn0A|57|q3JtU1b7x0V2m9aKd8s4+w|https://a.example',
    ],
    [
      'plain HTTP to a remote host',
      `EZKA2|8TwuT20EDLaFxFkYPaqn0A|57|${SELECTOR}|http://auth.example.org`,
    ],
    ['empty URL', `EZKA2|8TwuT20EDLaFxFkYPaqn0A|57|${SELECTOR}|`],
    ['URL with a pipe', `EZKA2|8TwuT20EDLaFxFkYPaqn0A|57|${SELECTOR}|https://a.example/x|y`],
  ])('refuses %s', (_label, text) => {
    expect(parseSignInQr(text)).toEqual({kind: 'invalid'});
  });
});
