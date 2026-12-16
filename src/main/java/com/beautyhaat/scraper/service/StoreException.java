package com.beautyhaat.scraper.service;

/** A problem while talking to the main store. */
public class StoreException extends Exception {

    /** FATAL = the whole batch should stop (cannot log in / cannot reach the store). ITEM = only this product failed. */
    public enum Kind { FATAL, ITEM }

    private final Kind kind;

    public StoreException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    public boolean isFatal() {
        return kind == Kind.FATAL;
    }
}
