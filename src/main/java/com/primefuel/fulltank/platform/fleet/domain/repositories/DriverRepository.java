package com.primefuel.fulltank.platform.fleet.domain.repositories;

import com.primefuel.fulltank.platform.fleet.domain.model.aggregates.Driver;

import java.util.List;
import java.util.Optional;

public interface DriverRepository {
    Optional<Driver> findById(Long id);
    /** Reads the driver holding a pessimistic write lock until the caller's transaction ends. */
    Optional<Driver> findByIdForUpdate(Long id);
    List<Driver> findByProviderId(Long providerId);
    Optional<Driver> findByLicenseNumber(String licenseNumber);
    Optional<Driver> findByUserId(Long userId);
    Driver save(Driver driver);
}
