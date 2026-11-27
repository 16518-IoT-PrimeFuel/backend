package com.primefuel.fulltank.platform.fulfillment.interfaces.rest.resources;

/**
 * Evidence for closing a delivery physically: the delivered volume (U11 — numeric only, no photo or
 * signature) and who received it. The volume may be less than the requested one; both values are kept. The
 * receiver name (max 120) is optional for the provider and mandatory for the operator.
 */
public record CompleteDeliveryResource(Double deliveredVolume, String receiverName) {
}
