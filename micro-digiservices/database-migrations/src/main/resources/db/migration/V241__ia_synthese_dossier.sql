-- V241 : synthese IA du dossier de credit individuel (chantier IA, lot 1).
-- Une ligne par generation : la derniere est affichee au DA, les precedentes restent
-- comme journal (cout, jetons, version du prompt) pour l'evaluation et le suivi des depenses.
-- Aucune donnee d'identite n'est stockee ici : le contenu est la synthese rendue par le modele.

CREATE TABLE IF NOT EXISTS ia_synthese_dossier (
    synthese_id           BIGSERIAL PRIMARY KEY,
    demandeindividuel_id  BIGINT      NOT NULL REFERENCES demandeindividuel (demandeindividuel_id) ON DELETE CASCADE,
    statut                VARCHAR(10) NOT NULL CHECK (statut IN ('EN_COURS', 'PRETE', 'ECHEC')),
    motif                 VARCHAR(15) NOT NULL CHECK (motif IN ('SOUMISSION', 'REGENERATION')),
    declenchee_par        VARCHAR(100) NOT NULL,
    version_prompt        VARCHAR(20) NOT NULL,
    modele                VARCHAR(60) NOT NULL,
    effort                VARCHAR(10) NOT NULL,
    contenu               JSONB,
    erreur                TEXT,
    jetons_entree         INTEGER,
    jetons_sortie         INTEGER,
    cout_usd              NUMERIC(10, 4),
    duree_ms              INTEGER,
    created_at            TIMESTAMP   NOT NULL DEFAULT now(),
    terminee_at           TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_ia_synthese_dossier_demande
    ON ia_synthese_dossier (demandeindividuel_id, created_at DESC);

COMMENT ON TABLE ia_synthese_dossier IS
    'Synthese IA du dossier de credit (V241) : preparee pour le DA, jamais une decision. Une ligne par generation.';
