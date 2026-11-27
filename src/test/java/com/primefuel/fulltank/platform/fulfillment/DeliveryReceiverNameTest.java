package com.primefuel.fulltank.platform.fulfillment;

import com.primefuel.fulltank.platform.fulfillment.domain.model.aggregates.Delivery;
import com.primefuel.fulltank.platform.fulfillment.domain.model.commands.CreateDeliveryCommand;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The receiver of a physical close is part of its evidence: trimmed, optional at the aggregate, max 120. */
class DeliveryReceiverNameTest {

    private static Delivery delivering() {
        var delivery = new Delivery(new CreateDeliveryCommand(1L, 2L, 3L, 4L, "2026-10-01", "seed"));
        delivery.dispatch();
        delivery.start();
        delivery.arrive();
        delivery.beginDelivering();
        return delivery;
    }

    @Test
    void completePhysicalKeepsTheTrimmedReceiverName() {
        var delivery = delivering();

        delivery.completePhysical(40.0, 100.0, "  Maria Quispe  ");

        assertThat(delivery.getReceiverName()).isEqualTo("Maria Quispe");
        assertThat(delivery.getDeliveredVolume()).isEqualTo(40.0);
    }

    @Test
    void aBlankReceiverNameIsStoredAsNull() {
        var delivery = delivering();

        delivery.completePhysical(40.0, 100.0, "   ");

        assertThat(delivery.getReceiverName()).isNull();
    }

    @Test
    void aReceiverNameOfExactlyOneHundredTwentyCharactersIsAccepted() {
        var delivery = delivering();

        delivery.completePhysical(40.0, 100.0, "a".repeat(120));

        assertThat(delivery.getReceiverName()).hasSize(120);
    }

    @Test
    void aReceiverNameLongerThanOneHundredTwentyCharactersIsRejected() {
        var delivery = delivering();

        assertThatThrownBy(() -> delivery.completePhysical(40.0, 100.0, "a".repeat(121)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("120");
        assertThat(delivery.getReceiverName()).isNull();
    }
}
