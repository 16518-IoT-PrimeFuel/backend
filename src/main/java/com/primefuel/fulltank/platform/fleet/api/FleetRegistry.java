package com.primefuel.fulltank.platform.fleet.api;

import com.primefuel.fulltank.platform.fleet.domain.model.commands.GrantDriverAccessCommand;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.RegisterDriverCommand;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.RegisterTankerCommand;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.UpdateDriverCommand;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.UpdateTankerCommand;
import com.primefuel.fulltank.platform.shared.application.result.ApplicationError;
import com.primefuel.fulltank.platform.shared.application.result.Result;

/**
 * Write seam over the fleet catalog: register/update and the explicit enable/disable commands. Deleting a
 * resource is not modelled — it is disabled ({@link #deactivateDriver}, {@link #deactivateTanker}) so the
 * history is preserved (S12).
 */
public interface FleetRegistry {

    Result<FleetCatalog.DriverSnapshot, ApplicationError> registerDriver(RegisterDriverCommand command);

    Result<FleetCatalog.DriverSnapshot, ApplicationError> updateDriver(UpdateDriverCommand command);

    Result<FleetCatalog.DriverSnapshot, ApplicationError> deactivateDriver(Long driverId);

    Result<FleetCatalog.DriverSnapshot, ApplicationError> activateDriver(Long driverId);

    /**
     * Gives a driver of {@code command.providerId()} an operator account and links it. One transaction: the
     * account is only created once the driver is known to be owned and still without access. Failures: not
     * found (missing or foreign driver), conflict (driver already has access, username taken) and validation.
     */
    Result<FleetCatalog.DriverSnapshot, ApplicationError> grantDriverAccess(GrantDriverAccessCommand command);

    Result<FleetCatalog.TankerSnapshot, ApplicationError> registerTanker(RegisterTankerCommand command);

    Result<FleetCatalog.TankerSnapshot, ApplicationError> updateTanker(UpdateTankerCommand command);

    Result<FleetCatalog.TankerSnapshot, ApplicationError> deactivateTanker(Long tankerId);

    Result<FleetCatalog.TankerSnapshot, ApplicationError> activateTanker(Long tankerId);
}
