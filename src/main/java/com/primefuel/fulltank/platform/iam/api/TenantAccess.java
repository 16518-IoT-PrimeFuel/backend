package com.primefuel.fulltank.platform.iam.api;

import java.util.Optional;

public interface TenantAccess {

    boolean ownsCompany(Long companyId);

    boolean ownsProvider(Long providerId);

    boolean ownsUser(Long userId);

    boolean ownsCompanyOrProvider(Long companyId, Long providerId);

    boolean isBuyerRole();

    Optional<Long> currentProviderId();

    /** Whether the caller holds ROLE_OPERATOR (the driver-operator of the mobile app). */
    boolean isOperator();

    /** The caller's user id when it holds ROLE_OPERATOR; empty for every other role or no authentication. */
    Optional<Long> currentOperatorUserId();
}
