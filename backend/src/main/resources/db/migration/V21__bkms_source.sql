-- Germany, below the EU thresholds: the Bekanntmachungsservice of the Datenservice Öffentlicher Einkauf
-- (oeffentlichevergabe.de, Beschaffungsamt des BMI). Daily eForms exports through its OpenData API, anonymous; the data
-- is published under CC0 (Open-Data-Richtlinie of the service). Notices under EU directives are in the same exports
-- but come from TED.
UPDATE data_sources
SET adapter_type = 'BKMS_OPENDATA_EFORMS',
    status       = 'INACTIVE',
    homepage_url = 'https://oeffentlichevergabe.de',
    terms_url    = 'https://oeffentlichevergabe.de/ui/de/Open-Data-Richtlinie',
    notes        = 'GET /api/notice-exports?pubDay=YYYY-MM-DD&format=eforms.zip. National notices only: regulatory '
                   || 'domain de-* (UVgO, VOB/A, VOL/A, budget law) or other with subtypes E1-E5. CC0.',
    updated_at   = now()
WHERE code = 'DE_OEFFENTLICHEVERGABE';
