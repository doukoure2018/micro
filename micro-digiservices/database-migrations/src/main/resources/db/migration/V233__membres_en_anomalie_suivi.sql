-- =====================================================================================
-- V233 : membres en anomalie — lot 2, l'écran de suivi et l'envoi aux directeurs d'agence
-- =====================================================================================
--
-- Le lot 1 (V232) relève chaque matin les personnes physiques en anomalie et envoie la liste
-- du réseau à la DSIG. Le lot 2 ajoute l'écran « Membres en anomalie » et le courriel de
-- chaque directeur d'agence, limité aux points de service de son agence.
--
-- Aucune table nouvelle : l'écran lit le journal membre_anomalie tenu depuis la V232.
--
-- Une rubrique distincte de ANOMALIES_MEMBRES, pour la même raison que CORRECTIONS_SUIVI et
-- COURRIEL_CORRECTIONS sont séparées : ANOMALIES_MEMBRES désigne les destinataires du courriel
-- du RÉSEAU ENTIER. L'accorder aux DA pour leur ouvrir l'écran leur enverrait chaque matin la
-- liste de toutes les agences.
--
--   ANOMALIES_MEMBRES        : courriel du réseau + écran sur tout le réseau (DSIG)
--   ANOMALIES_MEMBRES_SUIVI  : écran seul, borné au périmètre du compte
--                              (DA et RA : leur agence ; DR : sa délégation ; directions : réseau)

INSERT INTO habilitation_rubrique (code, libelle, famille, ordre) VALUES
    ('ANOMALIES_MEMBRES_SUIVI', 'Suivi des membres en anomalie (écran, sur son périmètre)', 'Clients', 54)
ON CONFLICT (code) DO NOTHING;

INSERT INTO habilitation_role_rubrique (role, service, rubrique_code) VALUES
    ('SUPER_ADMIN', '*',           'ANOMALIES_MEMBRES_SUIVI'),
    ('DA',          '*',           'ANOMALIES_MEMBRES_SUIVI'),
    ('RA',          '*',           'ANOMALIES_MEMBRES_SUIVI'),
    ('DR',          '*',           'ANOMALIES_MEMBRES_SUIVI'),
    ('DG',          '*',           'ANOMALIES_MEMBRES_SUIVI'),
    ('MANAGER',     'DE',          'ANOMALIES_MEMBRES_SUIVI'),
    ('MANAGER',     'DI',          'ANOMALIES_MEMBRES_SUIVI'),
    ('MANAGER',     'DC',          'ANOMALIES_MEMBRES_SUIVI'),
    ('MANAGER',     'Societariat', 'ANOMALIES_MEMBRES_SUIVI')
ON CONFLICT DO NOTHING;

INSERT INTO habilitation_departement_rubrique (departement_id, rubrique_code)
SELECT d.id, 'ANOMALIES_MEMBRES_SUIVI'
  FROM habilitation_departement d
 WHERE d.service = 'DSIG'
   AND d.code IN ('OPERATIONNEL', 'RESPONSABLE')
ON CONFLICT DO NOTHING;
