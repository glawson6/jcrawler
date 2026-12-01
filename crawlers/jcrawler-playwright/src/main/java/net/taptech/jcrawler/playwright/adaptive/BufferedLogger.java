package net.taptech.jcrawler.playwright.adaptive;

import org.slf4j.Logger;
import org.slf4j.Marker;
import org.slf4j.event.Level;
import org.slf4j.helpers.AbstractLogger;
import org.slf4j.spi.LoggingEventBuilder;

import java.util.ArrayList;
import java.util.List;

/**
 * Records log calls of an attempt and replays them onto the real logger only when the attempt wins (the port of
 * Crawlee's log proxy).
 */
final class BufferedLogger extends AbstractLogger {

    private record Call(Level level, Marker marker, String message, Object[] args, Throwable error) {
    }

    private final Logger target;
    private final List<Call> calls = new ArrayList<>();

    BufferedLogger(Logger target) {
        this.target = target;
        this.name = target.getName();
    }

    synchronized void replay() {
        for (Call c : calls) {
            LoggingEventBuilder b = target.makeLoggingEventBuilder(c.level());
            if (c.marker() != null) {
                b = b.addMarker(c.marker());
            }
            if (c.error() != null) {
                b = b.setCause(c.error());
            }
            if (c.args() != null) {
                for (Object a : c.args()) {
                    b = b.addArgument(a);
                }
            }
            b.log(c.message());
        }
        calls.clear();
    }

    synchronized void discard() {
        calls.clear();
    }

    synchronized int size() {
        return calls.size();
    }

    @Override
    protected String getFullyQualifiedCallerName() {
        return null;
    }

    @Override
    protected synchronized void handleNormalizedLoggingCall(Level level, Marker marker, String msg, Object[] arguments, Throwable throwable) {
        calls.add(new Call(level, marker, msg, arguments, throwable));
    }

    @Override public boolean isTraceEnabled() { return target.isTraceEnabled(); }
    @Override public boolean isTraceEnabled(Marker marker) { return target.isTraceEnabled(marker); }
    @Override public boolean isDebugEnabled() { return target.isDebugEnabled(); }
    @Override public boolean isDebugEnabled(Marker marker) { return target.isDebugEnabled(marker); }
    @Override public boolean isInfoEnabled() { return target.isInfoEnabled(); }
    @Override public boolean isInfoEnabled(Marker marker) { return target.isInfoEnabled(marker); }
    @Override public boolean isWarnEnabled() { return target.isWarnEnabled(); }
    @Override public boolean isWarnEnabled(Marker marker) { return target.isWarnEnabled(marker); }
    @Override public boolean isErrorEnabled() { return target.isErrorEnabled(); }
    @Override public boolean isErrorEnabled(Marker marker) { return target.isErrorEnabled(marker); }
}
