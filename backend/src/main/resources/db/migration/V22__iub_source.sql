-- Latvia, below the EU thresholds: open data of the Iepirkumu uzraudzības birojs (Procurement Monitoring Bureau),
-- open.iub.gov.lv. One JSON file of eForms notices per publication day, anonymous; CC0 (public domain statement on
-- iub.gov.lv/en/open-data). Notices under EU directives are in the same files but come from TED.
INSERT INTO data_sources (id, code, name, country_code, adapter_type, status, homepage_url, terms_url, notes)
VALUES ('0195f000-0000-7000-8000-000000000101', 'LV_IUB', 'Iepirkumu uzraudzības birojs – atvērtie dati', 'LV',
        'IUB_OPENDATA_JSON', 'INACTIVE', 'https://open.iub.gov.lv/data', 'https://iub.gov.lv/en/open-data',
        'GET /data/notice/YYYY/MM/DD-MM-YYYY.json. National notices only: procedureLegalBasis not *-over '
        || '(PIL below thresholds, Article 9 small procurements, MK 104, defence/security below thresholds); '
        || 'contract execution reports skipped. CC0.');
