import {isSignInQrText, parseSignInQr} from '../signInQr';

const SELECTOR = 'q3JtU1b7x0V2m9aKd8s4Zw';

describe('parseSignInQr (#1892)', () => {
  it('parses the frozen format, with the Auth API URL as the remainder', () => {
    expect(parseSignInQr(`EZKA1|12|57|${SELECTOR}|https://auth.example.org/`)).toEqual({
      kind: 'sign_in',
      qr: {
        integrationId: '12',
        code: 57,
        selector: SELECTOR,
        authUrl: 'https://auth.example.org',
      },
    });
  });

  it('accepts the development loopback URL like an enrollment invitation does', () => {
    const result = parseSignInQr(`EZKA1|3|123456|${SELECTOR}|http://localhost:8080`);
    expect(result).toEqual({
      kind: 'sign_in',
      qr: {integrationId: '3', code: 123456, selector: SELECTOR, authUrl: 'http://localhost:8080'},
    });
  });

  it('leaves text without the prefix to the other paths', () => {
    expect(parseSignInQr('{"enrollmentProofToken":"x","authUrl":"https://a.example"}')).toEqual({
      kind: 'not_sign_in',
    });
    expect(parseSignInQr('57')).toEqual({kind: 'not_sign_in'});
    // Another version is not this format: it falls to the generic "not a sign-in code".
    expect(parseSignInQr(`EZKA2|12|57|${SELECTOR}|https://a.example`)).toEqual({kind: 'not_sign_in'});
    expect(isSignInQrText('{"a":1}')).toBe(false);
    expect(isSignInQrText(' EZKA1|')).toBe(true);
  });

  // Rule 5: a payload that starts with EZKA1 and does not parse is refused, never pulled.
  it.each([
    ['missing segments', `EZKA1|12|57|${SELECTOR}`],
    ['prefix glued to the id', `EZKA112|57|${SELECTOR}|https://a.example`],
    ['padded code', `EZKA1|12|057|${SELECTOR}|https://a.example`],
    ['one-digit code', `EZKA1|12|7|${SELECTOR}|https://a.example`],
    ['seven-digit code', `EZKA1|12|1234567|${SELECTOR}|https://a.example`],
    ['non-numeric code', `EZKA1|12|5x|${SELECTOR}|https://a.example`],
    ['padded integration id', `EZKA1|012|57|${SELECTOR}|https://a.example`],
    ['empty integration id', `EZKA1||57|${SELECTOR}|https://a.example`],
    ['short selector', 'EZKA1|12|57|q3JtU1b7x0V2m9aKd8s4Z|https://a.example'],
    ['padded selector', 'EZKA1|12|57|q3JtU1b7x0V2m9aKd8s4Z=|https://a.example'],
    ['standard Base64 selector', 'EZKA1|12|57|q3JtU1b7x0V2m9aKd8s4+w|https://a.example'],
    ['plain HTTP to a remote host', `EZKA1|12|57|${SELECTOR}|http://auth.example.org`],
    ['empty URL', `EZKA1|12|57|${SELECTOR}|`],
    ['URL with a pipe', `EZKA1|12|57|${SELECTOR}|https://a.example/x|y`],
  ])('refuses %s', (_label, text) => {
    expect(parseSignInQr(text)).toEqual({kind: 'invalid'});
  });
});
