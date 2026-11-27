package com.primefuel.fulltank.platform.iam.api;

import com.primefuel.fulltank.platform.shared.application.result.ApplicationError;
import com.primefuel.fulltank.platform.shared.application.result.Result;

/**
 * Public write seam to create the account of a driver-operator: a ROLE_OPERATOR user tied to a provider's
 * id but deliberately <em>without</em> an organization membership, so the provider's organization
 * notifications never fan out to it. The caller (fleet) links the returned user to its driver.
 */
public interface OperatorAccountRegistration {

    /**
     * Creates the account. Failures: validation (blank username, password under 8 characters) and conflict
     * (username already taken); nothing is persisted on failure.
     */
    Result<OperatorAccount, ApplicationError> register(Long providerId, String username, String password);

    record OperatorAccount(Long userId, String username, Long providerId) {}
}
