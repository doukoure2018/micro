-- =====================================================================================
-- V236 : pré-remplissage des demandes de renouvellement (lot 1, 10/12/2026)
--
-- Un client qui revient ne doit plus être ressaisi de zéro : le formulaire reprend les
-- champs stables de sa dernière demande validée et le serveur recalcule le statut
-- (Nouveau / Renouvellement) et le rang depuis SAF. Ces colonnes gardent la trace de ce
-- qui a été repris, d'où, et de ce que SAF disait du membre à la saisie.
--
-- Toutes nullables : les dossiers antérieurs restent lisibles tels quels (leçon de la
-- V192 : jamais de zéro par défaut qui se ferait passer pour une mesure).
-- Les colonnes JSON portent un préfixe pre_saisie_ distinct des propriétés du DTO Java,
-- pour que le mapping automatique « SELECT * » les ignore.
-- =====================================================================================

ALTER TABLE demandeindividuel
    ADD COLUMN IF NOT EXISTS demande_origine_id BIGINT
        REFERENCES demandeindividuel(demandeindividuel_id),
    ADD COLUMN IF NOT EXISTS pre_saisie_origine JSONB,
    ADD COLUMN IF NOT EXISTS pre_saisie_credit_en_cours JSONB,
    ADD COLUMN IF NOT EXISTS pre_saisie_score JSONB,
    ADD COLUMN IF NOT EXISTS identite_deverrouillee_motif TEXT,
    ADD COLUMN IF NOT EXISTS statut_credit_source TEXT;

ALTER TABLE demandeindividuel DROP CONSTRAINT IF EXISTS chk_statut_credit_source;
ALTER TABLE demandeindividuel ADD CONSTRAINT chk_statut_credit_source
    CHECK (statut_credit_source IS NULL OR statut_credit_source IN ('SAF', 'SAISIE')) NOT VALID;

CREATE INDEX IF NOT EXISTS idx_demandeindividuel_demande_origine
    ON demandeindividuel (demande_origine_id);

COMMENT ON COLUMN demandeindividuel.demande_origine_id IS
    'V236 : demande précédente du même membre dont les champs stables ont été repris (renouvellement)';
COMMENT ON COLUMN demandeindividuel.pre_saisie_origine IS
    'V236 : origine de chaque champ pré-rempli à la saisie : {"nom":"DOSSIER","telephone":"SAISIE",...}';
COMMENT ON COLUMN demandeindividuel.pre_saisie_credit_en_cours IS
    'V236 : crédit SAF encore ouvert au moment de la saisie (agence, numéro, solde, situation), NULL sinon';
COMMENT ON COLUMN demandeindividuel.pre_saisie_score IS
    'V236 : score de confiance du membre à la saisie (classe, score, nouveauMembre)';
COMMENT ON COLUMN demandeindividuel.identite_deverrouillee_motif IS
    'V236 : motif saisi par l''agent pour modifier un champ d''identité repris du dossier précédent';
COMMENT ON COLUMN demandeindividuel.statut_credit_source IS
    'V236 : SAF = statut_credit et rang_credit calculés par le serveur depuis SAF ; SAISIE = SAF indisponible, valeurs de l''agent';
