/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * RFC 9457 Problem Details parser and user-facing Auth API error tests.
 */

import {
  AUTH_ATTEMPT_EXPIRED_TYPE,
  AUTH_ATTEMPT_STATE_CONFLICT_TYPE,
  INTEGRATION_SIGNING_UNAVAILABLE_TYPE,
  UNSUPPORTED_PROTOCOL_GENERATION_TYPE,
  catalogKeyForAuthApiProblemType,
  isAuthAttemptBindingFailed,
  isAuthAttemptStateConflict,
  isEzkeyProblemType,
  outdatedSideFromError,
  parseAuthApiProblemDetail,
  resolveAuthApiUserFacingOutcome,
  userFacingAuthApiError,
} from '../authApiProblem';

const FALLBACK = 'Request failed.';
const STATE_CONFLICT_MSG =
  'This request is no longer active. No action is required.';
const ATTEMPT_EXPIRED_MSG = 'Cette demande a expiré.';
const SIGNING_UNAVAILABLE_MSG =
  'Authentication signing is temporarily unavailable. Try again later.';

const CATALOG = {
  fallback: FALLBACK,
  stateConflict: STATE_CONFLICT_MSG,
  attemptExpired: ATTEMPT_EXPIRED_MSG,
  integrationSigningUnavailable: SIGNING_UNAVAILABLE_MSG,
};

const CLOUDFLARE_1020_BODY = {
  type: 'https://developers.cloudflare.com/support/troubleshooting/http-status-codes/cloudflare-1xxx-errors/error-1020/',
  title: 'Error 1020',
  status: 403,
  detail: 'Access denied. Contact the site owner if you believe this is a mistake.',
  cloudflare_error: true,
  retryable: false,
  ray_id: '0123456789abcdef',
  what_you_should_do: 'Do not retry. Contact the site owner.',
};

function httpErrorWithData(
  data: unknown,
  status = 400,
): {response: {status: number; data: unknown}} {
  return {response: {status, data}};
}

describe('outdatedSideFromError (#2036)', () => {
  const refusal = (supportedGenerations?: unknown) =>
    httpErrorWithData({
      type: UNSUPPORTED_PROTOCOL_GENERATION_TYPE,
      title: 'Protocol generation not supported',
      status: 400,
      supportedGenerations,
    });

  it('says which side is behind', () => {
    expect(outdatedSideFromError(refusal([0]))).toBe('serverOutdated');
    expect(outdatedSideFromError(refusal([2]))).toBe('appOutdated');
    expect(outdatedSideFromError(refusal([2, 3]))).toBe('appOutdated');
  });

  it.each([[undefined], [null], [[]], ['2'], [['2']], [[1.5]], [{}], [[1]], [[0, 2]]])(
    'stays generic when the server list does not settle it: %j',
    supported => {
      expect(outdatedSideFromError(refusal(supported))).toBeUndefined();
    },
  );

  it('ignores every other error', () => {
    expect(outdatedSideFromError(new Error('network'))).toBeUndefined();
    expect(
      outdatedSideFromError(
        httpErrorWithData({type: AUTH_ATTEMPT_EXPIRED_TYPE, supportedGenerations: [2]}, 409),
      ),
    ).toBeUndefined();
    expect(outdatedSideFromError(httpErrorWithData(CLOUDFLARE_1020_BODY, 403))).toBeUndefined();
  });
});

describe('parseAuthApiProblemDetail', () => {
  it('parses type, title, detail, and status', () => {
    expect(
      parseAuthApiProblemDetail({
        type: 'https://ezkey.example/problems/enrollment-not-found',
        title: 'Enrollment not found',
        status: 404,
        detail: 'No enrollment matches the given id.',
      }),
    ).toEqual({
      type: 'https://ezkey.example/problems/enrollment-not-found',
      title: 'Enrollment not found',
      status: 404,
      detail: 'No enrollment matches the given id.',
    });
  });

  it('accepts a body that has title without type', () => {
    expect(parseAuthApiProblemDetail({title: 'Bad Request', status: 400})).toEqual({
      title: 'Bad Request',
      status: 400,
    });
  });

  it('accepts a body that has type without title', () => {
    expect(parseAuthApiProblemDetail({type: 'about:blank'})).toEqual({
      type: 'about:blank',
    });
  });

  it('returns null for non-objects', () => {
    expect(parseAuthApiProblemDetail(null)).toBeNull();
    expect(parseAuthApiProblemDetail('not-json')).toBeNull();
    expect(parseAuthApiProblemDetail(404)).toBeNull();
  });

  it('returns null when neither type nor title is a string', () => {
    expect(parseAuthApiProblemDetail({status: 500, detail: 'oops'})).toBeNull();
    expect(parseAuthApiProblemDetail({})).toBeNull();
  });
});

describe('isEzkeyProblemType', () => {
  it('accepts Auth catalog and system types under https://ezkey.io/problems/', () => {
    expect(isEzkeyProblemType('https://ezkey.io/problems/auth/auth-attempt-binding-failed')).toBe(
      true,
    );
    expect(isEzkeyProblemType('https://ezkey.io/problems/system/audit-chain-heartbeat-degraded')).toBe(
      true,
    );
  });

  it('rejects Cloudflare, about:blank, example fixtures, and the bare namespace', () => {
    expect(isEzkeyProblemType(CLOUDFLARE_1020_BODY.type)).toBe(false);
    expect(isEzkeyProblemType('about:blank')).toBe(false);
    expect(isEzkeyProblemType('https://ezkey.example/problems/enrollment-not-found')).toBe(false);
    expect(isEzkeyProblemType('https://ezkey.io/problems')).toBe(false);
    expect(isEzkeyProblemType('https://ezkey.io/problems/')).toBe(false);
    expect(isEzkeyProblemType(undefined)).toBe(false);
  });
});

describe('catalogKeyForAuthApiProblemType', () => {
  it('maps known Auth types to catalog keys (#844 Marc m1: unified state-conflict)', () => {
    expect(catalogKeyForAuthApiProblemType(AUTH_ATTEMPT_STATE_CONFLICT_TYPE)).toBe('stateConflict');
    expect(catalogKeyForAuthApiProblemType(AUTH_ATTEMPT_EXPIRED_TYPE)).toBe('attemptExpired');
    expect(catalogKeyForAuthApiProblemType(INTEGRATION_SIGNING_UNAVAILABLE_TYPE)).toBe(
      'integrationSigningUnavailable',
    );
    expect(catalogKeyForAuthApiProblemType('https://ezkey.io/problems/auth/other')).toBe('generic');
    // Former respond-before-read / resource-not-found types are no longer distinct client keys.
    expect(
      catalogKeyForAuthApiProblemType(
        'https://ezkey.io/problems/auth/auth-attempt-respond-before-read',
      ),
    ).toBe('generic');
    expect(
      catalogKeyForAuthApiProblemType('https://ezkey.io/problems/auth/resource-not-found'),
    ).toBe('generic');
  });
});

describe('userFacingAuthApiError', () => {
  it('never surfaces trapped server detail for Ezkey types — uses local catalog (#844)', () => {
    const trappedDetail = 'Cannot respond: status is no longer READ — internal id=999';
    const error = httpErrorWithData({
      type: 'https://ezkey.io/problems/auth/auth-attempt-binding-failed',
      title: 'Authentication request binding failed',
      status: 400,
      detail: trappedDetail,
    });
    expect(userFacingAuthApiError(error, CATALOG)).toBe(FALLBACK);
    expect(userFacingAuthApiError(error, CATALOG)).not.toContain('internal id');
    expect(userFacingAuthApiError(error, CATALOG)).not.toContain(trappedDetail);
  });

  it('uses fallback for non-Ezkey and non-problem bodies', () => {
    expect(userFacingAuthApiError(httpErrorWithData(CLOUDFLARE_1020_BODY, 403), CATALOG)).toBe(
      FALLBACK,
    );
    expect(
      userFacingAuthApiError(httpErrorWithData('<html><body>Error 1020</body></html>', 403), CATALOG),
    ).toBe(FALLBACK);
    expect(userFacingAuthApiError(httpErrorWithData(null, 502), CATALOG)).toBe(FALLBACK);
    expect(userFacingAuthApiError(new Error('Network Error'), CATALOG)).toBe(FALLBACK);
    expect(userFacingAuthApiError('not-json', CATALOG)).toBe(FALLBACK);
  });

  it('maps auth-attempt-state-conflict to the neutral inactive message (#833 Patrick)', () => {
    const error = httpErrorWithData(
      {
        type: AUTH_ATTEMPT_STATE_CONFLICT_TYPE,
        title: 'Authentication attempt state conflict',
        status: 409,
        detail: 'Cannot respond: status is no longer READ',
      },
      409,
    );
    expect(userFacingAuthApiError(error, CATALOG)).toBe(STATE_CONFLICT_MSG);
    expect(userFacingAuthApiError(error, CATALOG)).not.toContain('READ');
  });

  it('supports legacy (fallback, stateConflict) string overload', () => {
    const error = httpErrorWithData(
      {
        type: AUTH_ATTEMPT_STATE_CONFLICT_TYPE,
        status: 409,
        detail: 'must not surface',
      },
      409,
    );
    expect(userFacingAuthApiError(error, FALLBACK, STATE_CONFLICT_MSG)).toBe(STATE_CONFLICT_MSG);
  });
});

describe('resolveAuthApiUserFacingOutcome / isAuthAttemptStateConflict', () => {
  it('marks state conflict as non-retryable with the neutral message', () => {
    const error = httpErrorWithData(
      {
        type: AUTH_ATTEMPT_STATE_CONFLICT_TYPE,
        title: 'Authentication attempt state conflict',
        status: 409,
        detail: 'Server detail must not surface',
      },
      409,
    );
    expect(isAuthAttemptStateConflict(error)).toBe(true);
    expect(resolveAuthApiUserFacingOutcome(error, CATALOG)).toEqual({
      message: STATE_CONFLICT_MSG,
      retryable: false,
    });
  });

  it('marks auth-attempt-expired as non-retryable with neutral expired copy (#895 M1)', () => {
    const error = httpErrorWithData(
      {
        type: AUTH_ATTEMPT_EXPIRED_TYPE,
        title: 'Authentication attempt expired',
        status: 409,
        detail: 'Server detail must not surface',
      },
      409,
    );
    expect(isAuthAttemptStateConflict(error)).toBe(false);
    expect(catalogKeyForAuthApiProblemType(AUTH_ATTEMPT_EXPIRED_TYPE)).toBe('attemptExpired');
    expect(resolveAuthApiUserFacingOutcome(error, CATALOG)).toEqual({
      message: ATTEMPT_EXPIRED_MSG,
      retryable: false,
    });
    expect(resolveAuthApiUserFacingOutcome(error, CATALOG).message).not.toContain('Server detail');
  });

  it('marks integration-signing-unavailable as retryable with local catalog text (#844)', () => {
    const error = httpErrorWithData(
      {
        type: INTEGRATION_SIGNING_UNAVAILABLE_TYPE,
        title: 'Service unavailable',
        status: 503,
        detail: 'Authentication signing is temporarily unavailable. Retry later.',
      },
      503,
    );
    expect(resolveAuthApiUserFacingOutcome(error, CATALOG)).toEqual({
      message: SIGNING_UNAVAILABLE_MSG,
      retryable: true,
    });
  });

  it('marks a 409 of another type as retryable (#844)', () => {
    const error = httpErrorWithData(
      {
        type: 'https://ezkey.io/problems/auth/enrollment-already-bound',
        title: 'Conflict',
        status: 409,
        detail: 'must not surface',
      },
      409,
    );
    expect(isAuthAttemptStateConflict(error)).toBe(false);
    expect(resolveAuthApiUserFacingOutcome(error, CATALOG)).toEqual({
      message: FALLBACK,
      retryable: true,
    });
    expect(resolveAuthApiUserFacingOutcome(error, CATALOG).message).not.toContain('must not');
  });

  it('marks other Ezkey problems as retryable with local fallback only', () => {
    const error = httpErrorWithData({
      type: 'https://ezkey.io/problems/auth/auth-attempt-binding-failed',
      title: 'Authentication request binding failed',
      status: 400,
      detail: 'The authentication request could not be processed.',
    });
    expect(isAuthAttemptStateConflict(error)).toBe(false);
    expect(resolveAuthApiUserFacingOutcome(error, CATALOG)).toEqual({
      message: FALLBACK,
      retryable: true,
    });
  });
});

describe('isAuthAttemptBindingFailed', () => {
  it('detects the binding-failed problem type returned by pending for a dead enrollment', () => {
    const error = {
      response: {
        status: 400,
        data: {type: ' https://ezkey.io/problems/auth/auth-attempt-binding-failed ', title: 'Bad'},
      },
    };
    expect(isAuthAttemptBindingFailed(error)).toBe(true);
  });

  it('is false for transport errors, other problem types, and non-problem bodies', () => {
    expect(isAuthAttemptBindingFailed(new Error('Network Error'))).toBe(false);
    expect(isAuthAttemptBindingFailed({response: undefined})).toBe(false);
    expect(
      isAuthAttemptBindingFailed({
        response: {status: 409, data: {type: AUTH_ATTEMPT_STATE_CONFLICT_TYPE}},
      }),
    ).toBe(false);
    expect(isAuthAttemptBindingFailed({response: {status: 400, data: 'oops'}})).toBe(false);
  });
});
