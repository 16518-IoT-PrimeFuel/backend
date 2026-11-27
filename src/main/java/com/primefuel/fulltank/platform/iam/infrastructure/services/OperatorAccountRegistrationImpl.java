package com.primefuel.fulltank.platform.iam.infrastructure.services;

import com.primefuel.fulltank.platform.iam.api.OperatorAccountRegistration;
import com.primefuel.fulltank.platform.iam.application.internal.outboundservices.hashing.HashingService;
import com.primefuel.fulltank.platform.iam.domain.model.aggregates.User;
import com.primefuel.fulltank.platform.iam.domain.model.valueobjects.Roles;
import com.primefuel.fulltank.platform.iam.domain.repositories.RoleRepository;
import com.primefuel.fulltank.platform.iam.domain.repositories.UserRepository;
import com.primefuel.fulltank.platform.shared.application.result.ApplicationError;
import com.primefuel.fulltank.platform.shared.application.result.Result;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.List;

@Component
@Transactional
public class OperatorAccountRegistrationImpl implements OperatorAccountRegistration {

    static final int MIN_PASSWORD_LENGTH = 8;
    /** BCrypt ignores/rejects input past 72 <em>bytes</em>; accents and emojis take 2-4 bytes each. */
    static final int MAX_PASSWORD_BYTES = 72;

    private final UserRepository users;
    private final RoleRepository roles;
    private final HashingService hashing;

    public OperatorAccountRegistrationImpl(UserRepository users, RoleRepository roles, HashingService hashing) {
        this.users = users;
        this.roles = roles;
        this.hashing = hashing;
    }

    @Override
    public Result<OperatorAccount, ApplicationError> register(Long providerId, String username, String password) {
        if (providerId == null) {
            return Result.failure(ApplicationError.validationError("providerId", "A provider is required"));
        }
        if (username == null || username.isBlank()) {
            return Result.failure(ApplicationError.validationError("username", "A username is required"));
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            return Result.failure(ApplicationError.validationError("password",
                    "The password must have at least " + MIN_PASSWORD_LENGTH + " characters"));
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            return Result.failure(ApplicationError.validationError("password",
                    "The password cannot exceed " + MAX_PASSWORD_BYTES + " bytes in UTF-8"));
        }
        if (users.existsByUsername(username)) {
            return Result.failure(ApplicationError.conflict("User", "Username already exists"));
        }
        var role = roles.findByName(Roles.ROLE_OPERATOR);
        if (role.isEmpty()) {
            return Result.failure(ApplicationError.notFound("Role", Roles.ROLE_OPERATOR.name()));
        }
        // Same hashing as sign-up; no company, no membership: the account only reaches its own driver's data.
        var saved = users.save(new User(username, hashing.encode(password), List.of(role.get()), null, providerId));
        return Result.success(new OperatorAccount(saved.getId(), saved.getUsername(), providerId));
    }
}
