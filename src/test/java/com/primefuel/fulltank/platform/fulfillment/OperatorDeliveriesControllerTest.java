package com.primefuel.fulltank.platform.fulfillment;

import com.primefuel.fulltank.platform.fleet.api.FleetRegistry;
import com.primefuel.fulltank.platform.fleet.api.FleetReservations;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.RegisterDriverCommand;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.RegisterTankerCommand;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.ReserveFleetCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.model.aggregates.Delivery;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.CreateDeliveryCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.model.valueobjects.DeliveryPhysicalState;
import com.primefuel.fulltank.platform.fulfillment.domain.repositories.DeliveryRepository;
import com.primefuel.fulltank.platform.iam.infrastructure.authorization.sfs.model.UserDetailsImpl;
import com.primefuel.fulltank.platform.ordering.application.queryservices.FuelOrderQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The driver-operator (ROLE_OPERATOR) over HTTP: it reads and advances only the deliveries of the Driver linked
 * to its user, must name the receiver when it closes one, can never cancel, and the provider keeps its own flow.
 */
@SpringBootTest(properties = {
        "spring.profiles.active=test",
        "spring.datasource.url=jdbc:h2:mem:operator_deliveries;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "authorization.jwt.secret=0123456789abcdef0123456789abcdef"
})
@AutoConfigureMockMvc
class OperatorDeliveriesControllerTest {

    private static final AtomicLong ORDERS = new AtomicLong(9700);
    private static final AtomicLong USERS = new AtomicLong(7000);
    private static final AtomicLong PROVIDERS = new AtomicLong(700);
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DeliveryRepository deliveryRepository;

    @Autowired
    private FleetRegistry fleetRegistry;

    @Autowired
    private FleetReservations fleetReservations;

    @MockitoBean
    private FuelOrderQueryService fuelOrderQueryService;

    /** A provider with two operators, each one linked to its own driver. */
    private record Tenant(long providerId, long userA, long driverA, long userB, long driverB) {
        RequestPostProcessor operatorA() {
            return operator(userA, providerId);
        }

        RequestPostProcessor operatorB() {
            return operator(userB, providerId);
        }

        RequestPostProcessor provider() {
            return OperatorDeliveriesControllerTest.provider(providerId);
        }
    }

    private Tenant tenant() {
        long providerId = PROVIDERS.incrementAndGet();
        long userA = USERS.incrementAndGet();
        long userB = USERS.incrementAndGet();
        return new Tenant(providerId, userA, driver(providerId, userA), userB, driver(providerId, userB));
    }

    private long driver(long providerId, Long userId) {
        int n = SEQUENCE.incrementAndGet();
        return fleetRegistry.registerDriver(new RegisterDriverCommand(providerId, userId, "Op" + n, "Erador",
                "OP-LIC-" + n, "999000111", "op" + n + "@example.test", "AVAILABLE")).getOrElse(null).id();
    }

    private long delivery(long providerId, long driverId, String assignmentCommandId) {
        when(fuelOrderQueryService.findRequestedQuantity(anyLong())).thenReturn(Optional.of(100.0));
        var delivery = new Delivery(new CreateDeliveryCommand(
                ORDERS.incrementAndGet(), providerId, driverId, 22L, "2026-10-01", "seed"));
        delivery.dispatch();
        delivery.setAssignmentCommandId(assignmentCommandId);
        return deliveryRepository.save(delivery).getId();
    }

    private long delivery(long providerId, long driverId) {
        return delivery(providerId, driverId, null);
    }

    private DeliveryPhysicalState stateOf(long deliveryId) {
        return deliveryRepository.findById(deliveryId).orElseThrow().currentPhysicalState();
    }

    @Test
    void anOperatorListsOnlyItsOwnDeliveriesOrderedByWindowStart() throws Exception {
        var t = tenant();
        var tanker = fleetRegistry.registerTanker(new RegisterTankerCommand(t.providerId(),
                "OP-T-" + SEQUENCE.incrementAndGet(), "Volvo", "FH", 2000.0, "GALLONS", "AVAILABLE"))
                .getOrElse(null).id();
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        // Created first but scheduled later, so the id order is the opposite of the window order.
        var later = delivery(t.providerId(), t.driverA(), "op-ref-later-" + t.providerId());
        var sooner = delivery(t.providerId(), t.driverA(), "op-ref-sooner-" + t.providerId());
        var foreign = delivery(t.providerId(), t.driverB());
        assertThat(fleetReservations.reserve(new ReserveFleetCommand(t.providerId(), t.driverA(), tanker,
                "op-ref-later-" + t.providerId(), now.plus(2, ChronoUnit.DAYS),
                now.plus(2, ChronoUnit.DAYS).plus(2, ChronoUnit.HOURS), 100.0, "GALLONS")).isSuccess()).isTrue();
        assertThat(fleetReservations.reserve(new ReserveFleetCommand(t.providerId(), t.driverA(), tanker,
                "op-ref-sooner-" + t.providerId(), now.plus(1, ChronoUnit.DAYS),
                now.plus(1, ChronoUnit.DAYS).plus(2, ChronoUnit.HOURS), 100.0, "GALLONS")).isSuccess()).isTrue();

        mockMvc.perform(get("/api/operator/deliveries").with(t.operatorA()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(sooner))
                .andExpect(jsonPath("$[1].id").value(later))
                .andExpect(jsonPath("$[0].driver.id").value(t.driverA()))
                .andExpect(jsonPath("$[0].physicalState").value("ASSIGNED"))
                .andExpect(jsonPath("$[0].windowStart").isNotEmpty())
                .andExpect(jsonPath("$[?(@.id == %d)]".formatted(foreign)).isEmpty());
    }

    @Test
    void anOperatorWithoutALinkedDriverSeesAnEmptyListAndNoDetail() throws Exception {
        var t = tenant();
        long unlinkedUser = USERS.incrementAndGet();
        var unlinked = operator(unlinkedUser, t.providerId());
        long someDelivery = delivery(t.providerId(), t.driverA());

        mockMvc.perform(get("/api/operator/deliveries").with(unlinked))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/operator/deliveries/{id}", someDelivery).with(unlinked))
                .andExpect(status().isNotFound());
    }

    @Test
    void anOperatorWalksItsOwnDeliveryAndMustNameTheReceiverToClose() throws Exception {
        var t = tenant();
        var id = delivery(t.providerId(), t.driverA());
        var operator = t.operatorA();

        mockMvc.perform(post("/api/deliveries/{id}/start", id).with(operator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.physicalState").value("STARTED"));
        mockMvc.perform(post("/api/deliveries/{id}/arrive", id).with(operator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.physicalState").value("ARRIVED"));

        // Missing, blank or too long receiver: 400, and the delivery stays ARRIVED.
        for (var body : List.of(
                "{\"deliveredVolume\":40.0}",
                "{\"deliveredVolume\":40.0,\"receiverName\":\"   \"}",
                "{\"deliveredVolume\":40.0,\"receiverName\":\"%s\"}".formatted("a".repeat(121)))) {
            mockMvc.perform(post("/api/deliveries/{id}/complete", id).with(operator)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        assertThat(stateOf(id)).isEqualTo(DeliveryPhysicalState.ARRIVED);

        mockMvc.perform(post("/api/deliveries/{id}/complete", id).with(operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveredVolume\":40.0,\"receiverName\":\"Maria Quispe\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.physicalState").value("COMPLETED"))
                .andExpect(jsonPath("$.receiverName").value("Maria Quispe"));

        mockMvc.perform(get("/api/operator/deliveries/{id}", id).with(operator))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.physicalState").value("COMPLETED"))
                .andExpect(jsonPath("$.deliveredVolume").value(40.0))
                .andExpect(jsonPath("$.receiverName").value("Maria Quispe"));
    }

    @Test
    void anOperatorCanFailItsOwnDelivery() throws Exception {
        var t = tenant();
        var id = delivery(t.providerId(), t.driverA());

        mockMvc.perform(post("/api/deliveries/{id}/fail", id).with(t.operatorA())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Cliente ausente\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.physicalState").value("FAILED"));
    }

    @Test
    void anOperatorCannotSeeOrAdvanceAnotherDriversDelivery() throws Exception {
        var t = tenant();
        var id = delivery(t.providerId(), t.driverB());
        var operator = t.operatorA();

        mockMvc.perform(get("/api/operator/deliveries/{id}", id).with(operator))
                .andExpect(status().isNotFound());
        for (var action : List.of("start", "arrive")) {
            mockMvc.perform(post("/api/deliveries/{id}/" + action, id).with(operator))
                    .andExpect(status().isNotFound());
        }
        mockMvc.perform(post("/api/deliveries/{id}/complete", id).with(operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveredVolume\":1.0,\"receiverName\":\"Maria Quispe\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/deliveries/{id}/fail", id).with(operator)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"x\"}"))
                .andExpect(status().isNotFound());
        assertThat(stateOf(id)).isEqualTo(DeliveryPhysicalState.ASSIGNED);
    }

    @Test
    void anOperatorOfAnotherProviderCannotReachTheDelivery() throws Exception {
        var t = tenant();
        var other = tenant();
        var id = delivery(t.providerId(), t.driverA());

        mockMvc.perform(post("/api/deliveries/{id}/start", id).with(other.operatorA()))
                .andExpect(status().isNotFound());
        assertThat(stateOf(id)).isEqualTo(DeliveryPhysicalState.ASSIGNED);
    }

    @Test
    void anOperatorCannotCancelEvenItsOwnDelivery() throws Exception {
        var t = tenant();
        var id = delivery(t.providerId(), t.driverA());

        mockMvc.perform(post("/api/deliveries/{id}/cancel", id).with(t.operatorA())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"No quiero\"}"))
                .andExpect(status().isNotFound());
        assertThat(stateOf(id)).isEqualTo(DeliveryPhysicalState.ASSIGNED);
    }

    @Test
    void theProviderKeepsItsFlowAndTheReceiverNameIsOptionalForIt() throws Exception {
        var t = tenant();
        var withoutName = delivery(t.providerId(), t.driverA());
        var withName = delivery(t.providerId(), t.driverA());
        var cancelled = delivery(t.providerId(), t.driverA());
        var provider = t.provider();

        for (var id : List.of(withoutName, withName)) {
            mockMvc.perform(post("/api/deliveries/{id}/start", id).with(provider)).andExpect(status().isOk());
            mockMvc.perform(post("/api/deliveries/{id}/arrive", id).with(provider)).andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/deliveries/{id}/complete", withoutName).with(provider)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveredVolume\":10.0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.physicalState").value("COMPLETED"));
        mockMvc.perform(post("/api/deliveries/{id}/complete", withName).with(provider)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveredVolume\":10.0,\"receiverName\":\"Rosa Diaz\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.receiverName").value("Rosa Diaz"));
        mockMvc.perform(post("/api/deliveries/{id}/cancel", cancelled).with(provider)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Pedido anulado\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.physicalState").value("CANCELLED"));

        mockMvc.perform(get("/api/deliveries").with(provider))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == %d)].receiverName".formatted(withName)).value("Rosa Diaz"));
    }

    @Test
    void theOperatorEndpointsAreForOperatorsOnly() throws Exception {
        var t = tenant();
        var id = delivery(t.providerId(), t.driverA());

        mockMvc.perform(get("/api/operator/deliveries").with(t.provider())).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/operator/deliveries/{id}", id).with(t.provider()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/deliveries").with(t.operatorA())).andExpect(status().isForbidden());
    }

    private static RequestPostProcessor operator(long userId, long providerId) {
        return principal(userId, providerId, "ROLE_OPERATOR");
    }

    private static RequestPostProcessor provider(long providerId) {
        return principal(providerId, providerId, "ROLE_PROVIDER");
    }

    private static RequestPostProcessor principal(long userId, long providerId, String role) {
        var principal = new UserDetailsImpl(userId, "user-" + userId, "encoded", null, providerId,
                List.of(new SimpleGrantedAuthority(role)));
        return authentication(new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
