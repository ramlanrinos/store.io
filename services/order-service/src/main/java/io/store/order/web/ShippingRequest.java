package io.store.order.web;

import io.store.order.order.ShippingAddress;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The delivery address. Name, first line, city and phone are required; the second line is optional. */
public record ShippingRequest(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Size(max = 150) String line1,
        @Size(max = 150) String line2,
        @NotBlank @Size(max = 80) String city,
        @NotBlank @Pattern(regexp = "^\\+?[0-9][0-9 \\-]{6,18}[0-9]$",
                message = "must be a phone number of 8 to 20 digits, spaces or dashes") String phone) {

    ShippingAddress toAddress() {
        String second = line2 == null || line2.isBlank() ? null : line2.strip();
        return new ShippingAddress(name.strip(), line1.strip(), second, city.strip(), phone.strip());
    }
}
