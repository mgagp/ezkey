/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * SDK: EzkeyAuthAPI
 * Description: Wrapper for Ezkey Auth API providing simplified access to enrollment and authentication flows
 */

import {
  AuthenticationAttemptsApi,
  EnrollmentsApi,
  Configuration
} from '../generated/auth/src';
import {
  EnrollmentBindResponseDto,
  EnrollmentVerifyRequestDto,
  EnrollmentVerifyResponseDto,
  AuthAttemptPendingRequestDto,
  AuthAttemptPendingResponseDto,
  AuthAttemptRespondRequestDto,
  AuthAttemptRespondResponseDto
} from '../generated/auth/src/models';
import { EzkeyConfig } from './config';
import { EzkeyException } from './exception';

/** Protocol generation this SDK speaks with the Auth API (#2036). */
const PROTOCOL_GENERATION_HEADERS = { 'Ezkey-Protocol-Generation': '1' };

/**
 * Wrapper for Ezkey Auth API.
 * Provides simplified access to the Auth API operations for device
 * enrollment and authentication flows.
 */
export class EzkeyAuthAPI {
  private readonly enrollmentApi: EnrollmentsApi;
  private readonly authAttemptApi: AuthenticationAttemptsApi;

  constructor(config: EzkeyConfig) {
    const configuration = new Configuration({
      basePath: config.authApiUrl,
      headers: PROTOCOL_GENERATION_HEADERS
    });

    this.enrollmentApi = new EnrollmentsApi(configuration);
    this.authAttemptApi = new AuthenticationAttemptsApi(configuration);
  }

  // Enrollment Operations

  /**
   * Binds a device to an enrollment.
   *
   * @param enrollmentProofToken proof token from the enrollment QR / create flow (it identifies the enrollment)
   */
  async bindEnrollment(enrollmentProofToken: string): Promise<EnrollmentBindResponseDto> {
    try {
      return await this.enrollmentApi.bind({
        enrollmentBindRequestDto: {
          enrollmentProofToken
        }
      });
    } catch (error) {
      throw EzkeyException.fromError('Failed to bind enrollment', error);
    }
  }

  /**
   * Verifies and completes the enrollment process.
   */
  async verifyEnrollment(
    enrollmentId: number,
    challengeResponse: number,
    devicePublicKey: string,
    deviceKeyAlgorithm: string,
    enrollmentProofTokenSigned: string
  ): Promise<EnrollmentVerifyResponseDto> {
    try {
      const request: EnrollmentVerifyRequestDto = {
        enrollmentId,
        challengeResponse,
        devicePublicKey,
        deviceKeyAlgorithm,
        enrollmentProofTokenSigned
      };

      return await this.enrollmentApi.verify({ enrollmentVerifyRequestDto: request });
    } catch (error) {
      throw EzkeyException.fromError('Failed to verify enrollment', error);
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
  async checkPendingAuth(
    enrollmentId: number,
    enrollmentProofToken: string,
    deviceProofToken: string,
    deviceProofTokenSigned: string,
    authAttemptChallengeResponse: number
  ): Promise<AuthAttemptPendingResponseDto | null> {
    try {
      const request: AuthAttemptPendingRequestDto = {
        enrollmentId,
        enrollmentProofToken,
        deviceProofToken,
        deviceProofTokenSigned,
        authAttemptChallengeResponse
      };

      return await this.authAttemptApi.pending({
        authAttemptPendingRequestDto: request
      }) ?? null;
    } catch (error: any) {
      // Handle 204 No Content as no pending requests
      if (error?.status === 204) {
        return null;
      }
      throw EzkeyException.fromError('Failed to check pending auth', error);
    }
  }

  /**
   * Responds to an authentication attempt.
   */
  async respondToAuth(
    authAttemptId: number,
    authAttemptProofTokenSigned: string,
    authAttemptAccepted: boolean,
    challengeResponse?: number
  ): Promise<AuthAttemptRespondResponseDto> {
    try {
      const request: AuthAttemptRespondRequestDto = {
        authAttemptId,
        authAttemptProofTokenSignedByDevice: authAttemptProofTokenSigned,
        authAttemptAccepted,
        authAttemptChallengeResponse: challengeResponse
      };

      return await this.authAttemptApi.respond({
        authAttemptRespondRequestDto: request
      });
    } catch (error) {
      throw EzkeyException.fromError('Failed to respond to auth attempt', error);
    }
  }
}