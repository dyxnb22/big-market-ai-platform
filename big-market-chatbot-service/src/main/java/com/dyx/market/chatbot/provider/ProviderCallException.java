package com.dyx.market.chatbot.provider;

/** Deliberately omits upstream response bodies, URLs, credentials and prompts. */
public final class ProviderCallException extends RuntimeException {
    public enum Outcome { REJECTED, UNKNOWN }
    private final Outcome outcome;
    public ProviderCallException(Outcome outcome) {
        super("Provider attempt " + outcome.name());
        this.outcome = outcome;
    }
    public Outcome outcome() { return outcome; }
}
