-- V248 : la date du code qui tourne sur chaque telephone (DSIG, 29/12/2026)
--
-- Avec les mises a jour a chaud, le code JavaScript de l'application n'arrive plus seulement
-- dans un APK : il est aussi publie a part et telecharge par les telephones. Deux telephones de
-- meme version (meme APK) peuvent donc faire tourner deux codes differents. Le suivi du parc
-- (V247) ne connaissait que la version de l'APK ; il garde maintenant la date du code en
-- service, que le telephone declare a chaque ouverture : celle de l'APK, ou celle de la
-- derniere mise a jour a chaud appliquee.

ALTER TABLE mobile_installation ADD COLUMN contenu_at TIMESTAMPTZ;

COMMENT ON COLUMN mobile_installation.contenu_at IS
    'V248 : date du code JavaScript en service sur le telephone (APK ou derniere mise a jour a chaud). Vide = application d''avant les mises a jour a chaud.';
