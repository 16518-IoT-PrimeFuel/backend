package com.primefuel.fulltank.platform.fulfillment.domain.model.commands;

/**
 * Closes the physical delivery with its evidence: the delivered volume (U11, 2026-09-22 — a numeric
 * volume, no photo/signature) and, optionally, who received it. Partial deliveries are legal
 * ({@code deliveredVolume ≤ requestedVolume}); both volumes are kept and are never forced to match.
 */
public record CompletePhysicalDeliveryCommand(Long deliveryId, Double deliveredVolume, String receiverName) {

    /** A close without a named receiver (the provider flow, where it is optional). */
    public CompletePhysicalDeliveryCommand(Long deliveryId, Double deliveredVolume) {
        this(deliveryId, deliveredVolume, null);
    }
}
