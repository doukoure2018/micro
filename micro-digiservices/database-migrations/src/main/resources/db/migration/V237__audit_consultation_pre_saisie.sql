-- =====================================================================================
-- V237 : deux écrans de plus dans le journal des consultations (lot 2 et 3 du
-- pré-remplissage des renouvellements, 10/12/2026).
--
-- PRE_SAISIE : un agent a ouvert le dossier de pré-saisie d'un membre (fiche SAF, crédits,
--   soldes s'il y a droit). Le détail dit quels blocs ont été lus et si les soldes l'ont été.
-- IDENTITE_DEVERROUILLEE : un agent a modifié un champ d'identité repris du dossier
--   précédent ; le détail est son motif, l'objet la demande créée et son dossier d'origine.
-- Aucune colonne ne change : ecran est un texte libre (V195).
-- =====================================================================================

COMMENT ON COLUMN audit_consultation.ecran IS
'COMPTES : l''ecran des comptes et habilitations. EXPORT_* : un export de liste, le suffixe nommant la liste (ACTIONS, DECISIONS, ANNULATIONS, NUMEROS_MEMBRE, COMPTES, DELAIS). PRE_SAISIE : dossier de pre-saisie d''un membre ouvert a la saisie d''une demande (V237). IDENTITE_DEVERROUILLEE : identite reprise du dossier precedent modifiee avec motif (V237).';
