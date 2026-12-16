import { EnrollmentBindResponseDto, EnrollmentVerifyResponseDto, AuthAttemptPendingResponseDto, AuthAttemptRespondResponseDto } from '../generated/auth/src/models';
import { EzkeyConfig } from './config';
/**
 * Wrapper for Ezkey Auth API.
 * Provides simplified access to the Auth API operations for device
 * enrollment and authentication flows.
 */
export declare class EzkeyAuthAPI {
    private readonly enrollmentApi;
    private readonly authAttemptApi;
    constructor(config: EzkeyConfig);
    /**
     * Binds a device to an enrollment.
     *
     * @param enrollmentProofToken proof token from the enrollment QR / create flow (it identifies the enrollment)
     */
    bindEnrollment(enrollmentProofToken: string): Promise<EnrollmentBindResponseDto>;
    /**
     * Verifies and completes the enrollment process.
     */
    verifyEnrollment(enrollmentId: number, challengeResponse: number, devicePublicKey: string, deviceKeyAlgorithm: string, enrollmentProofTokenSigned: string): Promise<EnrollmentVerifyResponseDto>;
    /**
     * Claims the live pending attempt that carries the code the person typed.
     *
     * The device signs `deviceProofToken|code` (decimal code, no padding); the code selects the
     * attempt on the server.
     * @param authAttemptChallengeResponse the code read on the initiating screen (2 to 6 digits)
     * @returns Pending authentication details or null when no live attempt carries that code
     */
    checkPendingAuth(enrollmentId: number, enrollmentProofToken: string, deviceProofToken: string, deviceProofTokenSigned: string, authAttemptChallengeResponse: number): Promise<AuthAttemptPendingResponseDto | null>;
    /**
     * Responds to an authentication attempt.
     */
    respondToAuth(authAttemptId: number, authAttemptProofTokenSigned: string, authAttemptAccepted: boolean, challengeResponse?: number): Promise<AuthAttemptRespondResponseDto>;
}
//# sourceMappingURL=auth-api.d.ts.map