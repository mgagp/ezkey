/**
 * Request DTO for checking pending authentication attempts
 * @export
 * @interface AuthAttemptPendingRequestDto
 */
export interface AuthAttemptPendingRequestDto {
    /**
     * Enrollment ID to check for pending authentication attempts
     * @type {number}
     * @memberof AuthAttemptPendingRequestDto
     */
    enrollmentId: number;
    /**
     * Cryptographic proof token that authenticates the enrollment
     * @type {string}
     * @memberof AuthAttemptPendingRequestDto
     */
    enrollmentProofToken: string;
    /**
     * Device proof token for authentication
     * @type {string}
     * @memberof AuthAttemptPendingRequestDto
     */
    deviceProofToken: string;
    /**
     * Cryptographically signed device proof token
     * @type {string}
     * @memberof AuthAttemptPendingRequestDto
     */
    deviceProofTokenSigned: string;
    /**
     * Challenge code typed by the person (2 to 6 digits). Selects the attempt; the device signs deviceProofToken|code
     * @type {number}
     * @memberof AuthAttemptPendingRequestDto
     */
    authAttemptChallengeResponse: number;
    /**
     * QR selector of a scanned sign-in: 22 characters of [A-Za-z0-9_-]. Present only when the person scanned the QR; absent for a typed code, which keeps today's behavior. The device then signs deviceProofToken|code|selector instead of deviceProofToken|code. Any other shape is a validation 400 before any proof or database read.
     * @type {string}
     * @memberof AuthAttemptPendingRequestDto
     */
    authAttemptSelector?: string | null;
}
/**
 * Response DTO containing pending authentication attempt details
 * @export
 * @interface AuthAttemptPendingResponseDto
 */
export interface AuthAttemptPendingResponseDto {
    /**
     * Unique identifier of the authentication attempt
     * @type {number}
     * @memberof AuthAttemptPendingResponseDto
     */
    authAttemptId: number;
    /**
     * Authentication proof token containing challenge data
     * @type {string}
     * @memberof AuthAttemptPendingResponseDto
     */
    authAttemptProofToken: string;
    /**
     * Integration-signed authentication proof token for integrity
     * @type {string}
     * @memberof AuthAttemptPendingResponseDto
     */
    authAttemptProofTokenSignedByIntegration: string;
    /**
     * Whether the server offers the automatic sign-in for this attempt. Present only on the answer to a scanned pull, where it is signed (the integration signs proofToken|authAttemptId|code|eligible). Omitted, not null, on the answer to a typed pull, which is unchanged. true only when the pull was scanned, the attempt was created for a known browser, the integration's autoAcceptEnabled is true now, and the integration is not the system integration.
     * @type {boolean}
     * @memberof AuthAttemptPendingResponseDto
     */
    authAttemptAutoAcceptEligible?: boolean;
}
/**
 * Request DTO for submitting authentication attempt responses
 * @export
 * @interface AuthAttemptRespondRequestDto
 */
export interface AuthAttemptRespondRequestDto {
    /**
     * Authentication attempt ID being responded to
     * @type {number}
     * @memberof AuthAttemptRespondRequestDto
     */
    authAttemptId: number;
    /**
     * Device-signed proof token for authentication validation
     * @type {string}
     * @memberof AuthAttemptRespondRequestDto
     */
    authAttemptProofTokenSignedByDevice: string;
    /**
     * User's response to authentication challenge (the code shown on the initiating screen; absent on deny)
     * @type {number}
     * @memberof AuthAttemptRespondRequestDto
     */
    authAttemptChallengeResponse?: number | null;
    /**
     * User's decision: true to approve, false to deny
     * @type {boolean}
     * @memberof AuthAttemptRespondRequestDto
     */
    authAttemptAccepted: boolean;
    /**
     * true when the device signed the automatic approval form proofToken|true|auto (only with authAttemptAccepted=true). Absent for an explicit Approve or Deny, which sign proofToken|accepted. The server accepts the automatic form only for an attempt it offered it for; otherwise, after a valid signature, the attempt becomes INVALID.
     * @type {boolean}
     * @memberof AuthAttemptRespondRequestDto
     */
    authAttemptAutoAccepted?: boolean | null;
}
/**
 * Response DTO for authentication attempt submissions
 * @export
 * @interface AuthAttemptRespondResponseDto
 */
export interface AuthAttemptRespondResponseDto {
    /**
     * Authentication attempt identifier
     * @type {number}
     * @memberof AuthAttemptRespondResponseDto
     */
    authAttemptId: number;
    /**
     * Authentication result
     * @type {string}
     * @memberof AuthAttemptRespondResponseDto
     */
    authAttemptResult: AuthAttemptRespondResponseDtoAuthAttemptResultEnum;
    /**
     * Success confirmation or error details for user feedback
     * @type {string}
     * @memberof AuthAttemptRespondResponseDto
     */
    authAttemptMessage: string;
    /**
     * Ed25519 signature (Base64URL, no padding, raw 64 bytes) over proofToken|authAttemptId|result|message (see AUTH_ATTEMPT_SIGNATURE_PAYLOAD.md)
     * @type {string}
     * @memberof AuthAttemptRespondResponseDto
     */
    authAttemptProofTokenResultSignedByIntegration?: string | null;
}
/**
 * @export
 */
export declare const AuthAttemptRespondResponseDtoAuthAttemptResultEnum: {
    readonly Approved: "APPROVED";
    readonly Denied: "DENIED";
    readonly Failed: "FAILED";
    readonly Expired: "EXPIRED";
};
export type AuthAttemptRespondResponseDtoAuthAttemptResultEnum = typeof AuthAttemptRespondResponseDtoAuthAttemptResultEnum[keyof typeof AuthAttemptRespondResponseDtoAuthAttemptResultEnum];
/**
 * Request DTO for enrollment binding initiation with proof token
 * @export
 * @interface EnrollmentBindRequestDto
 */
export interface EnrollmentBindRequestDto {
    /**
     * Enrollment proof token for authentication
     * @type {string}
     * @memberof EnrollmentBindRequestDto
     */
    enrollmentProofToken: string;
}
/**
 * Response DTO containing enrollment binding information
 * @export
 * @interface EnrollmentBindResponseDto
 */
export interface EnrollmentBindResponseDto {
    /**
     * Enrollment ID that was bound to the mobile device
     * @type {number}
     * @memberof EnrollmentBindResponseDto
     */
    enrollmentId: number;
    /**
     * Integration's public key for cryptographic verification
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    integrationPublicKey: string;
    /**
     * Algorithm for integrationPublicKey (ed25519: raw 32-byte key, Base64URL no padding)
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    integrationKeyAlgorithm: string;
    /**
     * Enrollment proof token to be signed by the device
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    enrollmentProofToken: string;
    /**
     * Display name of the integration
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    integrationName?: string;
    /**
     * Description of the integration
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    integrationDescription?: string;
    /**
     * Person-facing enrollment label shown on the device (for admin MFA: first and last name; not a role or username blob)
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    enrollmentName?: string;
    /**
     * Tenant ID of the integration associated with this enrollment
     * @type {number}
     * @memberof EnrollmentBindResponseDto
     */
    tenantId?: number;
    /**
     * Tenant display name of the integration associated with this enrollment
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    tenantName?: string;
    /**
     * Tenant description of the integration associated with this enrollment
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    tenantDescription?: string;
    /**
     * True when this enrollment is administrator MFA on the system integration
     * @type {boolean}
     * @memberof EnrollmentBindResponseDto
     */
    isSystemIntegration: boolean;
    /**
     * Administrator type when this enrollment is admin MFA (GLOBAL_ADMIN or TENANT_ADMIN); absent for regular enrollments
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    adminType?: string;
    /**
     * Ed25519 signature (Base64URL, no padding, raw 64 bytes) over the canonical bind payload (see docs/ENROLLMENT_SIGNATURE_PAYLOAD.md)
     * @type {string}
     * @memberof EnrollmentBindResponseDto
     */
    enrollmentBindPayloadSignedByIntegration: string;
}
/**
 * Request DTO for integration-signed installation branding
 * @export
 * @interface EnrollmentInstanceInfoRequestDto
 */
export interface EnrollmentInstanceInfoRequestDto {
    /**
     * Enrollment proof token for authentication
     * @type {string}
     * @memberof EnrollmentInstanceInfoRequestDto
     */
    enrollmentProofToken: string;
}
/**
 * Integration-signed installation branding for enrolled clients
 * @export
 * @interface EnrollmentInstanceInfoResponseDto
 */
export interface EnrollmentInstanceInfoResponseDto {
    /**
     * Enrollment ID that authenticated the request
     * @type {number}
     * @memberof EnrollmentInstanceInfoResponseDto
     */
    enrollmentId: number;
    /**
     * Public base URL of the Auth API (same as authUrl in enrollment QR JSON when configured)
     * @type {string}
     * @memberof EnrollmentInstanceInfoResponseDto
     */
    authApiPublicBaseUrl?: string | null;
    /**
     * Instance / organization display name
     * @type {string}
     * @memberof EnrollmentInstanceInfoResponseDto
     */
    instanceName?: string;
    /**
     * Optional instance or organization description
     * @type {string}
     * @memberof EnrollmentInstanceInfoResponseDto
     */
    instanceDescription?: string | null;
    /**
     * Optional URL for About / learn more
     * @type {string}
     * @memberof EnrollmentInstanceInfoResponseDto
     */
    aboutUrl?: string | null;
    /**
     * Base64URL (no padding) Ed25519 signature over the canonical INSTANCE_INFO payload
     * @type {string}
     * @memberof EnrollmentInstanceInfoResponseDto
     */
    instanceInfoPayloadSignedByIntegration: string;
}
/**
 * Request DTO for enrollment verification completion
 * @export
 * @interface EnrollmentVerifyRequestDto
 */
export interface EnrollmentVerifyRequestDto {
    /**
     * Enrollment ID being verified
     * @type {number}
     * @memberof EnrollmentVerifyRequestDto
     */
    enrollmentId: number;
    /**
     * User's response to the enrollment challenge
     * @type {number}
     * @memberof EnrollmentVerifyRequestDto
     */
    challengeResponse: number;
    /**
     * Mobile device's generated public key
     * @type {string}
     * @memberof EnrollmentVerifyRequestDto
     */
    devicePublicKey: string;
    /**
     * Device key algorithm token, signed inside the verify canonical line. The only supported value is ec-p256 (EC P-256, ECDSA SHA-256). A missing or unknown value is refused.
     * @type {string}
     * @memberof EnrollmentVerifyRequestDto
     */
    deviceKeyAlgorithm: string;
    /**
     * Device-signed enrollment proof token
     * @type {string}
     * @memberof EnrollmentVerifyRequestDto
     */
    enrollmentProofTokenSigned: string;
    /**
     * Client-reported tier for device private key protection: NONE (e.g. demo), STANDARD (hardware keystore), STRONG (StrongBox or equivalent)
     * @type {string}
     * @memberof EnrollmentVerifyRequestDto
     */
    devicePrivateKeyStorageTier?: EnrollmentVerifyRequestDtoDevicePrivateKeyStorageTierEnum;
}
/**
 * @export
 */
export declare const EnrollmentVerifyRequestDtoDevicePrivateKeyStorageTierEnum: {
    readonly None: "NONE";
    readonly Standard: "STANDARD";
    readonly Strong: "STRONG";
};
export type EnrollmentVerifyRequestDtoDevicePrivateKeyStorageTierEnum = typeof EnrollmentVerifyRequestDtoDevicePrivateKeyStorageTierEnum[keyof typeof EnrollmentVerifyRequestDtoDevicePrivateKeyStorageTierEnum];
/**
 * Response DTO for enrollment verification completion
 * @export
 * @interface EnrollmentVerifyResponseDto
 */
export interface EnrollmentVerifyResponseDto {
    /**
     * Whether the enrollment is now active and ready for authentication
     * @type {boolean}
     * @memberof EnrollmentVerifyResponseDto
     */
    active: boolean;
    /**
     * Human-readable verify completion message (included in the integration signature)
     * @type {string}
     * @memberof EnrollmentVerifyResponseDto
     */
    enrollmentVerifyMessage: string;
    /**
     * Ed25519 signature (Base64URL, no padding, raw 64 bytes) over proofToken|enrollmentId|VERIFIED|message (see docs/ENROLLMENT_SIGNATURE_PAYLOAD.md)
     * @type {string}
     * @memberof EnrollmentVerifyResponseDto
     */
    enrollmentVerifyPayloadSignedByIntegration: string;
}
/**
 *
 * @export
 * @interface ProblemDetail
 */
export interface ProblemDetail {
    /**
     *
     * @type {string}
     * @memberof ProblemDetail
     */
    type?: string;
    /**
     *
     * @type {string}
     * @memberof ProblemDetail
     */
    title?: string;
    /**
     *
     * @type {number}
     * @memberof ProblemDetail
     */
    status?: number;
    /**
     *
     * @type {string}
     * @memberof ProblemDetail
     */
    detail?: string;
    /**
     * URI-reference of the occurrence. Ezkey uses the request path (relative), matching RFC 9457; it is not an absolute URI.
     * @type {string}
     * @memberof ProblemDetail
     */
    instance?: string;
    /**
     *
     * @type {{ [key: string]: any; }}
     * @memberof ProblemDetail
     */
    properties?: {
        [key: string]: any;
    };
}
/**
 * Public instance metadata (branding, optional public Auth API URL for QR alignment)
 * @export
 * @interface PublicInstanceInfoResponseDto
 */
export interface PublicInstanceInfoResponseDto {
    /**
     * Public base URL of the Auth API (same as authUrl in enrollment QR JSON when configured)
     * @type {string}
     * @memberof PublicInstanceInfoResponseDto
     */
    authApiPublicBaseUrl?: string | null;
    /**
     * Instance / organization display name
     * @type {string}
     * @memberof PublicInstanceInfoResponseDto
     */
    instanceName?: string;
    /**
     * Optional instance or organization description
     * @type {string}
     * @memberof PublicInstanceInfoResponseDto
     */
    instanceDescription?: string | null;
    /**
     * Optional URL for About / learn more (e.g. company instance page)
     * @type {string}
     * @memberof PublicInstanceInfoResponseDto
     */
    aboutUrl?: string | null;
    /**
     * Product SemVer of the backend build that answered (Maven build-info); null when build-info is absent
     * @type {string}
     * @memberof PublicInstanceInfoResponseDto
     */
    productVersion?: string | null;
    /**
     * Short git SHA (7 hex characters) of the deployed tree, from the image build revision; null when the image was not stamped
     * @type {string}
     * @memberof PublicInstanceInfoResponseDto
     */
    gitShortSha?: string | null;
}
//# sourceMappingURL=index.d.ts.map