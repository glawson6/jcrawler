package net.taptech.jcrawler.events;

import java.util.Optional;

/** Payload of {@link EventType#STATUS_MESSAGE}. */
public record StatusMessageEvent(String crawlerId, String message, boolean isStatusMessageTerminal, Optional<String> level) {
}
