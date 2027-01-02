package com.thanhdatpb.listingguard.api.llm;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A synthetic run writes a ledger and must never run against a database that holds anyone's work (AI-INT04). A fresh database
 * passes: the migrations leave one inactive legacy client and no account, listing or check.
 */
public final class DisposableDatabase {

    private DisposableDatabase() {
    }

    /** @throws IllegalStateException when the database holds a client, an account, a listing or a check */
    public static void require(JdbcTemplate jdbc) {
        Boolean used = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM client WHERE active) OR EXISTS (SELECT 1 FROM account)
                    OR EXISTS (SELECT 1 FROM workspace_listing) OR EXISTS (SELECT 1 FROM listing_check)
                    OR EXISTS (SELECT 1 FROM trademark_check)
                """, Boolean.class);
        if (!Boolean.FALSE.equals(used)) {
            throw new IllegalStateException("This database holds clients, accounts, listings or checks: a synthetic run needs a "
                    + "disposable database (docs/ai/provider-evaluation.md)");
        }
    }
}
