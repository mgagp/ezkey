package org.ezkey.jenkins.auth;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.util.Secret;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.ezkey.sdk.AuthAttemptCreateResponse;
import org.ezkey.sdk.AuthAttemptWaitResponse;
import org.ezkey.sdk.EzkeyClient;
import org.ezkey.sdk.EzkeyException;

/**
 * Thin Integration-API adapter for the Jenkins lab login conversation (#972 M4/M5).
 *
 * <p>Never logs integration secrets or challenge codes. Challenge is returned only for UI display.
 * Every attempt carries a code; a create response without one is refused (fail closed).
 *
 * @since 2026
 */
public final class EzkeyLabLoginSupport {

    private static final Logger LOGGER = Logger.getLogger(EzkeyLabLoginSupport.class.getName());

    /** Lower clamp for Integration wait {@code timeoutSeconds} (inclusive). */
    public static final int WAIT_TIMEOUT_CLAMP_MIN_SECONDS = 1;

    /** Upper clamp for Integration wait {@code timeoutSeconds} (inclusive). */
    public static final int WAIT_TIMEOUT_CLAMP_MAX_SECONDS = 30;

    /** Integration wait poll interval passed to {@link EzkeyClient#waitForAuthAttempt}. */
    public static final int WAIT_POLL_INTERVAL_SECONDS = 2;

    /** Per-poll server wait used by {@link EzkeyLabLogin#doPoll}. */
    public static final int CLIENT_POLL_WAIT_SECONDS = 8;

    /** Wait-page JS delay between successful poll responses (ms). */
    public static final int WAIT_PAGE_POLL_INTERVAL_MS = 1500;

    /** Wait-page JS delay after a transport error before retry (ms), until deadline. */
    public static final int WAIT_PAGE_POLL_ERROR_INTERVAL_MS = 2000;

    /** Outcome of send → create (fail-closed when the challenge is missing). */
    public record CreateOutcome(
            int authAttemptId,
            @CheckForNull Integer challenge,
            int timeoutSeconds,
            @CheckForNull String expiresAt) {}

    private EzkeyLabLoginSupport() {}

    /**
     * Clamps Integration wait timeout to {@code [1, 30]} seconds.
     *
     * @param timeoutSeconds requested timeout
     * @return clamped value
     */
    public static int clampWaitTimeoutSeconds(int timeoutSeconds) {
        return Math.max(
                WAIT_TIMEOUT_CLAMP_MIN_SECONDS,
                Math.min(timeoutSeconds, WAIT_TIMEOUT_CLAMP_MAX_SECONDS));
    }

    /**
     * Builds an {@link EzkeyClient} from realm configuration.
     *
     * @param realm configured lab realm
     * @return client aimed at the Integration API
     * @throws IllegalStateException if base URL, integration key, or secret is missing
     */
    public static EzkeyClient newClient(@NonNull EzkeySecurityRealm realm) {
        Objects.requireNonNull(realm, "realm");
        String base = realm.getEzkeyBaseUrl();
        String key = realm.getIntegrationKey();
        String secret = Secret.toString(realm.getEzkeySecret());
        if (base == null || base.isBlank() || key == null || key.isBlank() || secret == null || secret.isBlank()) {
            throw new IllegalStateException("Ezkey Integration API base URL, key, and secret must be configured");
        }
        return EzkeyClient.builder()
                .baseUrl(base.trim())
                .integrationKey(key.trim())
                .secretKey(secret)
                .build();
    }

    /**
     * Creates an auth attempt after the operator clicked Send.
     *
     * <p>Ezkey issues a challenge code with every attempt; it is returned for display. When none is
     * returned, cancels the attempt (best effort) and fails closed.
     *
     * @param client Integration SDK client
     * @param userIdentifier Jenkins username / Integration userIdentifier
     * @return create outcome including the challenge to display
     * @throws EzkeyException on Integration API errors
     * @throws ChallengeMissingException when the response has no challenge
     */
    public static CreateOutcome createAfterConfirm(
            @NonNull EzkeyClient client, @NonNull String userIdentifier)
            throws EzkeyException, ChallengeMissingException {
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(userIdentifier, "userIdentifier");
        String user = userIdentifier.trim();
        if (user.isEmpty()) {
            throw new IllegalArgumentException("userIdentifier required");
        }

        AuthAttemptCreateResponse created = client.createAuthAttemptByUserIdentifier(user);
        LOGGER.log(
                Level.INFO,
                "ezkey-lab Integration create ok authAttemptId={0} user={1}",
                new Object[] {created.authAttemptId(), EzkeySecurityRealm.sanitizeForLog(user)});

        try {
            return outcomeFromCreate(created);
        } catch (ChallengeMissingException e) {
            bestEffortCancel(client, created.authAttemptId());
            throw e;
        }
    }

    /**
     * Challenge display / fail-closed policy after Integration create.
     *
     * @param created Integration create response
     * @return outcome for the wait page
     * @throws ChallengeMissingException when the response has no challenge
     */
    public static CreateOutcome outcomeFromCreate(@NonNull AuthAttemptCreateResponse created)
            throws ChallengeMissingException {
        Objects.requireNonNull(created, "created");
        Integer challenge = created.authAttemptChallenge();
        int attemptId = created.authAttemptId();
        if (challenge == null) {
            throw new ChallengeMissingException(attemptId);
        }
        return new CreateOutcome(attemptId, challenge, created.timeoutSeconds(), created.expiresAt());
    }

    /**
     * Short wait poll for the pending attempt.
     *
     * @param client SDK client
     * @param authAttemptId attempt id
     * @param timeoutSeconds server wait timeout for this poll (clamped to 1..30)
     * @return wait response
     * @throws EzkeyException on API errors
     */
    public static AuthAttemptWaitResponse waitOnce(
            @NonNull EzkeyClient client, int authAttemptId, int timeoutSeconds) throws EzkeyException {
        int t = clampWaitTimeoutSeconds(timeoutSeconds);
        return client.waitForAuthAttempt(authAttemptId, t, WAIT_POLL_INTERVAL_SECONDS);
    }

    /**
     * Best-effort cancel (abandon / fail-closed). Errors are logged without secrets.
     *
     * @param client SDK client
     * @param authAttemptId attempt id
     */
    public static void bestEffortCancel(@NonNull EzkeyClient client, int authAttemptId) {
        try {
            client.cancelAuthAttempt(authAttemptId);
            LOGGER.log(Level.INFO, "ezkey-lab cancelled authAttemptId={0}", authAttemptId);
        } catch (EzkeyException e) {
            LOGGER.log(
                    Level.WARNING,
                    "ezkey-lab cancel failed authAttemptId={0} status={1}",
                    new Object[] {authAttemptId, e.getStatusCode()});
        }
    }

    /**
     * Thrown when create returned no challenge (fail closed).
     *
     * @since 2026
     */
    public static final class ChallengeMissingException extends Exception {
        private static final long serialVersionUID = 1L;
        private final int authAttemptId;

        /**
         * @param authAttemptId attempt that was cancelled after missing challenge
         */
        public ChallengeMissingException(int authAttemptId) {
            super("Integration API returned no challenge; login denied");
            this.authAttemptId = authAttemptId;
        }

        public int getAuthAttemptId() {
            return authAttemptId;
        }
    }
}
