package com.primefuel.fulltank.platform.notification;

import com.primefuel.fulltank.platform.fleet.api.FleetRegistry;
import com.primefuel.fulltank.platform.fleet.domain.model.commands.RegisterDriverCommand;
import com.primefuel.fulltank.platform.fulfillment.application.internal.commandservices.DeliveryLifecycleServiceImpl;
import com.primefuel.fulltank.platform.fulfillment.domain.model.aggregates.Delivery;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.AssignDeliveryCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.CancelDeliveryCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.CreateDeliveryCommand;
import com.primefuel.fulltank.platform.fulfillment.domain.repositories.DeliveryRepository;
import com.primefuel.fulltank.platform.iam.application.commandservices.MembershipCommandService;
import com.primefuel.fulltank.platform.iam.application.commandservices.OnboardingCommandService;
import com.primefuel.fulltank.platform.iam.domain.model.commands.GrantMembershipCommand;
import com.primefuel.fulltank.platform.iam.domain.model.commands.OnboardOrganizationCommand;
import com.primefuel.fulltank.platform.iam.domain.model.valueobjects.MembershipRole;
import com.primefuel.fulltank.platform.iam.domain.model.valueobjects.OrganizationType;
import com.primefuel.fulltank.platform.notification.application.internal.listeners.DriverDeliveryNotificationListener;
import com.primefuel.fulltank.platform.notification.domain.model.aggregates.Notification;
import com.primefuel.fulltank.platform.notification.domain.model.valueobjects.NotificationChannel;
import com.primefuel.fulltank.platform.notification.domain.model.valueobjects.NotificationType;
import com.primefuel.fulltank.platform.notification.domain.repositories.NotificationRepository;
import com.primefuel.fulltank.platform.shared.events.EventEnvelope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The assigned driver (and only the driver) is told when a delivery is assigned or cancelled. The recipient is
 * resolved through the public api seams of fulfillment and fleet, never from the organization's members.
 */
@SpringBootTest(properties = {
        "spring.profiles.active=test",
        "spring.datasource.url=jdbc:h2:mem:driver_delivery_notification;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "authorization.jwt.secret=0123456789abcdef0123456789abcdef"
})
class DriverDeliveryNotificationTest {

    private static final AtomicInteger SEQUENCE = new AtomicInteger();
    private static final AtomicLong USERS = new AtomicLong(8100);
    private static final AtomicLong ORDERS = new AtomicLong(9800);

    @Autowired
    private DriverDeliveryNotificationListener listener;

    @Autowired
    private DeliveryLifecycleServiceImpl lifecycle;

    @Autowired
    private DeliveryRepository deliveryRepository;

    @Autowired
    private FleetRegistry fleetRegistry;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Autowired
    private OnboardingCommandService onboardingCommandService;

    @Autowired
    private MembershipCommandService membershipCommandService;

    /** A provider organization with an owner and a member, and a driver whose account is {@code driverUserId}. */
    private record Scenario(long organizationId, long owner, long member, long driverUserId, long deliveryId) {
    }

    private Scenario scenario(Long driverUserId) {
        int n = SEQUENCE.incrementAndGet();
        long owner = USERS.incrementAndGet();
        long member = USERS.incrementAndGet();
        var organization = onboardingCommandService.handle(new OnboardOrganizationCommand(
                "Driver Notice Org " + n, "DRV" + n, OrganizationType.DISTRIBUTOR, owner)).getOrElse(null);
        assertThat(membershipCommandService.handle(new GrantMembershipCommand(
                organization.getId(), member, MembershipRole.MEMBER)).isSuccess()).isTrue();
        long providerId = 800 + n;
        var driver = fleetRegistry.registerDriver(new RegisterDriverCommand(providerId, driverUserId, "Notice", "Driver",
                "NOT-LIC-" + n, "999000111", "notice" + n + "@example.test", "AVAILABLE")).getOrElse(null);
        var delivery = new Delivery(new CreateDeliveryCommand(
                ORDERS.incrementAndGet(), providerId, driver.id(), 22L, "2026-10-01", "seed"));
        long deliveryId = deliveryRepository.save(delivery).getId();
        return new Scenario(organization.getId(), owner, member, driverUserId == null ? -1 : driverUserId, deliveryId);
    }

    private static EventEnvelope envelope(String type, Scenario s, long version, String payload) {
        return new EventEnvelope(UUID.randomUUID(), type, "Delivery", String.valueOf(s.deliveryId()),
                s.organizationId(), version, Instant.now(), payload);
    }

    private List<Notification> notificationsFor(long userId, NotificationType type) {
        return notificationRepository.findByUserId(userId).stream()
                .filter(notification -> notification.getType() == type)
                .toList();
    }

    @Test
    void onlyTheAssignedDriverReceivesTheAssignmentOnceEvenIfTheEventReplays() {
        var s = scenario(USERS.incrementAndGet());
        var event = envelope("delivery.assigned.v1", s, 1, "{}");

        listener.on(event);
        listener.on(event);

        var received = notificationsFor(s.driverUserId(), NotificationType.DELIVERY_ASSIGNED);
        assertThat(received).hasSize(1);
        var notification = received.get(0);
        assertThat(notification.getTitle()).isEqualTo("Nueva entrega asignada");
        assertThat(notification.getMessage())
                .isEqualTo("Tienes una nueva entrega asignada. Revísala en Mis entregas.");
        assertThat(notification.getReferenceId()).isEqualTo(s.deliveryId());
        assertThat(notification.getChannel()).isEqualTo(NotificationChannel.IN_APP);
        assertThat(notificationsFor(s.owner(), NotificationType.DELIVERY_ASSIGNED)).isEmpty();
        assertThat(notificationsFor(s.member(), NotificationType.DELIVERY_ASSIGNED)).isEmpty();
    }

    @Test
    void theTypeIsStoredByNameAndNotByOrdinal() {
        var s = scenario(USERS.incrementAndGet());
        listener.on(envelope("delivery.assigned.v1", s, 1, "{}"));
        listener.on(envelope("delivery.failed.v1", s, 2, "{\"terminalState\":\"CANCELLED\"}"));

        var stored = jdbc.queryForList("select type from notifications where user_id = ? order by id",
                String.class, s.driverUserId());

        assertThat(stored).containsExactly("DELIVERY_ASSIGNED", "DELIVERY_CANCELLED");
    }

    @Test
    void theInboxKeyFitsItsColumnForTheLargestDeliveryIdAndVersion() {
        // consumed_events.event_id is varchar(36): an oversized key would fail inside the producer's transaction.
        var s = scenario(USERS.incrementAndGet());
        var huge = new EventEnvelope(UUID.randomUUID(), "delivery.assigned.v1", "Delivery",
                String.valueOf(Long.MAX_VALUE), s.organizationId(), (long) Integer.MAX_VALUE, Instant.now(), "{}");

        listener.on(huge);
        listener.on(new EventEnvelope(UUID.randomUUID(), "delivery.failed.v1", "Delivery",
                String.valueOf(Long.MAX_VALUE), s.organizationId(), (long) Integer.MAX_VALUE, Instant.now(),
                "{\"terminalState\":\"CANCELLED\"}"));
    }

    @Test
    void aRealAssignmentNotifiesTheDriverAndNobodyInTheProviderOrganization() {
        var s = scenario(USERS.incrementAndGet());

        assertThat(lifecycle.handle(new AssignDeliveryCommand(s.deliveryId())).isSuccess()).isTrue();

        assertThat(notificationsFor(s.driverUserId(), NotificationType.DELIVERY_ASSIGNED)).hasSize(1);
        assertThat(notificationsFor(s.owner(), NotificationType.DELIVERY_ASSIGNED)).isEmpty();
        assertThat(notificationsFor(s.member(), NotificationType.DELIVERY_ASSIGNED)).isEmpty();
    }

    @Test
    void aDriverWithoutAnAccountIsSkippedWithoutFailing() {
        var s = scenario(null);

        listener.on(envelope("delivery.assigned.v1", s, 1, "{}"));

        assertThat(notificationRepository.findByUserId(s.owner())).isEmpty();
        assertThat(notificationRepository.findByUserId(s.member())).isEmpty();
    }

    @Test
    void aCancellationNotifiesTheDriverOnceEvenWhenTheEventIsPublishedToTwoOrganizations() {
        var s = scenario(USERS.incrementAndGet());
        var payload = "{\"terminalState\":\"CANCELLED\",\"reason\":\"x\"}";

        // The provider envelope and the buyer envelope share aggregate and version but not the event id.
        listener.on(envelope("delivery.failed.v1", s, 3, payload));
        listener.on(envelope("delivery.failed.v1", s, 3, payload));

        var received = notificationsFor(s.driverUserId(), NotificationType.DELIVERY_CANCELLED);
        assertThat(received).hasSize(1);
        assertThat(received.get(0).getTitle()).isEqualTo("Entrega cancelada");
        assertThat(received.get(0).getMessage()).isEqualTo("El distribuidor canceló una de tus entregas.");
        assertThat(received.get(0).getReferenceId()).isEqualTo(s.deliveryId());
    }

    @Test
    void aFailureIsNotACancellationAndDoesNotNotifyTheDriver() {
        var s = scenario(USERS.incrementAndGet());

        listener.on(envelope("delivery.failed.v1", s, 3, "{\"terminalState\":\"FAILED\",\"reason\":\"x\"}"));

        assertThat(notificationRepository.findByUserId(s.driverUserId())).isEmpty();
    }

    @Test
    void aRealProviderCancellationNotifiesTheDriver() {
        var s = scenario(USERS.incrementAndGet());
        assertThat(lifecycle.handle(new AssignDeliveryCommand(s.deliveryId())).isSuccess()).isTrue();

        assertThat(lifecycle.handle(new CancelDeliveryCommand(s.deliveryId(), "Pedido anulado")).isSuccess())
                .isTrue();

        assertThat(notificationsFor(s.driverUserId(), NotificationType.DELIVERY_CANCELLED)).hasSize(1);
        assertThat(notificationsFor(s.owner(), NotificationType.DELIVERY_CANCELLED)).isEmpty();
    }
}
