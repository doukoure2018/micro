-- =====================================================================================
-- V235 : PAR 180, PAR 712 et balance âgée dans la photo du portefeuille à risque
--        (demande DSIG du 09/12/2026)
-- =====================================================================================
--
-- Deux lectures du retard coexistent désormais sur l'écran :
--   · le PAR N cumulé (BCRG) : encours des crédits à N jours de retard OU PLUS — un crédit à
--     100 jours est dans le PAR 30, le PAR 60 et le PAR 90, les PAR ne s'additionnent pas ;
--   · la balance âgée : tranches EXCLUSIVES (à jour, 1-29, 30-59, 60-89, 90-119, 120-179,
--     180-711, 712 j et plus) dont la somme redonne exactement l'encours.
--
-- La balance âgée se déduit des cumuls par différence ; il ne manquait à la photo que deux
-- bornes (180 et 712) et l'encours des crédits en retard d'au moins un jour, qui isole le
-- portefeuille à jour et la tranche 1 à 29 jours.
--
-- Les photos déjà prises n'ont pas ces valeurs : elles restent à NULL, et non à 0, pour que
-- l'écran sache qu'il ne les connaît pas (un 0 ressemblerait à « aucun crédit à 180 j », et
-- « à jour » = encours − 0 gonflerait le portefeuille à jour de tout le retard). Leçon de la
-- V192, où PAR 60 et PAR 120 à zéro sur la photo du 29/10 auraient annoncé une hausse de six
-- points qui n'a jamais eu lieu.

ALTER TABLE portefeuille_risque_photo
    ADD COLUMN IF NOT EXISTS encours_retard NUMERIC(18,2),
    ADD COLUMN IF NOT EXISTS encours_par180 NUMERIC(18,2),
    ADD COLUMN IF NOT EXISTS nb_par180      INTEGER,
    ADD COLUMN IF NOT EXISTS encours_par712 NUMERIC(18,2),
    ADD COLUMN IF NOT EXISTS nb_par712      INTEGER;

COMMENT ON COLUMN portefeuille_risque_photo.encours_retard IS
'Encours des credits en retard d''au moins un jour. NULL = photo anterieure a la V235 (balance agee inconnue).';
COMMENT ON COLUMN portefeuille_risque_photo.encours_par180 IS
'PAR 180 cumule (plus ancienne echeance impayee a 180 j ou plus). NULL = photo anterieure a la V235.';
COMMENT ON COLUMN portefeuille_risque_photo.encours_par712 IS
'PAR 712 cumule (plus ancienne echeance impayee a 712 j ou plus). NULL = photo anterieure a la V235.';
