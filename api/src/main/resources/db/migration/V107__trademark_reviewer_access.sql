ALTER TABLE account ALTER COLUMN role TYPE varchar(32);
ALTER TABLE account DROP CONSTRAINT ck_account_role;
ALTER TABLE account ADD CONSTRAINT ck_account_role CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER', 'TRADEMARK_REVIEWER'));

ALTER TABLE workspace_project_member ADD COLUMN enabled boolean NOT NULL DEFAULT TRUE;
