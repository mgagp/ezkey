/**
 * Builds the same JSON string as the Admin API {@code QrCodePayloadService.composePayload}
 * for enrollment QR codes (mobile app {@code parseQrPayload}).
 *
 * `authUrl` is required (#1300): an invitation without a server address cannot say which Auth API
 * to call. The value is the instance's public Auth API base URL (`authApiPublicBaseUrl`, from the
 * Admin API `ezkey.qr.auth-base-url`). There is no build-time fallback: this builder throws, and the
 * caller shows its existing QR error state.
 */
export function buildEnrollmentQrPayloadJson(
  enrollmentProofToken: string,
  authBaseUrl: string | null | undefined,
): string {
  const authUrl = authBaseUrl?.trim();
  if (!authUrl) {
    throw new Error('Enrollment invitation needs the public Auth API base URL (authUrl).');
  }
  return JSON.stringify({ enrollmentProofToken, authUrl });
}
