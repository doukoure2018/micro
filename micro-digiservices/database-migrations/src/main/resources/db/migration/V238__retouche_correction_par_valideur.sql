-- V238 : retouche d'une correction de personne physique par le valideur (proposition du 2026-12-11).
--
-- Le valideur peut corriger la saisie de l'agent en place, puis valider, au lieu de rejeter la fiche
-- et d'attendre que l'agent la reprenne. L'auteur de la saisie (id_user) ne change pas : la retouche
-- est tracee a part, pour l'audit et le suivi des lots, sans table nouvelle.
ALTER TABLE personne_physique
    ADD COLUMN IF NOT EXISTS retouche_par_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS retouche_le          TIMESTAMP,
    ADD COLUMN IF NOT EXISTS retouche_champs      JSONB;

COMMENT ON COLUMN personne_physique.retouche_par_user_id IS 'V238 : utilisateur (valideur) qui a retouche la saisie avant de la valider ; nul si la fiche a ete validee telle que saisie';
COMMENT ON COLUMN personne_physique.retouche_le IS 'V238 : date et heure de la retouche du valideur';
COMMENT ON COLUMN personne_physique.retouche_champs IS 'V238 : liste JSON des champs retouches : [{champ, libelle, valeurAgent, valeurValideur}]';
