package com.primefuel.fulltank.platform.fleet.domain.model.commands;

/**
 * Gives a driver an operator account. {@code providerId} is the owner resolved from the principal, never the
 * body; {@code username}/{@code password} are the credentials of the new ROLE_OPERATOR user.
 */
public record GrantDriverAccessCommand(Long providerId, Long driverId, String username, String password) {
}
