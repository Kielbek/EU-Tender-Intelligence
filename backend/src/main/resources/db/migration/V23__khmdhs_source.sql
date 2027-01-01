-- Greece, below the EU thresholds: open data API of ΚΗΜΔΗΣ, the Central Electronic Registry of Public Contracts
-- (cerpp.eprocurement.gov.gr/khmdhs-opendata), anonymous. The API states no licence of its own; reuse of public sector
-- data falls under Law 4727/2020 (Directive (EU) 2019/1024) – to be confirmed in the legal review.
INSERT INTO data_sources (id, code, name, country_code, adapter_type, status, homepage_url, terms_url, notes)
VALUES ('0195f000-0000-7000-8000-000000000102', 'GR_KHMDHS', 'ΚΗΜΔΗΣ – Κεντρικό Ηλεκτρονικό Μητρώο Δημοσίων Συμβάσεων',
        'GR', 'KHMDHS_OPENDATA_API', 'INACTIVE', 'https://cerpp.eprocurement.gov.gr/khmdhs-opendata/swagger-ui/index.html',
        NULL,
        'POST /notice and /auction (paged, by entry or cancellation day). Legal contexts 5 and 7 (Law 4412/2016 '
        || 'below the thresholds) only; awards only for known calls. Licence statement pending (Law 4727/2020).');

-- Reference numbers (ΑΔΑΜ) of calls, amendments and awards → the procedure they belong to.
CREATE TABLE khmdhs_procedures (
    reference_number text PRIMARY KEY,
    procedure_key    text NOT NULL,
    created_at       timestamptz NOT NULL DEFAULT now()
);
