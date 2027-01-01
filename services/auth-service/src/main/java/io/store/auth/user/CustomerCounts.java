package io.store.auth.user;

/** One row of the summary query: customer counts, computed by MySQL. */
public interface CustomerCounts {

    long getTotal();

    long getActive();

    long getLocked();

    long getRecent();
}
