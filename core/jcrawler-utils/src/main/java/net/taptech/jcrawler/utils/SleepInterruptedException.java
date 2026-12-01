package net.taptech.jcrawler.utils;

/** Unchecked wrapper thrown by {@link Sleep} when the sleeping thread is interrupted. */
public class SleepInterruptedException extends RuntimeException {

    public SleepInterruptedException(InterruptedException cause) {
        super("Sleep interrupted", cause);
    }
}
