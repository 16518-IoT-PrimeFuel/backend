package com.primefuel.fulltank.platform.notification.application.internal.listeners;

import com.primefuel.fulltank.platform.fleet.api.FleetCatalog;
import com.primefuel.fulltank.platform.fulfillment.api.DeliveryTrackingLookup;
import com.primefuel.fulltank.platform.notification.domain.model.aggregates.Notification;
import com.primefuel.fulltank.platform.notification.domain.model.commands.NotificationFanoutCommand;
import com.primefuel.fulltank.platform.notification.domain.model.valueobjects.NotificationChannel;
import com.primefuel.fulltank.platform.notification.domain.model.valueobjects.NotificationType;
import com.primefuel.fulltank.platform.notification.domain.repositories.NotificationRepository;
import com.primefuel.fulltank.platform.shared.events.EventEnvelope;
import com.primefuel.fulltank.platform.shared.events.EventInbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Tells the driver-operator about its own deliveries: a new assignment ({@code delivery.assigned.v1}) and a
 * provider cancellation ({@code delivery.failed.v1} with {@code terminalState = CANCELLED}).
 *
 * <p>Unlike {@link NotificationFanoutListener} the recipient is not an organization member: the operator has
 * no membership on purpose, so the driver is resolved from the delivery through the public
 * {@link DeliveryTrackingLookup} and {@link FleetCatalog} seams, and only that user is notified. A driver
 * without an account is skipped.
 *
 * <p>Idempotent per delivery transition: the inbox key is event type + delivery + aggregate version, so a
 * replay of the same event and the second envelope of a cancellation (published once to the provider's
 * organization and once to the buyer's, with different event ids) both collapse into one notification.
 */
@Service
public class DriverDeliveryNotificationListener {

    public static final String CONSUMER = "notification-driver-delivery";

    private static final Logger LOG = LoggerFactory.getLogger(DriverDeliveryNotificationListener.class);
    private static final NotificationChannel CHANNEL = NotificationChannel.IN_APP;

    private final EventInbox inbox;
    private final DeliveryTrackingLookup deliveries;
    private final FleetCatalog fleet;
    private final NotificationRepository notificationRepository;
    private final ObjectMapper json;

    public DriverDeliveryNotificationListener(EventInbox inbox,
                                              DeliveryTrackingLookup deliveries,
                                              FleetCatalog fleet,
                                              NotificationRepository notificationRepository,
                                              ObjectMapper json) {
        this.inbox = inbox;
        this.deliveries = deliveries;
        this.fleet = fleet;
        this.notificationRepository = notificationRepository;
        this.json = json;
    }

    @EventListener
    @Order(Ordered.LOWEST_PRECEDENCE)
    @Transactional
    public void on(EventEnvelope envelope) {
        var spec = specFor(envelope);
        var deliveryId = deliveryId(envelope);
        if (spec == null || deliveryId == null) {
            return;
        }
        // consumed_events.event_id is varchar(36): a short prefix keeps "<p>:<long>:<int>" (max 32) inside it.
        var key = spec.keyPrefix + deliveryId + ":" + envelope.aggregateVersion();
        if (!inbox.consume(CONSUMER, key)) {
            return;
        }
        var driverUserId = deliveries.findAssignedDelivery(deliveryId)
                .flatMap(delivery -> fleet.findDriver(delivery.driverId()))
                .map(FleetCatalog.DriverSnapshot::userId);
        if (driverUserId.isEmpty()) {
            return;
        }
        try {
            notificationRepository.save(new Notification(new NotificationFanoutCommand(
                    driverUserId.get(), envelope.organizationId(), envelope.eventId().toString(), spec.type,
                    spec.title, spec.message, deliveryId, CHANNEL)));
        } catch (RuntimeException exception) {
            LOG.warn("driver delivery notification failed eventId={} eventType={} userId={}: {}",
                    envelope.eventId(), envelope.eventType(), driverUserId.get(), exception.getMessage());
        }
    }

    private Spec specFor(EventEnvelope envelope) {
        if (envelope.eventType() == null) {
            return null;
        }
        return switch (envelope.eventType()) {
            case "delivery.assigned.v1" -> Spec.ASSIGNED;
            case "delivery.failed.v1" -> isCancellation(envelope.payload()) ? Spec.CANCELLED : null;
            default -> null;
        };
    }

    private boolean isCancellation(String payload) {
        try {
            return "CANCELLED".equals(json.readTree(payload).path("terminalState").asString(""));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static Long deliveryId(EventEnvelope envelope) {
        try {
            return envelope.aggregateId() == null ? null : Long.valueOf(envelope.aggregateId());
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private enum Spec {
        ASSIGNED("a:", NotificationType.DELIVERY_ASSIGNED, "Nueva entrega asignada",
                "Tienes una nueva entrega asignada. Revísala en Mis entregas."),
        CANCELLED("c:", NotificationType.DELIVERY_CANCELLED, "Entrega cancelada",
                "El distribuidor canceló una de tus entregas.");

        private final String keyPrefix;
        private final NotificationType type;
        private final String title;
        private final String message;

        Spec(String keyPrefix, NotificationType type, String title, String message) {
            this.keyPrefix = keyPrefix;
            this.type = type;
            this.title = title;
            this.message = message;
        }
    }
}
