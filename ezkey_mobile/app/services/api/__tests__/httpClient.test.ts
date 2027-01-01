/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2026 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Protocol generation marker on the wire (#2036).
 */

import type {InternalAxiosRequestConfig} from 'axios';
import {enrollmentsApi} from '../enrollments';
import {httpClient} from '../httpClient';

it('sends the protocol generation on a real device call, next to the caller headers', async () => {
  let sent: InternalAxiosRequestConfig | undefined;
  const previousAdapter = httpClient.defaults.adapter;
  httpClient.defaults.adapter = async config => {
    sent = config;
    return {data: {enrollmentId: 1}, status: 200, statusText: 'OK', headers: {}, config};
  };
  try {
    await enrollmentsApi.bind({enrollmentProofToken: 'token'}).catch(() => undefined);
  } finally {
    httpClient.defaults.adapter = previousAdapter;
  }

  expect(sent?.url).toContain('/api/v1/enrollments/bind');
  expect(sent?.headers.get('Ezkey-Protocol-Generation')).toBe('1');
  expect(sent?.headers.get('Content-Type')).toBe('application/json');
});
