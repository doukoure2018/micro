-- =====================================================================================
-- V234 : membres en anomalie — vérification dans SAF production, à la demande (08/12/2026)
-- =====================================================================================
--
-- Le relevé du matin lit la SAUVEGARDE : une fiche corrigée aujourd'hui ne quitte la liste
-- que demain. Le bouton « Vérifier dans SAF » de l'écran relit les fiches ouvertes dans la
-- PRODUCTION et ferme tout de suite celles qui sont devenues conformes (motif CORRIGE).
--
-- Ces deux colonnes disent qui a vérifié et quand. Une ligne fermée par une vérification
-- (verifie_par renseigné) ne sera pas rouverte par un relevé qui lit une sauvegarde prise
-- AVANT la vérification : cette sauvegarde montre encore l'ancienne fiche.

ALTER TABLE membre_anomalie ADD COLUMN IF NOT EXISTS verifie_prod_at TIMESTAMPTZ;
ALTER TABLE membre_anomalie ADD COLUMN IF NOT EXISTS verifie_par     VARCHAR(150);

COMMENT ON COLUMN membre_anomalie.verifie_prod_at IS
'Derniere verification de la fiche dans SAF PRODUCTION (bouton de l''ecran). Si la ligne a ete fermee par cette verification, corrige_at = verifie_prod_at.';
COMMENT ON COLUMN membre_anomalie.verifie_par IS
'Le compte digi qui a lance la derniere verification en production (nom et identifiant).';
