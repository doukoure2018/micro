-- =====================================================================================
-- V226 : le detail des variations jusqu'aux transactions, et le courriel des variations
-- Demande DSIG du 2026-11-29 (proposition https://claude.ai/artifact/YcEZnhSt1LDiLoyvCRJV6o)
-- =====================================================================================
--
-- 1. Les mouvements de compte client passes sans ecriture comptable voyagent desormais avec la
--    photo, ligne a ligne, comme les ecritures sans mouvement depuis V224 : l'export Excel des
--    variations peut ainsi pointer chaque anomalie, dans les deux sens.
CREATE TABLE IF NOT EXISTS rapprochement_photo_mouvement_sans_ecriture (
    id               BIGSERIAL     PRIMARY KEY,
    photo_ligne_id   BIGINT        NOT NULL REFERENCES rapprochement_photo_ligne(id) ON DELETE CASCADE,
    rang             SMALLINT      NOT NULL,
    numero_mouvement BIGINT,
    date_mouvement   TIMESTAMP,
    type_operation   VARCHAR(20),
    libelle_type     VARCHAR(120),
    compte_client    VARCHAR(30),
    produit          VARCHAR(20),
    sens             VARCHAR(1),
    montant          NUMERIC(20,2) NOT NULL DEFAULT 0,
    contribution     NUMERIC(20,2),
    libelle          VARCHAR(200),
    usager           VARCHAR(40),
    classe           VARCHAR(60)
);
CREATE INDEX IF NOT EXISTS idx_photo_mvt_sans_ecriture_ligne
    ON rapprochement_photo_mouvement_sans_ecriture (photo_ligne_id, rang);
COMMENT ON TABLE rapprochement_photo_mouvement_sans_ecriture IS
    'V226 : mouvements de compte client de la fenetre d''une variation sans ecriture comptable (ou ecriture sur un autre compte)';

-- Le poids signe de chaque ecriture dans l'ecart : l'export additionne les contributions pour
-- boucler avec la variation du couple, sans refaire la regle de signe de l'outil.
ALTER TABLE rapprochement_photo_ecriture_sans_mouvement
    ADD COLUMN IF NOT EXISTS contribution NUMERIC(20,2);

-- 2. La rubrique qui designe les destinataires du courriel des variations (quotidien et lundi).
--    Arbitrage du 29/11 : d'abord la DSIG seule, trois matins d'essai ; puis l'ecran de reglage de
--    la matrice (V179) l'ouvre aux roles DG, MANAGER/DE, MANAGER/DI, MANAGER/Audit, MANAGER/DF
--    sans nouvelle livraison. Les DA, RA et DR, eux, recoivent leur perimetre par role, derriere
--    le reglage variations.courriel.reseau (eteint par defaut).
INSERT INTO habilitation_rubrique (code, libelle, famille, ordre) VALUES
    ('COURRIEL_VARIATIONS', 'Courriel quotidien et hebdomadaire des variations d''ecarts', 'SAF et rapprochement', 37)
ON CONFLICT (code) DO NOTHING;

INSERT INTO habilitation_departement_rubrique (departement_id, rubrique_code)
SELECT d.id, 'COURRIEL_VARIATIONS'
  FROM habilitation_departement d
 WHERE d.service = 'DSIG'
   AND d.code IN ('OPERATIONNEL', 'RESPONSABLE')
ON CONFLICT DO NOTHING;
