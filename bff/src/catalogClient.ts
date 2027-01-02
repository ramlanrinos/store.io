import type { Config } from "./config.js";
import { ServiceClient } from "./serviceClient.js";

export type { ServiceReply as CatalogReply, ServiceRequest as CatalogRequest } from "./serviceClient.js";

// Auth's admin API (users list, lock, unlock, summary, audit) is called the same way as the other services.
// The login-style calls stay in AuthClient.
export class AuthAdminClient extends ServiceClient {
  constructor(config: Config, timeoutMs = 5000) {
    super(config.services.auth, "Auth", timeoutMs);
  }
}

// Catalog, Cart, Order and Payment are all called the same way (see ServiceClient); only the base URL differs.
export class CatalogClient extends ServiceClient {
  constructor(config: Config, timeoutMs = 5000) {
    super(config.services.catalog, "Catalog", timeoutMs);
  }
}

export class CartClient extends ServiceClient {
  constructor(config: Config, timeoutMs = 5000) {
    super(config.services.cart, "Cart", timeoutMs);
  }
}

export class OrderClient extends ServiceClient {
  constructor(config: Config, timeoutMs = 5000) {
    super(config.services.order, "Order", timeoutMs);
  }
}

export class PaymentClient extends ServiceClient {
  constructor(config: Config, timeoutMs = 5000) {
    super(config.services.payment, "Payment", timeoutMs);
  }
}
