import { describe, expect, it } from 'vitest';
import enEnrollments from '@/locales/en/enrollments.json';
import frEnrollments from '@/locales/fr/enrollments.json';
import {
  ADMIN_API_MAX_PAGE_SIZE,
  isEnrollmentBucketTruncated,
  type BucketPage,
} from './enrollment-bucket-cap';

const EN_BANNER =
  'More rows exist than this view can show: it lists the {{cap}} most recent per status and may be incomplete. Filter by integration, or use the Status filter to page through every row.';
const FR_BANNER =
  'Il existe plus de lignes que cette vue ne peut en afficher : elle montre les {{cap}} plus récentes par statut et peut être incomplète. Filtrez par intégration, ou utilisez le filtre Statut pour parcourir toutes les lignes.';

/** First page as the Admin API serves it: at most ADMIN_API_MAX_PAGE_SIZE rows, true total. */
function servedPage(totalRows: number): BucketPage {
  return {
    content: Array.from({ length: Math.min(totalRows, ADMIN_API_MAX_PAGE_SIZE) }, (_, i) => i),
    page: { totalElements: totalRows },
  };
}

describe('enrollment bucket truncation banner (#1586 E5)', () => {
  it('uses the served Admin API maximum', () => {
    expect(ADMIN_API_MAX_PAGE_SIZE).toBe(100);
  });

  it.each([
    [0, false],
    [100, false],
    [101, true],
    [501, true],
    [5000, true],
  ])('a bucket with %i rows shows the banner: %s', (rows, expected) => {
    expect(isEnrollmentBucketTruncated([servedPage(rows)])).toBe(expected);
  });

  it('shows the banner when one of two combined buckets is truncated', () => {
    expect(isEnrollmentBucketTruncated([servedPage(3), servedPage(101)])).toBe(true);
    expect(isEnrollmentBucketTruncated([servedPage(100), servedPage(100)])).toBe(false);
  });

  it('ignores buckets that are not loaded yet', () => {
    expect(isEnrollmentBucketTruncated([undefined, servedPage(0)])).toBe(false);
    expect(isEnrollmentBucketTruncated([])).toBe(false);
  });

  it('uses the same most-recent wording for every bucket (#1621)', () => {
    expect(enEnrollments.list.bucketTruncationWarning).toBe(EN_BANNER);
    expect(frEnrollments.list.bucketTruncationWarning).toBe(FR_BANNER);
    expect(enEnrollments.list.bucketTruncationWarning).toContain('most recent');
    expect(frEnrollments.list.bucketTruncationWarning).toContain('plus récentes');
    expect(EN_BANNER.replaceAll('{{cap}}', String(ADMIN_API_MAX_PAGE_SIZE))).toContain('100 most recent');
    expect(FR_BANNER.replaceAll('{{cap}}', String(ADMIN_API_MAX_PAGE_SIZE))).toContain('100 plus récentes');
  });
});
