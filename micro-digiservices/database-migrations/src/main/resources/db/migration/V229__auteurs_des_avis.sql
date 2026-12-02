-- =====================================================================================
-- V229 : l'auteur de chaque avis du circuit de credit, par son compte et non par son nom
-- Demande DSIG du 2026-12-02 (analyse de la gestion des avis)
-- =====================================================================================
--
-- Jusqu'ici un avis n'etait signe que d'un texte libre (validated_by_da = « Prenom Nom »),
-- et celui de l'agent de credit d'aucun auteur du tout : cod_usuarios, seul repere, est
-- reecrit a chaque transfert de charge (rotation). Consequences relevees en production :
--   - impossible d'afficher le telephone ou l'adresse de l'auteur d'un avis ;
--   - 608 avis de DA portent un nom que deux comptes partagent ;
--   - 7 823 dossiers avances sur 9 607 n'ont aucun avis d'agent dans avis_agent_credit
--     (l'approbation passait par un chemin qui ne l'ecrivait pas), et 1 822 portent le
--     texte automatique « Corrections effectuées » a la place d'un avis.
--
-- Ces colonnes sont renseignees par l'application a chaque avis donne a partir de cette
-- livraison. L'existant n'est PAS repris ici : il est retrouve a la lecture (par le nom,
-- le role et le perimetre pour DA/DR/DE/DG ; par la table avis pour l'agent). Une reprise
-- en masse toucherait des lignes hors contrainte CHECK NOT VALID (piege de la V216).

ALTER TABLE demandeindividuel
    ADD COLUMN IF NOT EXISTS avis_ac_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS date_avis_ac    TIMESTAMP,
    ADD COLUMN IF NOT EXISTS avis_da_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS avis_dr_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS avis_de_user_id BIGINT,
    ADD COLUMN IF NOT EXISTS avis_dg_user_id BIGINT;

COMMENT ON COLUMN demandeindividuel.avis_ac_user_id IS 'V229 : compte de l''agent de credit auteur de avis_agent_credit (fige a l''approbation)';
COMMENT ON COLUMN demandeindividuel.date_avis_ac    IS 'V229 : date de l''approbation qui a fige l''avis de l''agent de credit';
COMMENT ON COLUMN demandeindividuel.avis_da_user_id IS 'V229 : compte auteur de avis_da (validation DA), distinct de validated_by_da que le rejet reecrit';
COMMENT ON COLUMN demandeindividuel.avis_dr_user_id IS 'V229 : compte auteur de avis_dr';
COMMENT ON COLUMN demandeindividuel.avis_de_user_id IS 'V229 : compte auteur de avis_de';
COMMENT ON COLUMN demandeindividuel.avis_dg_user_id IS 'V229 : compte auteur de avis_dg';
