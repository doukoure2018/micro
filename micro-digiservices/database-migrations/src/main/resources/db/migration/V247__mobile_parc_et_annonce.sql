-- V247 : application mobile, lot 2 de la diffusion (DSIG, 29/12/2026)
--
-- La V246 a fait de la plateforme le canal de l'APK. Il reste à savoir qui l'a installé, à
-- prévenir quand une version sort, et à pouvoir exiger une mise à jour.
--
-- 1. LE PARC. Jusqu'ici seule la table appareil_mobile disait quelque chose d'un téléphone,
--    et seulement s'il avait obtenu un jeton de notification : un agent qui refuse les
--    notifications n'existait pas. mobile_installation tient une ligne par compte, écrite à
--    chaque ouverture de l'application, jeton ou pas : la version réellement installée.
--
-- 2. L'ANNONCE. Mettre une version en ligne ne prévient personne. L'annonce est un geste
--    séparé (notification dans l'application, SMS en option) dont la trace reste sur la version.
--
-- 3. LA VERSION MINIMALE n'a pas de colonne : c'est le plus grand code parmi les versions
--    marquées « obligatoire » qui ont été mises en ligne. Elle se calcule, elle ne se saisit pas.

CREATE TABLE mobile_installation (
    user_id            BIGINT       PRIMARY KEY REFERENCES users (user_id),
    version_nom        VARCHAR(40),
    version_code       INTEGER,
    plateforme         VARCHAR(16),
    modele             VARCHAR(80),
    premier_contact_at TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    dernier_contact_at TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP
);

COMMENT ON TABLE mobile_installation IS
    'V247 : la version de l''application mobile installee par chaque compte, ecrite a chaque ouverture. Une ligne par compte : le dernier telephone qui a parle.';

ALTER TABLE mobile_version
    ADD COLUMN annonce_at   TIMESTAMPTZ,
    ADD COLUMN annonce_par  VARCHAR(160),
    ADD COLUMN annonce_notifications INTEGER,
    ADD COLUMN annonce_sms  INTEGER;

-- Une catégorie de plus pour le centre de notifications : la sortie d'une version.
ALTER TABLE notification_mobile DROP CONSTRAINT ck_notification_categorie;
ALTER TABLE notification_mobile ADD CONSTRAINT ck_notification_categorie CHECK (categorie IN (
    'PORTEFEUILLE', 'RECOUVREMENT', 'SYNCHRONISATION', 'RECLAMATION', 'DOSSIER', 'APPLICATION'));
