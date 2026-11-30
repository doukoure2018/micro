-- =====================================================================================
-- V228 : la borne de numero de mouvement de chaque photo, et les operations a cheval
-- Constat DSIG du 2026-11-30 (Koin, 924/24100000002)
-- =====================================================================================
--
-- SAF date un retrait au guichet de la CLOTURE de la caisse, pas du retrait : cinq retraits du
-- 25/11 dates 19:20:44.613 a la meme milliseconde, soldes debites avant la sauvegarde de 18 h 20.
-- Une fenetre par date les rangeait dans la photo suivante, ou le solde ne bougeait plus, et
-- l'ecran montrait de faux « soldes qui ne suivent pas leurs mouvements ».
--
-- L'outil (v1.18.0) emporte desormais avec chaque photo le plus grand numero de mouvement de la
-- copie lue ; entre deux photos, les mouvements sont bornes par numero. Une paire appariee peut
-- alors etre a cheval : mouvement dans une fenetre, ecriture comptable dans la suivante. Chaque
-- moitie est comptee dans sa fenetre et se compense a la photo suivante : ce n'est pas une anomalie.
ALTER TABLE rapprochement_photo
    ADD COLUMN IF NOT EXISTS borne_mouvement BIGINT;
COMMENT ON COLUMN rapprochement_photo.borne_mouvement IS
    'V228 : plus grand NUM_MOVIMIENTO de CC_MOVIMTO_MENSUAL dans la copie lue ; NULL avant l''outil v1.18.0';

ALTER TABLE rapprochement_photo_ligne
    ADD COLUMN IF NOT EXISTS nb_decalage      INTEGER,
    ADD COLUMN IF NOT EXISTS montant_decalage NUMERIC(20,2);
COMMENT ON COLUMN rapprochement_photo_ligne.montant_decalage IS
    'V228 : poids signe des paires a cheval sur deux fenetres (mouvement ici, ecriture dans la voisine) dans la variation du couple';
