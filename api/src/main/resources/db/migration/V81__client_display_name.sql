ALTER TABLE client ADD COLUMN display_name VARCHAR(120);

UPDATE client SET display_name = name;

ALTER TABLE client ALTER COLUMN display_name SET NOT NULL;
ALTER TABLE client ADD CONSTRAINT ck_client_display_name
    CHECK (display_name ~ '[^[:space:]]' AND display_name !~ '[[:cntrl:]]');

-- PostgreSQL column defaults cannot reference another column.
CREATE FUNCTION client_default_display_name() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.display_name := COALESCE(NEW.display_name, NEW.name);
    RETURN NEW;
END;
$$;

CREATE TRIGGER client_default_display_name
    BEFORE INSERT ON client
    FOR EACH ROW WHEN (NEW.display_name IS NULL)
    EXECUTE FUNCTION client_default_display_name();
