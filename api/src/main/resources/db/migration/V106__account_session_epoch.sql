-- ADR-108: a new password ends the other sessions of the account. A session keeps the epoch it signed in with; a request whose epoch differs is signed out.
ALTER TABLE account ADD COLUMN session_epoch INTEGER NOT NULL DEFAULT 0;
