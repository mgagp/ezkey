"use strict";
/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * SDK: EzkeyAuthAPI
 * Description: Wrapper for Ezkey Auth API providing simplified access to enrollment and authentication flows
 */
Object.defineProperty(exports, "__esModule", { value: true });
exports.EzkeyAuthAPI = void 0;
const src_1 = require("../generated/auth/src");
const exception_1 = require("./exception");
/** Protocol generation this SDK speaks with the Auth API (#2036). */
const PROTOCOL_GENERATION_HEADERS = { 'Ezkey-Protocol-Generation': '1' };
/**
 * Wrapper for Ezkey Auth API.
 * Provides simplified access to the Auth API operations for device
 * enrollment and authentication flows.
 */
class EzkeyAuthAPI {
    constructor(config) {
        const configuration = new src_1.Configuration({
            basePath: config.authApiUrl,
            headers: PROTOCOL_GENERATION_HEADERS
        });
        this.enrollmentApi = new src_1.EnrollmentsApi(configuration);
        this.authAttemptApi = new src_1.AuthenticationAttemptsApi(configuration);
    }
    // Enrollment Operations
    /**
     * Binds a device to an enrollment.
     *
     * @param enrollmentProofToken proof token from the enrollment QR / create flow (it identifies the enrollment)
     */
    async bindEnrollment(enrollmentProofToken) {
        try {
            return await this.enrollmentApi.bind({
                enrollmentBindRequestDto: {
                    enrollmentProofToken
                }
            });
        }
        catch (error) {
            throw exception_1.EzkeyException.fromError('Failed to bind enrollment', error);
        }
    }
    /**
     * Verifies and completes the enrollment process.
     */
    async verifyEnrollment(enrollmentId, challengeResponse, devicePublicKey, deviceKeyAlgorithm, enrollmentProofTokenSigned) {
        try {
            const request = {
                enrollmentId,
                challengeResponse,
                devicePublicKey,
                deviceKeyAlgorithm,
                enrollmentProofTokenSigned
            };
            return await this.enrollmentApi.verify({ enrollmentVerifyRequestDto: request });
        }
        catch (error) {
            throw exception_1.EzkeyException.fromError('Failed to verify enrollment', error);
        }
    }
    // Authentication Operations
    /**
     * Claims the live pending attempt that carries the code the person typed.
     *
     * The device signs `deviceProofToken|code` (decimal code, no padding); the code selects the
     * attempt on the server.
     * @param authAttemptChallengeResponse the code read on the initiating screen (2 to 6 digits)
     * @returns Pending authentication details or null when no live attempt carries that code
     */
    async checkPendingAuth(enrollmentId, enrollmentProofToken, deviceProofToken, deviceProofTokenSigned, authAttemptChallengeResponse) {
        var _a;
        try {
            const request = {
                enrollmentId,
                enrollmentProofToken,
                deviceProofToken,
                deviceProofTokenSigned,
                authAttemptChallengeResponse
            };
            return (_a = await this.authAttemptApi.pending({
                authAttemptPendingRequestDto: request
            })) !== null && _a !== void 0 ? _a : null;
        }
        catch (error) {
            // Handle 204 No Content as no pending requests
            if ((error === null || error === void 0 ? void 0 : error.status) === 204) {
                return null;
            }
            throw exception_1.EzkeyException.fromError('Failed to check pending auth', error);
        }
    }
    /**
     * Responds to an authentication attempt.
     */
    async respondToAuth(authAttemptId, authAttemptProofTokenSigned, authAttemptAccepted, challengeResponse) {
        try {
            const request = {
                authAttemptId,
                authAttemptProofTokenSignedByDevice: authAttemptProofTokenSigned,
                authAttemptAccepted,
                authAttemptChallengeResponse: challengeResponse
            };
            return await this.authAttemptApi.respond({
                authAttemptRespondRequestDto: request
            });
        }
        catch (error) {
            throw exception_1.EzkeyException.fromError('Failed to respond to auth attempt', error);
        }
    }
}
exports.EzkeyAuthAPI = EzkeyAuthAPI;
//# sourceMappingURL=auth-api.js.map