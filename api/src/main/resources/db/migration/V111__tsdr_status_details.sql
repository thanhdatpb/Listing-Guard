-- The TSDR status check, made trustworthy and read a little further (ADR-113). Additive: no row is changed.
--
-- 1. A run can end REFUSED: the USPTO refused the key, or answered 404 for everything, which is what a key of another USPTO service
--    is reported to give. Then nothing is stored as "not found".
-- 2. An answer already asked for also says who owns the mark, its registration number and the goods and services it covers. They are
--    shown beside a finding and decide nothing.
--
-- Privacy: the owner is a name of the public register and can be a private person. It is stored without an address, an e-mail, a phone
-- number or an attorney, it is read only to be shown beside a finding the viewer may see, and it is in no log and no report.

-- keep in sync with com.thanhdatpb.listingguard.api.trademark.tsdr.TsdrStatusStore.RunStatus
ALTER TABLE tsdr_status_run DROP CONSTRAINT tsdr_status_run_status_check;
ALTER TABLE tsdr_status_run ADD CONSTRAINT tsdr_status_run_status_check
    CHECK (status IN ('RUNNING', 'DONE', 'INCOMPLETE', 'STOPPED', 'REFUSED', 'FAILED'));

ALTER TABLE tsdr_status
    -- the name only
    ADD COLUMN owner_name          VARCHAR(300),
    ADD COLUMN registration_number VARCHAR(8) CHECK (registration_number ~ '^[0-9]{1,8}$'),
    -- one line for each class: its number, ": " and its text; cut when the document is longer
    ADD COLUMN goods_services      VARCHAR(2000),
    -- like the status, only an answer that was read has them
    ADD CONSTRAINT ck_tsdr_status_details CHECK (call_result = 'OK'
        OR (owner_name IS NULL AND registration_number IS NULL AND goods_services IS NULL));
