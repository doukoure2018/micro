-- V246 : diffusion de l'application mobile (DSIG, 29/12/2026)
--
-- L'APK de l'application des agents de crédit se passait de la main à la main : un fichier sur
-- un poste, puis WhatsApp. Personne ne savait quelle version tournait sur quel téléphone.
-- La plateforme devient le canal : l'administrateur dépose l'APK, une page publique
-- (/application-mobile) le sert avec un QR code et une notice d'installation.
--
-- Une ligne par APK déposé. L'historique reste : remettre en ligne une version précédente est
-- le retour en arrière. Le numéro de version, le code de version et le paquet ne sont PAS
-- saisis : le serveur les lit dans le manifeste de l'APK, pour que ce qui est affiché soit ce
-- qui s'installe.

CREATE TABLE mobile_version (
    id              BIGSERIAL PRIMARY KEY,
    statut          VARCHAR(12)  NOT NULL DEFAULT 'DEPOT',   -- DEPOT (en cours), DISPONIBLE, EN_LIGNE
    version_nom     VARCHAR(40),                             -- versionName du manifeste (1.0.0)
    version_code    INTEGER,                                 -- versionCode du manifeste
    paquet          VARCHAR(120),                            -- package du manifeste
    notes           TEXT,                                    -- ce qui change, affiché aux agents
    obligatoire     BOOLEAN      NOT NULL DEFAULT FALSE,     -- lu par l'application au lot 2
    nom_fichier     VARCHAR(200),                            -- nom du fichier déposé, pour mémoire
    taille          BIGINT       NOT NULL,                   -- octets annoncés, vérifiés à la clôture
    sha256          VARCHAR(64),
    telechargements INTEGER      NOT NULL DEFAULT 0,
    depose_par      VARCHAR(160) NOT NULL,
    depose_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    mise_en_ligne_par VARCHAR(160),
    mise_en_ligne_at  TIMESTAMPTZ,
    CONSTRAINT chk_mobile_version_statut CHECK (statut IN ('DEPOT', 'DISPONIBLE', 'EN_LIGNE'))
);

-- Une seule version servie au public à la fois.
CREATE UNIQUE INDEX uq_mobile_version_en_ligne ON mobile_version (statut) WHERE statut = 'EN_LIGNE';
