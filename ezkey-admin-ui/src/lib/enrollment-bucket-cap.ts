/**
 * Largest page the Admin API serves (`AdminPaginationConfig.MAX_PAGE_SIZE`). A larger `size` is a
 * 400 `page-size-exceeded` (#1586 E1), so combined enrollment buckets read one page of this size.
 */
export const ADMIN_API_MAX_PAGE_SIZE = 100;

/** Minimal paged body shape shared by the enrollment bucket queries. */
export interface BucketPage {
  content?: readonly unknown[];
  page?: { totalElements?: number };
}

/**
 * True when any loaded bucket holds more rows than its first page returned, so the merged view is
 * incomplete. Unloaded buckets (`undefined`) are ignored.
 */
export function isEnrollmentBucketTruncated(pages: ReadonlyArray<BucketPage | undefined>): boolean {
  return pages.some(
    (page) => page != null && (page.page?.totalElements ?? 0) > (page.content?.length ?? 0),
  );
}
