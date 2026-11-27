package com.primefuel.fulltank.platform.fleet.interfaces.rest.resources;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Credentials of the operator account of a driver. The password has at least 8 characters and at most 72
 * <em>bytes</em> in UTF-8 (the BCrypt limit, enforced by the account registration); the provider always comes
 * from the principal, never from the body.
 */
public record DriverAccessInputResource(
        @NotBlank @Size(max = 100) String username,
        @NotBlank @Size(min = 8) String password) {
}
