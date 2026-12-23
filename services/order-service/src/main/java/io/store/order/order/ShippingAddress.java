package io.store.order.order;

/** Where the order goes. Line 2 is optional. */
public record ShippingAddress(String name, String line1, String line2, String city, String phone) {
}
