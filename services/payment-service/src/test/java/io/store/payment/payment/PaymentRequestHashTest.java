package io.store.payment.payment;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class PaymentRequestHashTest {

    private static final UUID CUSTOMER = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Test
    void theSameRequestGivesTheSameHashEvenIfTheAmountHasDifferentScale() {
        String a = PaymentService.hash(new NewPayment(1, CUSTOMER, new BigDecimal("10"), Scenario.SUCCESS));
        String b = PaymentService.hash(new NewPayment(1, CUSTOMER, new BigDecimal("10.00"), Scenario.SUCCESS));
        assertThat(a).isEqualTo(b).hasSize(64);
    }

    @Test
    void anyChangedFieldChangesTheHash() {
        String base = PaymentService.hash(new NewPayment(1, CUSTOMER, new BigDecimal("10.00"), Scenario.SUCCESS));
        assertThat(PaymentService.hash(new NewPayment(2, CUSTOMER, new BigDecimal("10.00"), Scenario.SUCCESS)))
                .isNotEqualTo(base);
        assertThat(PaymentService.hash(new NewPayment(1, UUID.randomUUID(), new BigDecimal("10.00"), Scenario.SUCCESS)))
                .isNotEqualTo(base);
        assertThat(PaymentService.hash(new NewPayment(1, CUSTOMER, new BigDecimal("10.01"), Scenario.SUCCESS)))
                .isNotEqualTo(base);
        assertThat(PaymentService.hash(new NewPayment(1, CUSTOMER, new BigDecimal("10.00"), Scenario.DECLINED)))
                .isNotEqualTo(base);
    }
}
