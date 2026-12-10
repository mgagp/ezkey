import { describe, expect, it } from 'vitest';
import i18n from 'i18next';
import '@/i18n';
import { ApiError, type ProblemDetail } from './api-client';
import {
  EZKEY_PROBLEM_TYPE_BASE,
  getTranslatedApiError,
  parseProblemParameters,
  problemTypeToTranslationKey,
} from './api-error-i18n';

describe('problemTypeToTranslationKey', () => {
  it('returns null for missing or non-Ezkey URIs', () => {
    expect(problemTypeToTranslationKey(undefined)).toBeNull();
    expect(problemTypeToTranslationKey('')).toBeNull();
    expect(problemTypeToTranslationKey('https://example.com/problems/foo')).toBeNull();
    expect(problemTypeToTranslationKey(`${EZKEY_PROBLEM_TYPE_BASE}`)).toBeNull();
    expect(problemTypeToTranslationKey(`${EZKEY_PROBLEM_TYPE_BASE}/`)).toBeNull();
  });

  it('maps authentication and admin problem types (Option B)', () => {
    expect(
      problemTypeToTranslationKey(`${EZKEY_PROBLEM_TYPE_BASE}/authentication/invalid-credentials`),
    ).toBe('authentication.invalid-credentials');
    expect(
      problemTypeToTranslationKey(`${EZKEY_PROBLEM_TYPE_BASE}/admin/validation-failed`),
    ).toBe('admin.validation-failed');
  });

  it('trims whitespace', () => {
    expect(
      problemTypeToTranslationKey(`  ${EZKEY_PROBLEM_TYPE_BASE}/authentication/auth-timeout  `),
    ).toBe('authentication.auth-timeout');
  });

  it('rejects empty or ambiguous path segments', () => {
    expect(problemTypeToTranslationKey(`${EZKEY_PROBLEM_TYPE_BASE}/authentication//foo`)).toBeNull();
  });
});

describe('getTranslatedApiError', () => {
  it('uses errors namespace when key exists, else detail', async () => {
    await i18n.changeLanguage('en');
    const err = new ApiError(
      401,
      {},
      'English detail from server',
      {
        type: `${EZKEY_PROBLEM_TYPE_BASE}/authentication/invalid-credentials`,
        detail: 'English detail from server',
      },
    );
    const t = i18n.t.bind(i18n);
    expect(getTranslatedApiError(err, t, 'fallback')).toBe('Invalid username.');
  });

  it('prefers curated i18n over English detail for domain.integration-has-enrollments (quick win)', async () => {
    await i18n.changeLanguage('fr');
    const err = new ApiError(
      409,
      {},
      'Cannot delete integration: it has one or more enrollments...',
      {
        type: `${EZKEY_PROBLEM_TYPE_BASE}/domain/integration-has-enrollments`,
        detail:
          'Cannot delete integration: it has one or more enrollments. Remove or revoke enrollments first.',
      },
    );
    const t = i18n.t.bind(i18n);
    expect(getTranslatedApiError(err, t, 'fallback')).toBe(
      "Impossible de supprimer cette intégration tant qu'il existe des enrôlements. Retirez ou révoquez les enrôlements d'abord.",
    );
  });

  it('prefers server detail over generic i18n for admin.invalid-argument', async () => {
    await i18n.changeLanguage('fr');
    const err = new ApiError(
      400,
      {},
      'Tenant name already exists: X',
      {
        type: `${EZKEY_PROBLEM_TYPE_BASE}/admin/invalid-argument`,
        title: 'Invalid argument',
        detail: 'Tenant name already exists: La Ferme des Licornes',
      },
    );
    const t = i18n.t.bind(i18n);
    expect(getTranslatedApiError(err, t, 'fallback')).toBe(
      'Tenant name already exists: La Ferme des Licornes',
    );
  });

  it('falls back to getApiErrorMessage when no translation for type', () => {
    const err = new ApiError(
      400,
      {},
      'Only detail',
      {
        type: `${EZKEY_PROBLEM_TYPE_BASE}/domain/unknown-problem-for-pilot`,
        detail: 'Only detail',
      },
    );
    const t = i18n.t.bind(i18n);
    expect(getTranslatedApiError(err, t, 'fallback')).toBe('Only detail');
  });

  it('returns fallback for non-ApiError', () => {
    const t = i18n.t.bind(i18n);
    expect(getTranslatedApiError(new Error('x'), t, 'fb')).toBe('fb');
  });

  it('interpolates RFC 9457 parameters when translation exists (en)', async () => {
    await i18n.changeLanguage('en');
    const err = new ApiError(
      400,
      {},
      'Maximum global administrators reached (3). Cannot create more.',
      {
        type: `${EZKEY_PROBLEM_TYPE_BASE}/admin-provisioning/global-admin-limit-reached`,
        detail: 'Maximum global administrators reached (3). Cannot create more.',
        parameters: { maxGlobalAdmins: 3 },
      },
    );
    const t = i18n.t.bind(i18n);
    expect(getTranslatedApiError(err, t, 'fallback')).toBe(
      'Maximum global administrators reached (3). Cannot create more.',
    );
  });

  it('interpolates RFC 9457 parameters when translation exists (fr)', async () => {
    await i18n.changeLanguage('fr');
    const err = new ApiError(
      400,
      {},
      'English detail',
      {
        type: `${EZKEY_PROBLEM_TYPE_BASE}/admin-provisioning/global-admin-limit-reached`,
        detail: 'Maximum global administrators reached (3). Cannot create more.',
        parameters: { maxGlobalAdmins: 3 },
      },
    );
    const t = i18n.t.bind(i18n);
    expect(getTranslatedApiError(err, t, 'fallback')).toBe(
      "Nombre maximal d'administrateurs globaux atteint (3). Impossible d'en créer davantage.",
    );
  });

  it('maps page-size-exceeded and interpolates maximum and requested (#1586 E6)', async () => {
    const problem = {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/admin/page-size-exceeded`,
      detail: 'The page size must not exceed 100.',
      parameters: { maximum: 100, requested: 500 },
    };
    const t = i18n.t.bind(i18n);

    await i18n.changeLanguage('en');
    expect(getTranslatedApiError(new ApiError(400, {}, 'x', problem), t, 'fallback')).toBe(
      'A page can hold at most 100 rows (requested 500). Use pagination or narrow the filters.',
    );
    await i18n.changeLanguage('fr');
    expect(getTranslatedApiError(new ApiError(400, {}, 'x', problem), t, 'fallback')).toBe(
      'Une page peut contenir au plus 100 lignes (500 demandées). Utilisez la pagination ou restreignez les filtres.',
    );
  });

  it('falls back to detail when page-size-exceeded has no parameters (#1586 E6)', async () => {
    await i18n.changeLanguage('en');
    const err = new ApiError(400, {}, 'x', {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/admin/page-size-exceeded`,
      detail: 'The page size must not exceed 100.',
    });
    const t = i18n.t.bind(i18n);
    expect(getTranslatedApiError(err, t, 'fallback')).toBe('The page size must not exceed 100.');
  });

  it('tells the operator what to do when a deactivated enrollment holds the name (#1404)', async () => {
    await i18n.changeLanguage('fr');
    const t = i18n.t.bind(i18n);
    const err = new ApiError(409, {}, 'English detail', {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/enrollment/deactivated-enrollment-holds-name`,
      detail: 'A deactivated enrollment already uses this name on this integration.',
      parameters: { existingEnrollmentId: 16 },
    });
    expect(getTranslatedApiError(err, t, 'generic')).toBe(
      "Un enrôlement désactivé utilise déjà ce nom sur cette intégration. Réactivez-le, ou révoquez-le pour remplacer l'appareil.",
    );
    expect(parseProblemParameters(err.problemDetail)?.existingEnrollmentId).toBe(16);
  });

  it('prefers the curated re-enroll copy over an English detail that names a status', async () => {
    const detail = 'Only a revoked enrollment can be re-enrolled. Current status: CREATED';
    const err = new ApiError(409, {}, detail, {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/enrollment/reenroll-source-not-revoked`,
      detail,
    });
    const t = i18n.t.bind(i18n);
    await i18n.changeLanguage('en');
    expect(getTranslatedApiError(err, t, 'fallback')).toBe(
      'Only a revoked enrollment can be re-enrolled. Refresh the page.',
    );
    expect(getTranslatedApiError(err, t, 'fallback')).not.toContain('CREATED');
    await i18n.changeLanguage('fr');
    expect(getTranslatedApiError(err, t, 'fallback')).toBe(
      'Seul un enrôlement révoqué peut être ré-enrôlé. Actualisez la page.',
    );
    expect(getTranslatedApiError(err, t, 'fallback')).not.toContain('CREATED');
  });

  it('prefers locale copy over a Retry-After detail for admin.rate-limit-exceeded (#1621)', async () => {
    const detail = 'Too many requests. Retry after the delay given in Retry-After.';
    const err = new ApiError(429, {}, detail, {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/admin/rate-limit-exceeded`,
      detail,
    });
    const t = i18n.t.bind(i18n);

    await i18n.changeLanguage('en');
    expect(getTranslatedApiError(err, t, 'fallback')).toBe(
      'Too many requests. Please wait and try again.',
    );
    await i18n.changeLanguage('fr');
    expect(getTranslatedApiError(err, t, 'fallback')).toBe(
      'Trop de requêtes. Veuillez patienter et réessayer.',
    );
    expect(getTranslatedApiError(err, t, 'fallback')).not.toContain('Retry-After');
  });

  it('uses the French pending-attempt problem copy instead of a generic error', async () => {
    await i18n.changeLanguage('fr');
    const t = i18n.t.bind(i18n);
    const pending = new ApiError(409, {}, 'fallback detail', {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/domain/auth-attempt-pending-exists`,
      detail: 'This enrollment has reached its limit of pending authentication attempts.',
    });
    const cooldown = new ApiError(409, {}, 'fallback detail', {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/domain/auth-attempt-creation-cooldown`,
      detail: 'Authentication attempt creation is temporarily suspended for this enrollment.',
    });
    expect(getTranslatedApiError(pending, t, 'generic')).toBe(
      "Plusieurs demandes attendent déjà sur l'appareil. Attendez que l'une d'elles expire, puis réessayez.",
    );
    expect(getTranslatedApiError(cooldown, t, 'generic')).toBe(
      'Les nouvelles demandes sont suspendues quelques minutes après plusieurs demandes refusées ou codes erronés. Réessayez plus tard.',
    );
    const locked =
      'Fixé à Remplacer pour la connexion des administrateurs : une nouvelle connexion remplace celle qui attend.';
    const retire = new ApiError(403, {}, 'fallback detail', {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/domain/system-integration-lifecycle`,
      detail: 'System integration cannot be retired because it is reserved for administrator MFA.',
    });
    const deleted = new ApiError(403, {}, 'fallback detail', {
      type: `${EZKEY_PROBLEM_TYPE_BASE}/domain/system-integration-lifecycle`,
      detail: 'System integration cannot be deleted because it is reserved for administrator MFA.',
    });
    expect(getTranslatedApiError(retire, t, 'generic')).toBe(retire.problemDetail?.detail);
    expect(getTranslatedApiError(retire, t, 'generic')).not.toBe(locked);
    expect(getTranslatedApiError(deleted, t, 'generic')).toBe(deleted.problemDetail?.detail);
    expect(getTranslatedApiError(deleted, t, 'generic')).not.toContain('Fixé à Remplacer');
  });
});

describe('parseProblemParameters', () => {
  it('returns null for missing or invalid parameters', () => {
    expect(parseProblemParameters(null)).toBeNull();
    expect(parseProblemParameters(undefined)).toBeNull();
    expect(parseProblemParameters({})).toBeNull();
    // Malformed API body: parameters must be an object at runtime; cast for strict typing.
    expect(parseProblemParameters({ parameters: [] } as unknown as ProblemDetail)).toBeNull();
  });

  it('keeps only scalar values', () => {
    expect(
      parseProblemParameters({
        parameters: { maxGlobalAdmins: 3, ignored: null, x: {} },
      } as unknown as ProblemDetail),
    ).toEqual({ maxGlobalAdmins: 3 });
  });
});
