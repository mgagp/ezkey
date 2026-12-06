import { afterEach, describe, expect, it } from 'vitest';
import i18n from 'i18next';
import '@/i18n';
import { ApiError } from './api-client';
import { getTranslatedApiError } from './api-error-i18n';
import { mapPasswordlessWaitError } from './map-passwordless-wait-error';
import enLogin from '@/locales/en/login.json';
import frLogin from '@/locales/fr/login.json';

const FALLBACK = 'fallback';
const CONNECTION_LOST = 'connection lost';

function apiError(
  status: number,
  body: Record<string, unknown>,
): ApiError {
  const detail = typeof body.detail === 'string' ? body.detail : undefined;
  const title = typeof body.title === 'string' ? body.title : undefined;
  const message = detail ?? title ?? `HTTP ${status}`;
  return new ApiError(status, body, message, body as import('./api-client').ProblemDetail);
}

describe('mapPasswordlessWaitError', () => {
  it('maps auth-rejected problem to rejected', () => {
    const err = apiError(400, {
      type: 'https://ezkey.io/problems/authentication/auth-rejected',
      title: 'Authentication Rejected',
      status: 400,
      detail: 'Device rejected the authentication request',
    });
    expect(mapPasswordlessWaitError(err, FALLBACK, CONNECTION_LOST)).toEqual({
      outcome: 'rejected',
    });
  });

  it('maps auth-expired problem to expired', () => {
    const err = apiError(400, {
      type: 'https://ezkey.io/problems/authentication/auth-expired',
      title: 'Authentication Expired',
      status: 400,
      detail: 'Authentication attempt expired - please try again',
    });
    expect(mapPasswordlessWaitError(err, FALLBACK, CONNECTION_LOST)).toEqual({
      outcome: 'expired',
    });
  });

  it('maps auth-timeout problem to error with API detail', () => {
    const err = apiError(408, {
      type: 'https://ezkey.io/problems/authentication/auth-timeout',
      title: 'Authentication Timeout',
      status: 408,
      detail: 'No device response within timeout period',
    });
    expect(mapPasswordlessWaitError(err, FALLBACK, CONNECTION_LOST)).toEqual({
      outcome: 'error',
      message: 'No device response within timeout period',
    });
  });

  it('maps HTTP 408 with unrelated type to error using getApiErrorMessage', () => {
    const err = apiError(408, {
      title: 'Timeout',
      status: 408,
      detail: 'Wait window ended',
    });
    expect(mapPasswordlessWaitError(err, FALLBACK, CONNECTION_LOST)).toEqual({
      outcome: 'error',
      message: 'Wait window ended',
    });
  });

  it('maps challenge-mismatch to error with detail (#1465)', () => {
    const err = apiError(400, {
      type: 'https://ezkey.io/problems/authentication/challenge-mismatch',
      title: 'Challenge Mismatch',
      status: 400,
      detail: 'The code entered on the device did not match',
    });
    expect(mapPasswordlessWaitError(err, FALLBACK, CONNECTION_LOST)).toEqual({
      outcome: 'error',
      message: 'The code entered on the device did not match',
    });
  });

  afterEach(async () => {
    await i18n.changeLanguage('en');
  });

  it.each([
    ['en', 'The code entered on your device did not match. Select Try Again and enter the code shown on this screen.'],
    ['fr', "Le code saisi sur votre appareil ne correspondait pas. Sélectionnez Réessayer et saisissez le code affiché à l'écran."],
  ])('shows honest challenge-mismatch copy in %s, without digits (#1465)', async (lang, expected) => {
    await i18n.changeLanguage(lang);
    const t = i18n.t.bind(i18n);
    const err = apiError(400, {
      type: 'https://ezkey.io/problems/authentication/challenge-mismatch',
      title: 'Challenge Mismatch',
      status: 400,
      detail: 'The code entered on the device did not match',
    });
    const mapped = mapPasswordlessWaitError(err, FALLBACK, CONNECTION_LOST, (e, fb) =>
      getTranslatedApiError(e, t, fb),
    );
    expect(mapped).toEqual({ outcome: 'error', message: expected });
    expect(expected).not.toMatch(/\d/);
  });

  it('maps invalid-credentials on the wait to incomplete, never to the username (#1648)', () => {
    const err = apiError(401, {
      type: 'https://ezkey.io/problems/authentication/invalid-credentials',
      title: 'Invalid Credentials',
      status: 401,
      detail: 'Invalid username or password',
    });
    expect(mapPasswordlessWaitError(err, FALLBACK, CONNECTION_LOST)).toEqual({
      outcome: 'incomplete',
    });
  });

  it.each([
    ['en', enLogin.states.error.signInIncomplete],
    ['fr', frLogin.states.error.signInIncomplete],
  ])('has sign-in incomplete copy in %s that does not blame the username (#1648)', (_lang, copy) => {
    expect(copy).toBeTruthy();
    expect(copy.toLowerCase()).not.toMatch(/username|utilisateur/);
  });

  it('maps generic ApiError to error with getApiErrorMessage', () => {
    const err = apiError(500, {
      title: 'Server Error',
      status: 500,
      detail: 'Unexpected',
    });
    expect(mapPasswordlessWaitError(err, FALLBACK, CONNECTION_LOST)).toEqual({
      outcome: 'error',
      message: 'Unexpected',
    });
  });

  it('maps TypeError to connectionLost', () => {
    expect(mapPasswordlessWaitError(new TypeError('Failed to fetch'), FALLBACK, CONNECTION_LOST)).toEqual({
      outcome: 'connectionLost',
      message: CONNECTION_LOST,
    });
  });

  it('maps unknown thrown value to connectionLost', () => {
    expect(mapPasswordlessWaitError(new Error('boom'), FALLBACK, CONNECTION_LOST)).toEqual({
      outcome: 'connectionLost',
      message: CONNECTION_LOST,
    });
  });
});

describe('expired login copy (#1586 A9)', () => {
  // A decoy and a real unanswered attempt both end as auth-expired: the copy must point at the
  // username and the device without saying which one is wrong.
  it.each([
    ['en', enLogin.states.expired.message, /username/i, /device/i, /unknown|not found|does not exist/i],
    ['fr', frLogin.states.expired.message, /nom d'utilisateur/i, /appareil/i, /inconnu|introuvable|n'existe pas/i],
  ])('%s message stays generic', (_lng, message, nameHint, deviceHint, revealing) => {
    expect(message).toMatch(nameHint);
    expect(message).toMatch(deviceHint);
    expect(message).not.toMatch(revealing);
  });
});
