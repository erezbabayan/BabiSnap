package com.babisnap.app;

/**
 * Ticket for background work whose result must open a card only while it is still wanted.
 * Every {@link #begin()}, {@link #cancel()} or newer start makes older tickets stale, so a slow lookup
 * that finishes after a cancel, a restart or a second lookup is dropped. Main thread only. Pure Java.
 */
final class ResolveGate {
    private int generation;

    /** Starts a new piece of work. Any earlier ticket is stale from now on. */
    int begin() { return ++generation; }

    /** The ticket of the work that is current right now. */
    int current() { return generation; }

    /** Drops whatever is in flight. */
    void cancel() { generation++; }

    /** True while this ticket is still the current one. */
    boolean valid(int ticket) { return ticket == generation; }
}
