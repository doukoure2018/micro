-- =====================================================================================
-- V227 : le courriel des variations ouvert aux directions
-- Decision du 29/11/2026 : « ouvre des demain pour tout le reseau »
-- =====================================================================================
--
-- V226 reservait le courriel a la DSIG pour trois matins d'essai. Les directions recoivent le
-- reseau entier ; elles n'ont pas de departement dans la matrice (seuls DSIG et Audit en ont),
-- d'ou une attribution par role et par service, et non par l'ecran de reglage.
-- Les DA, RA et DR, eux, recoivent leur perimetre par le reglage variations.courriel.reseau
-- (application-prod.yml), pas par cette rubrique.
-- La Direction financiere est ajoutee (arbitrage 1 de la proposition) : elle porte deja le
-- suivi des corrections (SUIVI_ECARTS, V220).
INSERT INTO habilitation_role_rubrique (role, service, rubrique_code) VALUES
    ('DG',      '*',     'COURRIEL_VARIATIONS'),
    ('MANAGER', 'DE',    'COURRIEL_VARIATIONS'),
    ('MANAGER', 'DI',    'COURRIEL_VARIATIONS'),
    ('MANAGER', 'Audit', 'COURRIEL_VARIATIONS'),
    ('MANAGER', 'DF',    'COURRIEL_VARIATIONS')
ON CONFLICT DO NOTHING;
