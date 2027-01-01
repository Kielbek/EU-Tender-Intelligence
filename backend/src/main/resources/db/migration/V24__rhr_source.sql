-- Estonia: open data of the Public Procurement Register (Riigihangete register, riigihanked.riik.ee), one eForms XML
-- file a month for calls and one for awards. Licence stated by the register: CC BY-SA 3.0 EE (attribution, share-alike).
INSERT INTO data_sources (id, code, name, country_code, adapter_type, status, homepage_url, terms_url, notes)
VALUES ('0195f000-0000-7000-8000-000000000103', 'EE_RHR', 'Riigihangete register', 'EE', 'RHR_OPENDATA_XML',
        'INACTIVE', 'https://riigihanked.riik.ee/rhr-web/#/open-data',
        'https://creativecommons.org/licenses/by-sa/3.0/ee/legalcode',
        'GET /rhr/api/public/v1/opendata/{notice|notice_award}/YYYY/month/M/xml. Procedure key shared with TED '
        || '(eforms:<procedure id>); procedures already imported from TED are left to TED.');
