/*
 * Ezkey - Open Source Cryptographic MFA Platform
 *
 * Copyright (c) 2025 Ezkey contributors
 * Licensed under the MIT License. See LICENSE file in the project root for full license information.
 *
 * Demo: Ezkey JavaScript/TypeScript SDK Demo
 * Description: Demo application showcasing complete Ezkey SDK integration workflow
 */

import { EzkeyClient, EzkeyException } from '../src';
import * as crypto from 'crypto';
import * as readline from 'readline';

/**
 * Demo application showcasing complete Ezkey SDK integration workflow.
 * 
 * This demo demonstrates:
 * 1. Creating an integration
 * 2. Creating an enrollment
 * 3. Binding and verifying the enrollment
 * 4. Creating an authorization attempt
 * 5. Checking and fetching pending authorization attempts
 * 6. Accepting/denying authorization attempts
 */

class EzkeyDemo {
  private client: EzkeyClient;
  private rl: readline.Interface;

  constructor() {
    this.client = EzkeyClient.create();
    this.rl = readline.createInterface({
      input: process.stdin,
      output: process.stdout
    });
  }

  async run(): Promise<void> {
    console.log('=== Ezkey JavaScript/TypeScript SDK Demo ===\n');

    try {
      // Initialize SDK client
      console.log('✓ Initialized Ezkey client with default configuration');
      console.log(`  Admin API: ${this.client.getConfig().adminApiUrl}`);
      console.log(`  Auth API: ${this.client.getConfig().authApiUrl}\n`);

      // Step 1: Create Integration
      console.log('Step 1: Creating integration...');
      const integration = await this.client.admin().createIntegration(
        'acme-demo',
        'ACME Demo App',
        'Demo application for Ezkey integration testing'
      );
      console.log(`✓ Created integration with ID: ${integration.id}\n`);

      // Step 2: Create Enrollment
      console.log('Step 2: Creating enrollment...');
      const enrollment = await this.client.admin().createEnrollment(
        integration.id!,
        'Demo Device'
      );
      console.log(`✓ Created enrollment with ID: ${enrollment.enrollmentId}`);
      console.log(`✓ Enrollment challenge: ${enrollment.enrollmentChallenge}\n`);

      const enrollmentProofToken = await this.askQuestion(
        'Paste enrollmentProofToken from the Admin UI QR / enrollment details: '
      );

      // Step 3: Bind and Verify Enrollment (Device Side)
      console.log('Step 3: Binding and verifying enrollment...');

      // Generate device key pair
      const deviceKeys = this.generateKeyPair();
      const devicePublicKey = this.encodePublicKey(deviceKeys.publicKey);
      console.log('✓ Generated device key pair');

      // Bind enrollment
      const bindResponse = await this.client.auth().bindEnrollment(enrollmentProofToken);
      console.log('✓ Bound enrollment');
      console.log(`  Integration: ${bindResponse.integrationName}`);
      console.log(`  Description: ${bindResponse.integrationDescription}`);

      // Sign enrollment proof token
      const enrollmentProofTokenSigned = this.signData(bindResponse.enrollmentProofToken!, deviceKeys.privateKey);

      // Verify enrollment
      const verifyResponse = await this.client.auth().verifyEnrollment(
        enrollment.enrollmentId!,
        enrollment.enrollmentChallenge!,
        devicePublicKey,
        enrollmentProofTokenSigned
      );
      console.log(`✓ Verified enrollment, active: ${verifyResponse.active}\n`);

      // Step 4: Create Authorization Attempt
      console.log('Step 4: Creating authorization attempt...');
      const authAttempt = await this.client.admin().createAuthAttempt(
        enrollment.enrollmentId!
      );
      console.log(`✓ Created auth attempt with ID: ${authAttempt.authAttemptId}\n`);

      // Step 5: Check for Pending Authorization Attempts (Device Side)
      console.log('Step 5: Checking for pending authorization attempts...');

      // Generate device proof token for this session
      const deviceProofToken = `device-proof-${Date.now()}`;
      // The code the person reads on the initiating screen selects the attempt: the device signs
      // `deviceProofToken|code` and sends the code with the pull.
      const code = authAttempt.authAttemptChallenge!;
      const deviceProofTokenSigned = this.signData(`${deviceProofToken}|${code}`, deviceKeys.privateKey);

      const pendingAuth = await this.client.auth().checkPendingAuth(
        enrollment.enrollmentId!,
        enrollmentProofToken,
        deviceProofToken,
        deviceProofTokenSigned,
        code
      );

      if (pendingAuth) {
        console.log(`✓ Found pending auth attempt with ID: ${pendingAuth.authAttemptId}`);


        // Step 6: Accept/Deny Authorization Attempt
        console.log('Step 6: Responding to authorization attempt...');
        const accepted = await this.askQuestion('Accept this authentication request? (y/n): ');
        const shouldAccept = accepted.toLowerCase() === 'y' || accepted.toLowerCase() === 'yes';

        // Sign the auth attempt proof token
        const authProofTokenSigned = this.signData(pendingAuth.authAttemptProofToken!, deviceKeys.privateKey);

        // Respond to auth attempt
        const respondResponse = await this.client.auth().respondToAuth(
          pendingAuth.authAttemptId!,
          authProofTokenSigned,
          shouldAccept,
          shouldAccept ? code : undefined // The code that selected the attempt; a denial sends none
        );

        console.log(`✓ Auth response sent: ${respondResponse.authAttemptResult}`);
        console.log(`  Message: ${respondResponse.authAttemptMessage}\n`);

        // Wait for completion (Admin Side)
        console.log('Waiting for authentication completion...');
        const waitResponse = await this.client.admin().waitForResponse(authAttempt.authAttemptId!);
        console.log('✓ Authentication completed');
        console.log(`  Status: ${waitResponse.status}`);
        console.log(`  Completed: ${waitResponse.completed}`);
        console.log(`  Wait duration: ${waitResponse.waitDuration}s`);

      } else {
        console.log('✗ No pending authentication requests found');
      }

      console.log('\n=== Demo completed successfully! ===');

    } catch (error) {
      if (error instanceof EzkeyException) {
        console.error(`Demo failed: ${error.message}`);
        if (error.statusCode) {
          console.error(`Status code: ${error.statusCode}`);
        }
        if (error.responseBody) {
          console.error(`Response: ${error.responseBody}`);
        }
      } else {
        console.error(`Demo failed: ${error}`);
      }
      process.exit(1);
    } finally {
      this.rl.close();
    }
  }

  /**
   * Generates an RSA key pair for device simulation.
   */
  private generateKeyPair(): { publicKey: string; privateKey: string } {
    return crypto.generateKeyPairSync('rsa', {
      modulusLength: 2048,
      publicKeyEncoding: {
        type: 'spki',
        format: 'pem'
      },
      privateKeyEncoding: {
        type: 'pkcs8',
        format: 'pem'
      }
    });
  }

  /**
   * Encodes a public key to Base64 string.
   */
  private encodePublicKey(publicKey: string): string {
    // Remove PEM headers and whitespace, then base64 encode
    const keyData = publicKey
      .replace(/-----BEGIN PUBLIC KEY-----/g, '')
      .replace(/-----END PUBLIC KEY-----/g, '')
      .replace(/\s/g, '');
    return keyData;
  }

  /**
   * Signs data with a private key using SHA256withRSA.
   */
  private signData(data: string, privateKey: string): string {
    const sign = crypto.createSign('SHA256');
    sign.update(data, 'utf8');
    const signature = sign.sign(privateKey, 'base64');
    return signature;
  }

  /**
   * Prompts user for input.
   */
  private askQuestion(question: string): Promise<string> {
    return new Promise((resolve) => {
      this.rl.question(question, (answer) => {
        resolve(answer.trim());
      });
    });
  }
}

// Run the demo
const demo = new EzkeyDemo();
demo.run().catch((error) => {
  console.error('Unhandled error:', error);
  process.exit(1);
});