-- =====================================================================================
-- V231 : l'anomalie de chaque fiche d'un lot, et la reprise d'un membre deja corrige
-- Constat du 2026-12-03 sur l'export BI de l'agence KALOUM (755 membres)
-- =====================================================================================
--
-- L'export de la BI ne nomme pas l'anomalie : c'est la cellule vide qui la dit (date
-- d'expiration de la piece 701 fois, secteur d'activite 87 fois, date de naissance 11 fois).
-- 26 membres deja corriges et valides dans digi y figuraient encore, a raison :
--   * 23 portent l'activite 199 « A NE PAS UTILISER » dans SAF, que la BI lit comme un
--     secteur vide (87 secteurs vides sur 87 = activite 199, verifie sur la copie SAF) ;
--   * 3 gardent dans SAF une piece sans date d'expiration.
-- Un membre deja corrige que le fichier montre encore en anomalie entre donc dans le lot
-- comme une REPRISE, au lieu d'etre refuse (V230).

ALTER TABLE correction_lot_fiche ADD COLUMN IF NOT EXISTS anomalies VARCHAR(200);
ALTER TABLE correction_lot_fiche ADD COLUMN IF NOT EXISTS reprise BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE correction_lot_fiche ADD COLUMN IF NOT EXISTS corrige_avant_le DATE;

COMMENT ON COLUMN correction_lot_fiche.anomalies IS
    'V231 : les champs que le fichier importe montre vides, en codes separes par des virgules (NAISSANCE, TELEPHONE, PIECE, NUMERO_PIECE, EXPIRATION, PROFESSION, SECTEUR). Nul = le fichier ne le dit pas.';
COMMENT ON COLUMN correction_lot_fiche.reprise IS
    'V231 : vrai = le membre etait deja corrige et valide a l''import, mais le fichier le montre encore en anomalie.';
COMMENT ON COLUMN correction_lot_fiche.corrige_avant_le IS
    'V231 : pour une reprise, la date de la validation precedente.';
