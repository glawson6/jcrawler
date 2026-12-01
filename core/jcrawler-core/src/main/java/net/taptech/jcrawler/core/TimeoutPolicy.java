package net.taptech.jcrawler.core;

/**
 * What {@link TaskRunner} does with a task that overruns its budget. {@link #ABANDON} matches Crawlee's
 * promise-race semantics; {@link #INTERRUPT} additionally interrupts the task thread and is opt-in.
 */
public enum TimeoutPolicy {
    ABANDON,
    INTERRUPT
}
