import { describe, expect, it } from 'vitest';
import {
  ADMIN_API_MAX_PAGE_SIZE,
  isEnrollmentBucketTruncated,
  type BucketPage,
} from './enrollment-bucket-cap';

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
});
