-- V249 : la cle de signature de chaque APK depose (DSIG, 30/12/2026)
--
-- Android n'accepte une mise a jour que signee par la meme cle que l'application installee.
-- Le 29/12/2026, l'APK 1.0.0 mis en ligne venait d'une construction locale signee par la cle
-- « Android Debug » ; la 1.1.0, signee par la cle du projet, ne pouvait pas s'installer
-- par-dessus, et la cle de debogage est publique. Le serveur lit desormais le certificat de
-- chaque APK au depot : il refuse la cle de debogage, et refuse un APK dont la cle differe de
-- celle de la version en ligne. L'empreinte est gardee ici pour que l'ecran la montre.
--
-- Les lignes existantes restent vides : l'empreinte est lue dans le fichier la premiere fois
-- qu'on en a besoin.

ALTER TABLE mobile_version ADD COLUMN certificat_sha256 VARCHAR(64);

COMMENT ON COLUMN mobile_version.certificat_sha256 IS
    'V249 : empreinte SHA-256 du certificat de signature de l''APK. Deux versions ne se remplacent sur un telephone que si elle est identique.';
