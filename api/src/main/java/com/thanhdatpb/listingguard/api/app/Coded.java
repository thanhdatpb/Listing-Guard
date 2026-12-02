package com.thanhdatpb.listingguard.api.app;

/**
 * A value of a view model that is one of a list (ADR-080 §1.1.1): {@code code} is the stable name a program reads, {@code label} the words of the reader's language.
 * A template prints the label; another frontend may translate the code itself.
 */
public record Coded(String code, String label) {
}
