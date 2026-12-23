package io.store.order.client;

/** Cart or Catalog could not be reached in time, or answered with something unexpected. Becomes a 503. */
public class DependencyUnavailableException extends RuntimeException {

    private final String service;

    public DependencyUnavailableException(String service, String message, Throwable cause) {
        super(message, cause);
        this.service = service;
    }

    /** Which service failed, for example "Cart" or "Catalog". */
    public String service() {
        return service;
    }
}
