-- France, below the EU thresholds: BOAMP through the official API of DILA (data.gouv.fr "API BOAMP", Premier
-- ministre / DILA, Licence Ouverte 2.0 – free reuse with attribution). Anonymous; status becomes ACTIVE after the first
-- good import. Above-threshold French notices (family JOUE) are imported from TED, not from here.
UPDATE data_sources
SET adapter_type = 'BOAMP_ODS_API_V2',
    status       = 'INACTIVE',
    homepage_url = 'https://www.boamp.fr',
    terms_url    = 'https://www.etalab.gouv.fr/licence-ouverte-open-licence/',
    notes        = 'boamp-datadila.opendatasoft.com dataset boamp (records API v2.1). Families FNS (90 k EUR to EU '
                   || 'thresholds), MAPA (< 90 k EUR) and DSP. Source: DILA / BOAMP, Licence Ouverte 2.0.',
    updated_at   = now()
WHERE code = 'FR_BOAMP';
