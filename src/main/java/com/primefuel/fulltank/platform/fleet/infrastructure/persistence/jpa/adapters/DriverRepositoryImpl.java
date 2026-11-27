package com.primefuel.fulltank.platform.fleet.infrastructure.persistence.jpa.adapters;

import com.primefuel.fulltank.platform.fleet.domain.model.aggregates.Driver;
import com.primefuel.fulltank.platform.fleet.domain.repositories.DriverRepository;
import com.primefuel.fulltank.platform.fleet.infrastructure.persistence.jpa.assemblers.DriverPersistenceAssembler;
import com.primefuel.fulltank.platform.fleet.infrastructure.persistence.jpa.repositories.DriverPersistenceRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public class DriverRepositoryImpl implements DriverRepository {

    private final DriverPersistenceRepository persistenceRepository;

    public DriverRepositoryImpl(DriverPersistenceRepository persistenceRepository) {
        this.persistenceRepository = persistenceRepository;
    }

    @Override
    public Optional<Driver> findById(Long id) {
        return persistenceRepository.findById(id).map(DriverPersistenceAssembler::toDomain);
    }

    @Override
    public Optional<Driver> findByIdForUpdate(Long id) {
        return persistenceRepository.lockById(id).map(DriverPersistenceAssembler::toDomain);
    }

    @Override
    public List<Driver> findByProviderId(Long providerId) {
        return persistenceRepository.findByProviderId(providerId).stream()
                .map(DriverPersistenceAssembler::toDomain).toList();
    }

    @Override
    public Optional<Driver> findByLicenseNumber(String licenseNumber) {
        return persistenceRepository.findByLicenseNumber(licenseNumber).map(DriverPersistenceAssembler::toDomain);
    }

    @Override
    public Optional<Driver> findByUserId(Long userId) {
        return persistenceRepository.findByUserId(userId).map(DriverPersistenceAssembler::toDomain);
    }

    @Override
    public Driver save(Driver driver) {
        return DriverPersistenceAssembler.toDomain(
                persistenceRepository.save(DriverPersistenceAssembler.toPersistence(driver)));
    }
}
