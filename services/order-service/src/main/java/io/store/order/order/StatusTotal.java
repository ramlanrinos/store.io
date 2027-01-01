package io.store.order.order;

import java.math.BigDecimal;

/** One row of the summary query: how many orders have this status and what they add up to. */
public interface StatusTotal {

    OrderStatus getStatus();

    long getOrders();

    BigDecimal getTotal();
}
