package com.thanhdatpb.listingguard.trademark.catalog;

/** Read-only port for the complaint-backed known-enforcer dictionary used by weak-mark rules. */
@FunctionalInterface
public interface KnownEnforcerLookup {

    KnownEnforcerLookup EMPTY = (owner, mark) -> false;

    boolean isKnownEnforcer(String owner, String mark);
}
