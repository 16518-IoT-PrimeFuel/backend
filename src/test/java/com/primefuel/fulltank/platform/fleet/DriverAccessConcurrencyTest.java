package com.primefuel.fulltank.platform.fleet;

import com.primefuel.fulltank.platform.fleet.api.FleetCatalog;
import com.primefuel.fulltank.platform.fleet.api.FleetRegistry;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.GrantDriverAccessCommand;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.RegisterDriverCommand;
import com.primefuel.fulltank.platform.shared.application.result.ApplicationError;
import com.primefuel.fulltank.platform.shared.application.result.Result;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two simultaneous grants for the same driver must produce exactly one account: the loser answers 409 and
 * must not leave an orphan user behind (its username stays free).
 */
@SpringBootTest(properties = {
        "spring.profiles.active=test",
        "spring.datasource.url=jdbc:h2:mem:driver_access_concurrency;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "authorization.jwt.secret=0123456789abcdef0123456789abcdef"
})
class DriverAccessConcurrencyTest {

    private static final long PROVIDER = 9901L;

    @Autowired
    private FleetRegistry fleetRegistry;

    @Autowired
    private FleetCatalog fleetCatalog;

    private long driver(String license) {
        return fleetRegistry.registerDriver(new RegisterDriverCommand(PROVIDER, null, "Race", "Driver", license,
                "999000111", license + "@example.test", "AVAILABLE")).getOrElse(null).id();
    }

    @Test
    void twoSimultaneousGrantsForOneDriverCreateExactlyOneAccount() throws Exception {
        long driverId = driver("RACE-1");
        var usernames = List.of("race-a@example.test", "race-b@example.test");
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        var futures = new ArrayList<java.util.concurrent.Future<Result<FleetCatalog.DriverSnapshot, ApplicationError>>>();
        for (var username : usernames) {
            futures.add(pool.submit(() -> {
                start.await();
                return fleetRegistry.grantDriverAccess(
                        new GrantDriverAccessCommand(PROVIDER, driverId, username, "Secret123"));
            }));
        }
        start.countDown();
        var results = new ArrayList<Result<FleetCatalog.DriverSnapshot, ApplicationError>>();
        for (var future : futures) {
            results.add(future.get(30, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertThat(results).filteredOn(Result::isSuccess).hasSize(1);
        assertThat(results).filteredOn(Result::isFailure).hasSize(1);
        var winner = results.stream().filter(Result::isSuccess).findFirst().orElseThrow().getOrElse(null);
        assertThat(fleetCatalog.findDriver(driverId).orElseThrow().userId()).isEqualTo(winner.userId());

        // The loser created no account: its username is still free for another driver.
        var loserIndex = results.get(0).isSuccess() ? 1 : 0;
        long other = driver("RACE-2");
        assertThat(fleetRegistry.grantDriverAccess(
                new GrantDriverAccessCommand(PROVIDER, other, usernames.get(loserIndex), "Secret123")).isSuccess())
                .isTrue();
    }
}
