/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Record: EnrollmentReenrollResult
 * Description: Outcome of a committed re-enrollment, for the post-commit audit.
 */

package org.ezkey.admin.service;

import org.ezkey.enrollment.domain.EnrollmentCreateResponse;

/**
 * What the controller needs after the re-enrollment transaction commits.
 *
 * <p>The audit row is written after this returns, so its foreign key to the new enrollment sees a
 * committed row (#1788).
 *
 * @param response the created enrollment (new id, new challenge, new expiry)
 * @param integrationId integration of the source, also the integration of the new row
 * @param sourceEnrollmentId the revoked enrollment that was replaced
 * @param name the name stored on the new row
 * @author Ezkey contributors
 * @since 2026
 */
public record EnrollmentReenrollResult(
    EnrollmentCreateResponse response,
    Integer integrationId,
    Integer sourceEnrollmentId,
    String name) {}
