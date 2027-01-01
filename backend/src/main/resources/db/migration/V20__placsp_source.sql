-- Spain, below the EU thresholds: PLACSP open-data ATOM feeds (Ministerio de Hacienda, Dirección General del
-- Patrimonio del Estado), published for reuse under Ley 37/2007 – free, with attribution, meaning not distorted,
-- date of update shown. Two feeds: contractor profiles hosted on PLACSP and regional platforms aggregated into it
-- (minor contracts excluded in both). Folders above the thresholds / sent to the OJEU come from TED instead.
UPDATE data_sources
SET adapter_type = 'PLACSP_ATOM_V3',
    status       = 'INACTIVE',
    homepage_url = 'https://contrataciondelestado.es',
    terms_url    = 'https://contrataciondelestado.es/wps/portal/DatosAbiertos',
    notes        = 'sindicacion_643 (profiles) and sindicacion_1044 (aggregated platforms), CODICE entries. '
                   || 'Source: Plataforma de Contratación del Sector Público (Ministerio de Hacienda).',
    updated_at   = now()
WHERE code = 'ES_PLACSP';
