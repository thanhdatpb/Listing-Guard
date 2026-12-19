-- ADR-103: sign-in by e-mail and password. NULL until the person has set one by a link sent to the address.
ALTER TABLE account ADD COLUMN password_hash VARCHAR(100);
