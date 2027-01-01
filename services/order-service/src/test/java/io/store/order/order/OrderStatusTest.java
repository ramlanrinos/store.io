package io.store.order.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The transition table of ADR-0009 and ADR-0010, checked for every pair of states. */
class OrderStatusTest {

    private static final Map<OrderStatus, Set<OrderStatus>> EXPECTED = Map.of(
            OrderStatus.PENDING, Set.of(OrderStatus.PENDING_PAYMENT, OrderStatus.CANCELLED),
            OrderStatus.PENDING_PAYMENT, Set.of(OrderStatus.PAID, OrderStatus.FAILED, OrderStatus.CANCELLED),
            OrderStatus.PAID, Set.of(OrderStatus.PROCESSING, OrderStatus.REFUNDED),
            OrderStatus.PROCESSING, Set.of(OrderStatus.SHIPPED, OrderStatus.REFUNDED),
            OrderStatus.SHIPPED, Set.of(OrderStatus.DELIVERED),
            OrderStatus.DELIVERED, Set.of(),
            OrderStatus.FAILED, Set.of(),
            OrderStatus.CANCELLED, Set.of(),
            OrderStatus.REFUNDED, Set.of());

    @Test
    void onlyTheListedMovesAreAllowed() {
        for (OrderStatus from : OrderStatus.values()) {
            for (OrderStatus to : OrderStatus.values()) {
                assertThat(from.canMoveTo(to))
                        .as("%s -> %s", from, to)
                        .isEqualTo(EXPECTED.get(from).contains(to));
            }
        }
    }

    @Test
    void fulfilmentOnlyMovesForwardAndNothingShippedCanBeRefunded() {
        assertThat(OrderStatus.SHIPPED.canMoveTo(OrderStatus.PROCESSING)).isFalse();
        assertThat(OrderStatus.SHIPPED.canMoveTo(OrderStatus.PAID)).isFalse();
        assertThat(OrderStatus.DELIVERED.canMoveTo(OrderStatus.SHIPPED)).isFalse();
        assertThat(OrderStatus.PROCESSING.canMoveTo(OrderStatus.PAID)).isFalse();
        assertThat(OrderStatus.SHIPPED.canMoveTo(OrderStatus.REFUNDED)).isFalse();
        assertThat(OrderStatus.DELIVERED.canMoveTo(OrderStatus.REFUNDED)).isFalse();
    }

    @Test
    void anOrderNeverMovesToItself() {
        for (OrderStatus status : OrderStatus.values()) {
            assertThat(status.canMoveTo(status)).isFalse();
        }
    }

    @Test
    void aForbiddenMoveIsAProgrammingError() {
        assertThatThrownBy(() -> OrderStatus.PAID.requireMoveTo(OrderStatus.CANCELLED))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("PAID to CANCELLED");
        OrderStatus.PAID.requireMoveTo(OrderStatus.REFUNDED); // allowed: no exception
    }
}
