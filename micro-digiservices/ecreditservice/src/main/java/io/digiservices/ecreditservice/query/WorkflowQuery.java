package io.digiservices.ecreditservice.query;

public class WorkflowQuery {

    // ==================== AC APPROVAL ====================

    public static final String UPDATE_APPROUVER_AC = """
            UPDATE demandeindividuel
            SET validation_state = 'APPROVED',
                avis_agent_credit = :avis,
                cod_usuarios = :codUsuarios
            WHERE demandeindividuel_id = :demandeId
              AND validation_state IN ('SELECTION', 'CORRECTION')
              AND (agent_credit_affecte IS NULL OR agent_credit_affecte = CAST(:userId AS BIGINT))
            """;

    /**
     * Controle avant approbation AC / resoumission au DA (2026-09-23, dossier 1389) : montant,
     * nature et statut de la derniere analyse financiere (bilan). Un dossier >= 50 M hors
     * fonctionnaire / groupe ne peut pas partir chez le DA sans bilan SOUMISE / VALIDEE, sinon
     * le DA ne peut ni valider ni rejeter (bloc masque par le front).
     */
    public static final String SELECT_CONTROLE_BILAN_AC = """
            SELECT d.montant_demande AS "montantDemande",
                   d.nature_client AS "natureClient",
                   (SELECT a.statut FROM analyse_financiere a
                     WHERE a.demandeindividuel_id = d.demandeindividuel_id
                     ORDER BY a.analyse_id DESC LIMIT 1) AS "statutAnalyse"
            FROM demandeindividuel d
            WHERE d.demandeindividuel_id = :demandeId
            """;

    /**
     * Resoumission par l'agent apres correction demandee par le DR ou le DE : le dossier
     * repart dans la file du niveau COMPETENT POUR SON MONTANT CORRIGE (decision DSIG du
     * 2026-10-28, dossier 7963).
     *
     * <p>Le cas qui a motive la regle : un dossier de plus de 50 M monte legitimement au DE,
     * le DE demande de revoir le montant a la baisse, l'agent le ramene a 45 M — et le
     * dossier revenait chez le DE alors que le DR est desormais le validateur final a ce
     * montant. Il repart maintenant chez le DR.</p>
     *
     * <p>Deux garde-fous conserves : le dossier ne part JAMAIS en VALIDATED_FINAL sans
     * revalidation (il va dans une file, pas a l'arrivee), et il ne remonte jamais au-dessus
     * du niveau qui a demande la correction — un dossier renvoye par le DR ne peut pas
     * atterrir chez le DE. Les avis et signatures des niveaux precedents ne sont pas touches,
     * et les motifs de rejet restent visibles jusqu'a la revalidation.</p>
     *
     * <p>Files : APPROVED = le DA, VALIDATED_DA = le DR, VALIDATED_DR = le DE. Memes
     * plafonds que l'echelle de delegation : DA jusqu'a 25 M, DR jusqu'a 50 M, DE au-dela.</p>
     */
    public static final String UPDATE_RESOUMETTRE_CORRECTION = """
            UPDATE demandeindividuel
            SET validation_state = CASE
                                       WHEN COALESCE(montant_demande, 0) <= 25000000 THEN 'APPROVED'
                                       WHEN COALESCE(montant_demande, 0) <= 50000000 THEN 'VALIDATED_DA'
                                       WHEN validation_state = 'CORRECTION_DR' THEN 'VALIDATED_DA'
                                       ELSE 'VALIDATED_DR'
                                   END
            WHERE demandeindividuel_id = :demandeId
              AND validation_state IN ('CORRECTION_DR', 'CORRECTION_DE')
            """;

    /**
     * Demandes RENSEIGNEES mais NON APPROUVEES par l'agent : l'analyse financiere a ete
     * soumise (bilan/tresorerie/cautions saisis) mais la demande est restee en SELECTION
     * faute d'un clic sur "Approuver". A afficher en rappel sur le tableau de bord de l'agent.
     */
    public static final String SELECT_A_APPROUVER_AC = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.cod_usuarios AS "codUsuarios",
                   d.avis_agent_credit AS "avisAgentCredit",
                   af.statut AS "statutAnalyse",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            INNER JOIN analyse_financiere af ON af.demandeindividuel_id = d.demandeindividuel_id
            WHERE d.validation_state = 'SELECTION'
              AND d.statut_demande = 'EN_ATTENTE'
              AND af.statut IN ('BROUILLON', 'SOUMISE')
              AND (
                  (CAST(:agenceId AS BIGINT) IS NOT NULL AND CAST(:pointventeId AS BIGINT) IS NULL AND d.agence = CAST(:agenceId AS BIGINT)) OR
                  (CAST(:pointventeId AS BIGINT) IS NOT NULL AND d.pos = CAST(:pointventeId AS BIGINT)) OR
                  d.agent_credit_affecte = CAST(:userId AS BIGINT)
              )
              AND (d.agent_credit_affecte IS NULL OR d.agent_credit_affecte = CAST(:userId AS BIGINT))
            ORDER BY d.createdat DESC
            """;

    // ==================== DA LISTS ====================

    public static final String SELECT_A_VALIDER_DA = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.cod_usuarios AS "codUsuarios",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.validation_state = 'APPROVED'
              AND d.agence = :agenceId
            ORDER BY d.createdat DESC
            """;

    public static final String SELECT_EN_CORRECTION_DR_FOR_DA = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.motif_rejet_dr AS "motifRejetDr",
                   d.sections_a_revoir_dr AS "sectionsARevoirDr",
                   d.instructions_da AS "instructionsDa",
                   d.validated_by_dr AS "validatedByDr",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.validation_state = 'CORRECTION_DR'
              AND d.agence = :agenceId
            ORDER BY d.createdat DESC
            """;

    // ==================== DA ACTIONS ====================

    /*
     * Echelle de delegation de pouvoirs (decision 2026-08-11) — le circuit s'arrete
     * au niveau competent pour le montant demande :
     *   1 a 25 000 000            -> validation finale DA
     *   25 000 001 a 50 000 000   -> validation finale DR
     *   50 000 001 a 100 000 000  -> validation finale DE
     *   100 000 001 et plus       -> visa final DG (PENDING_DG apres le DE)
     * Chaque UPDATE_VALIDER_X fait un CASE sur montant_demande : etat final si le
     * montant est dans son plafond, sinon transmission au niveau suivant.
     */
    public static final String UPDATE_VALIDER_DA = """
            UPDATE demandeindividuel
            SET validation_state = CASE
                                       WHEN COALESCE(montant_demande, 0) <= 25000000 THEN 'VALIDATED_FINAL'
                                       ELSE 'VALIDATED_DA'
                                   END,
                avis_da = :avis,
                validated_by_da = :validatedBy,
                date_validation_da = CURRENT_TIMESTAMP,
                motif_rejet_da = NULL,
                sections_a_revoir_da = NULL,
                instructions_ac = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state IN ('APPROVED', 'CORRECTION_DR')
            """;

    public static final String UPDATE_REJETER_DA = """
            UPDATE demandeindividuel
            SET validation_state = 'CORRECTION',
                motif_rejet_da = :motifRejet,
                sections_a_revoir_da = :sectionsARevoir,
                instructions_ac = :instructions,
                validated_by_da = :validatedBy,
                date_validation_da = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'APPROVED'
            """;

    // ==================== AC LISTS ====================

    public static final String SELECT_EN_CORRECTION_AC = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.motif_rejet_da AS "motifRejetDa",
                   d.sections_a_revoir_da AS "sectionsARevoirDa",
                   d.instructions_ac AS "instructionsAc",
                   d.validated_by_da AS "validatedByDa",
                   d.motif_rejet_dg AS "motifRejetDg",
                   d.sections_a_revoir_de AS "sectionsARevoirDe",
                   d.instructions_de AS "instructionsDe",
                   d.confirmed_by_de AS "confirmedByDe",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.validation_state = 'CORRECTION'
              AND (
                  (CAST(:agenceId AS BIGINT) IS NOT NULL AND CAST(:pointventeId AS BIGINT) IS NULL AND d.agence = CAST(:agenceId AS BIGINT)) OR
                  (CAST(:pointventeId AS BIGINT) IS NOT NULL AND d.pos = CAST(:pointventeId AS BIGINT)) OR
                  d.agent_credit_affecte = CAST(:userId AS BIGINT)
              )
              AND (d.agent_credit_affecte IS NULL OR d.agent_credit_affecte = CAST(:userId AS BIGINT))
            ORDER BY d.createdat DESC
            """;

    // ==================== RENVOI DA -> AGENT (erreur de destination) ====================

    /** Le DA renvoie une demande "a valider" (APPROVED) vers l'agent createur. */
    public static final String UPDATE_RENVOYER_AGENT = """
            UPDATE demandeindividuel
            SET validation_state = 'RETOUR_AGENT',
                renvoi_agent_motif = :motif,
                renvoi_agent_by = :renvoyePar
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'APPROVED'
            """;

    /**
     * Demandes renvoyees a l'agent createur. En prod (2026-09-23) cod_usuarios porte le nom
     * complet sur ~20 % des dossiers et le username sur ~70 % (les 5 RETOUR_AGENT existants
     * etaient invisibles a leur agent) : on accepte les deux, plus l'agent affecte (V116).
     */
    public static final String SELECT_RENVOYEES_AC = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.cod_usuarios AS "codUsuarios",
                   d.renvoi_agent_motif AS "renvoiAgentMotif",
                   d.renvoi_agent_by AS "renvoiAgentBy",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.validation_state = 'RETOUR_AGENT'
              AND (d.cod_usuarios = :codUsuarios
                   OR d.cod_usuarios = :username
                   OR d.agent_credit_affecte = CAST(:userId AS BIGINT))
            ORDER BY d.createdat DESC
            """;

    /** L'agent corrige la destination et renvoie la demande au bon DA (-> APPROVED). */
    public static final String UPDATE_RESOUMETTRE_DA = """
            UPDATE demandeindividuel
            SET delegation = :delegation,
                agence = :agence,
                pos = :pos,
                validation_state = 'APPROVED',
                renvoi_agent_motif = NULL,
                renvoi_agent_by = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'RETOUR_AGENT'
            """;

    public static final String SELECT_EN_ATTENTE_DA = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.validation_state = 'APPROVED'
              AND (
                  (CAST(:agenceId AS BIGINT) IS NOT NULL AND CAST(:pointventeId AS BIGINT) IS NULL AND d.agence = CAST(:agenceId AS BIGINT)) OR
                  (CAST(:pointventeId AS BIGINT) IS NOT NULL AND d.pos = CAST(:pointventeId AS BIGINT)) OR
                  d.agent_credit_affecte = CAST(:userId AS BIGINT)
              )
              AND (d.agent_credit_affecte IS NULL OR d.agent_credit_affecte = CAST(:userId AS BIGINT))
            ORDER BY d.createdat DESC
            """;

    public static final String SELECT_SUIVI_VALIDATION_AC = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.avis_dr AS "avisDr",
                   d.validated_by_da AS "validatedByDa",
                   d.validated_by_dr AS "validatedByDr",
                   d.date_validation_da AS "dateValidationDa",
                   d.date_validation_dr AS "dateValidationDr",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.validation_state IN ('APPROVED', 'VALIDATED_DA', 'VALIDATED_DR', 'VALIDATED_FINAL')
              AND (
                  (CAST(:agenceId AS BIGINT) IS NOT NULL AND CAST(:pointventeId AS BIGINT) IS NULL AND d.agence = CAST(:agenceId AS BIGINT)) OR
                  (CAST(:pointventeId AS BIGINT) IS NOT NULL AND d.pos = CAST(:pointventeId AS BIGINT)) OR
                  d.agent_credit_affecte = CAST(:userId AS BIGINT)
              )
              AND (d.agent_credit_affecte IS NULL OR d.agent_credit_affecte = CAST(:userId AS BIGINT))
            ORDER BY d.createdat DESC
            """;

    public static final String SELECT_EN_CORRECTION_DR_FOR_AC = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.motif_rejet_dr AS "motifRejetDr",
                   d.sections_a_revoir_dr AS "sectionsARevoirDr",
                   d.instructions_da AS "instructionsDa",
                   d.validated_by_dr AS "validatedByDr",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.validation_state = 'CORRECTION_DR'
              AND (
                  (CAST(:agenceId AS BIGINT) IS NOT NULL AND CAST(:pointventeId AS BIGINT) IS NULL AND d.agence = CAST(:agenceId AS BIGINT)) OR
                  (CAST(:pointventeId AS BIGINT) IS NOT NULL AND d.pos = CAST(:pointventeId AS BIGINT)) OR
                  d.agent_credit_affecte = CAST(:userId AS BIGINT)
              )
              AND (d.agent_credit_affecte IS NULL OR d.agent_credit_affecte = CAST(:userId AS BIGINT))
            ORDER BY d.createdat DESC
            """;

    public static final String SELECT_EN_CORRECTION_DE_FOR_AC = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.motif_rejet_de AS "motifRejetDe",
                   d.sections_a_revoir_de AS "sectionsARevoirDe",
                   d.instructions_dr AS "instructionsDr",
                   d.validated_by_de AS "validatedByDe",
                   d.motif_rejet_dg AS "motifRejetDg",
                   d.validated_by_dg AS "validatedByDg",
                   d.date_rejet_dg AS "dateRejetDg",
                   d.instructions_de AS "instructionsDe",
                   d.confirmed_by_de AS "confirmedByDe",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.avis_dr AS "avisDr",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.validation_state = 'CORRECTION_DE'
              AND (
                  (CAST(:agenceId AS BIGINT) IS NOT NULL AND CAST(:pointventeId AS BIGINT) IS NULL AND d.agence = CAST(:agenceId AS BIGINT)) OR
                  (CAST(:pointventeId AS BIGINT) IS NOT NULL AND d.pos = CAST(:pointventeId AS BIGINT)) OR
                  d.agent_credit_affecte = CAST(:userId AS BIGINT)
              )
              AND (d.agent_credit_affecte IS NULL OR d.agent_credit_affecte = CAST(:userId AS BIGINT))
            ORDER BY d.createdat DESC
            """;

    // ==================== DR LISTS ====================

    public static final String SELECT_A_VALIDER_DR = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.validated_by_da AS "validatedByDa",
                   d.date_validation_da AS "dateValidationDa",
                   d.createdat AS "createdAt",
                   ag.libele AS "agenceLibele"
            FROM demandeindividuel d
            LEFT JOIN agence ag ON d.agence = ag.id
            WHERE d.validation_state = 'VALIDATED_DA'
              AND d.delegation = :delegationId
            ORDER BY d.createdat DESC
            """;

    public static final String SELECT_EN_CORRECTION_DE_FOR_DR = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.motif_rejet_de AS "motifRejetDe",
                   d.sections_a_revoir_de AS "sectionsARevoirDe",
                   d.instructions_dr AS "instructionsDr",
                   d.validated_by_de AS "validatedByDe",
                   d.motif_rejet_dg AS "motifRejetDg",
                   d.validated_by_dg AS "validatedByDg",
                   d.date_rejet_dg AS "dateRejetDg",
                   d.instructions_de AS "instructionsDe",
                   d.confirmed_by_de AS "confirmedByDe",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.createdat AS "createdAt",
                   ag.libele AS "agenceLibele"
            FROM demandeindividuel d
            LEFT JOIN agence ag ON d.agence = ag.id
            WHERE d.validation_state = 'CORRECTION_DE'
              AND d.delegation = :delegationId
            ORDER BY d.createdat DESC
            """;

    /**
     * Les dossiers que la direction regionale a rejetes et qui attendent la correction du DA
     * (CORRECTION_DR). Rejetes, ils sortaient de tous les ecrans du DR : il ne pouvait plus les
     * suivre (dossier 12719, 14/12/2026). Le plus ancien rejet d'abord : c'est lui qui attend.
     * La date vient du journal des etats (V149), la demande ne la porte pas.
     */
    public static final String SELECT_REJETS_DR_EN_ATTENTE = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.motif_rejet_dr AS "motifRejetDr",
                   d.sections_a_revoir_dr AS "sectionsARevoirDr",
                   d.instructions_da AS "instructionsDa",
                   d.validated_by_dr AS "validatedByDr",
                   d.createdat AS "createdAt",
                   ag.libele AS "agenceLibele",
                   pv.libele AS "pointventeLibele",
                   r.date_rejet AS "dateRejetDr",
                   (CURRENT_DATE - COALESCE(r.date_rejet, d.createdat)::date) AS "joursAttente"
            FROM demandeindividuel d
            LEFT JOIN agence ag ON d.agence = ag.id
            LEFT JOIN pointvente pv ON d.pos = pv.id
            LEFT JOIN LATERAL (
                SELECT MAX(h.date_evenement) AS date_rejet
                  FROM demande_etat_historique h
                 WHERE h.demandeindividuel_id = d.demandeindividuel_id
                   AND h.nouvel_etat = 'CORRECTION_DR'
            ) r ON TRUE
            WHERE d.validation_state = 'CORRECTION_DR'
              AND d.delegation = :delegationId
            ORDER BY r.date_rejet ASC NULLS FIRST, d.demandeindividuel_id
            """;

    // ==================== DR ACTIONS ====================

    // Echelle de delegation : <= 50M le DR est le validateur final, au-dela transmission au DE.
    public static final String UPDATE_VALIDER_DR = """
            UPDATE demandeindividuel
            SET validation_state = CASE
                                       WHEN COALESCE(montant_demande, 0) <= 50000000 THEN 'VALIDATED_FINAL'
                                       ELSE 'VALIDATED_DR'
                                   END,
                avis_dr = :avis,
                validated_by_dr = :validatedBy,
                date_validation_dr = CURRENT_TIMESTAMP,
                motif_rejet_dr = NULL,
                sections_a_revoir_dr = NULL,
                instructions_da = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'VALIDATED_DA'
            """;

    public static final String UPDATE_REJETER_DR = """
            UPDATE demandeindividuel
            SET validation_state = 'CORRECTION_DR',
                motif_rejet_dr = :motifRejet,
                sections_a_revoir_dr = :sectionsARevoir,
                instructions_da = :instructions,
                validated_by_dr = :validatedBy,
                date_validation_dr = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'VALIDATED_DA'
            """;

    // ==================== DE LISTS ====================

    public static final String SELECT_A_VALIDER_DE = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.avis_dr AS "avisDr",
                   d.validated_by_da AS "validatedByDa",
                   d.validated_by_dr AS "validatedByDr",
                   d.date_validation_da AS "dateValidationDa",
                   d.date_validation_dr AS "dateValidationDr",
                   d.motif_rejet_dg AS "motifRejetDg",
                   d.instructions_de AS "instructionsDe",
                   d.confirmed_by_de AS "confirmedByDe",
                   d.createdat AS "createdAt",
                   del.libele AS "delegationLibele",
                   ag.libele AS "agenceLibele"
            FROM demandeindividuel d
            LEFT JOIN delegation del ON d.delegation = del.id
            LEFT JOIN agence ag ON d.agence = ag.id
            WHERE d.validation_state = 'VALIDATED_DR'
            ORDER BY d.createdat DESC
            """;

    public static final String SELECT_VALIDES_DE = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.avis_dr AS "avisDr",
                   d.avis_de AS "avisDe",
                   d.validated_by_da AS "validatedByDa",
                   d.validated_by_dr AS "validatedByDr",
                   d.validated_by_de AS "validatedByDe",
                   d.date_validation_da AS "dateValidationDa",
                   d.date_validation_dr AS "dateValidationDr",
                   d.date_validation_de AS "dateValidationDe",
                   d.validated_by_dg AS "validatedByDg",
                   d.date_validation_dg AS "dateValidationDg",
                   d.createdat AS "createdAt",
                   del.libele AS "delegationLibele",
                   ag.libele AS "agenceLibele",
                   pv.libele AS "pointventeLibele"
            FROM demandeindividuel d
            LEFT JOIN delegation del ON d.delegation = del.id
            LEFT JOIN agence ag ON d.agence = ag.id
            LEFT JOIN pointvente pv ON d.pos = pv.id
            WHERE d.validation_state = 'VALIDATED_FINAL'
            ORDER BY COALESCE(d.date_validation_dg, d.date_validation_de, d.date_validation_dr, d.date_validation_da) DESC NULLS LAST,
                     d.createdat DESC
            """;

    // ==================== DE ACTIONS ====================

    // Echelle de delegation : <= 100M le DE est le validateur final, au-dela (100 000 001 et plus)
    // le dossier part au DG (PENDING_DG) pour visa final.
    public static final String UPDATE_VALIDER_DE = """
            UPDATE demandeindividuel
            SET validation_state = CASE
                                       WHEN COALESCE(montant_demande, 0) > 100000000 THEN 'PENDING_DG'
                                       ELSE 'VALIDATED_FINAL'
                                   END,
                avis_de = :avis,
                validated_by_de = :validatedBy,
                date_validation_de = CURRENT_TIMESTAMP,
                motif_rejet_de = NULL,
                sections_a_revoir_de = NULL,
                instructions_dr = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'VALIDATED_DR'
            """;

    public static final String UPDATE_REJETER_DE = """
            UPDATE demandeindividuel
            SET validation_state = 'CORRECTION_DE',
                motif_rejet_de = :motifRejet,
                sections_a_revoir_de = :sectionsARevoir,
                instructions_dr = :instructions,
                validated_by_de = :validatedBy,
                date_validation_de = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'VALIDATED_DR'
            """;

    // ==================== DE - SUIVI GLOBAL ====================

    public static final String SELECT_SUIVI_GLOBAL_DE = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.cod_usuarios AS "codUsuarios",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.avis_dr AS "avisDr",
                   d.validated_by_da AS "validatedByDa",
                   d.validated_by_dr AS "validatedByDr",
                   d.date_validation_da AS "dateValidationDa",
                   d.date_validation_dr AS "dateValidationDr",
                   d.createdat AS "createdAt",
                   del.libele AS "delegationLibele",
                   ag.libele AS "agenceLibele",
                   pv.libele AS "pointventeLibele",
                   CASE
                       WHEN d.validation_state IN ('NOUVEAU', 'SELECTION') THEN
                           (CURRENT_DATE - DATE(d.createdat))
                       WHEN d.validation_state IN ('APPROVED', 'CORRECTION') THEN
                           (CURRENT_DATE - DATE(COALESCE(d.date_validation_da, d.createdat)))
                       WHEN d.validation_state IN ('VALIDATED_DA', 'CORRECTION_DR') THEN
                           (CURRENT_DATE - DATE(COALESCE(d.date_validation_da, d.createdat)))
                       WHEN d.validation_state IN ('VALIDATED_DR', 'CORRECTION_DE') THEN
                           (CURRENT_DATE - DATE(COALESCE(d.date_validation_dr, d.createdat)))
                       ELSE (CURRENT_DATE - DATE(d.createdat))
                   END AS "joursAttente"
            FROM demandeindividuel d
            LEFT JOIN delegation del ON d.delegation = del.id
            LEFT JOIN agence ag ON d.agence = ag.id
            LEFT JOIN pointvente pv ON d.pos = pv.id
            WHERE d.statut_demande = 'EN_ATTENTE'
              AND d.validation_state IN (
                  'NOUVEAU', 'SELECTION', 'APPROVED',
                  'CORRECTION', 'CORRECTION_DR', 'CORRECTION_DE',
                  'VALIDATED_DA', 'VALIDATED_DR'
              )
            ORDER BY d.createdat DESC
            """;

    // ==================== DA / DR - SUIVI DES CREDITS DE MON RESEAU ====================

    /**
     * Suivi reseau (DA = son agence, DR = sa delegation) : tous les dossiers en cours du
     * circuit + ceux en attente de visa DG, rejetes DG et definitivement valides DE/DG
     * (VALIDATED_FINAL, limites aux 12 derniers mois). Un seul des deux parametres est
     * renseigne — agenceId pour un DA, delegationId pour un DR — le perimetre etant impose
     * cote serveur depuis le compte de l'appelant.
     */
    public static final String SELECT_SUIVI_GLOBAL_RESEAU = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.cod_usuarios AS "codUsuarios",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.avis_dr AS "avisDr",
                   d.avis_de AS "avisDe",
                   d.avis_dg AS "avisDg",
                   d.validated_by_da AS "validatedByDa",
                   d.validated_by_dr AS "validatedByDr",
                   d.validated_by_de AS "validatedByDe",
                   d.validated_by_dg AS "validatedByDg",
                   d.date_validation_da AS "dateValidationDa",
                   d.date_validation_dr AS "dateValidationDr",
                   d.date_validation_de AS "dateValidationDe",
                   d.date_validation_dg AS "dateValidationDg",
                   d.createdat AS "createdAt",
                   del.libele AS "delegationLibele",
                   ag.libele AS "agenceLibele",
                   pv.libele AS "pointventeLibele",
                   CASE
                       WHEN d.validation_state = 'VALIDATED_FINAL' THEN 0
                       WHEN d.validation_state IN ('NOUVEAU', 'SELECTION', 'RETOUR_AGENT') THEN
                           (CURRENT_DATE - DATE(d.createdat))
                       WHEN d.validation_state IN ('APPROVED', 'CORRECTION') THEN
                           (CURRENT_DATE - DATE(COALESCE(d.date_validation_da, d.createdat)))
                       WHEN d.validation_state IN ('VALIDATED_DA', 'CORRECTION_DR') THEN
                           (CURRENT_DATE - DATE(COALESCE(d.date_validation_da, d.createdat)))
                       WHEN d.validation_state IN ('VALIDATED_DR', 'CORRECTION_DE') THEN
                           (CURRENT_DATE - DATE(COALESCE(d.date_validation_dr, d.createdat)))
                       WHEN d.validation_state IN ('PENDING_DG', 'REJETE_DG') THEN
                           (CURRENT_DATE - DATE(COALESCE(d.date_validation_de, d.createdat)))
                       ELSE (CURRENT_DATE - DATE(d.createdat))
                   END AS "joursAttente"
            FROM demandeindividuel d
            LEFT JOIN delegation del ON d.delegation = del.id
            LEFT JOIN agence ag ON d.agence = ag.id
            LEFT JOIN pointvente pv ON d.pos = pv.id
            WHERE ((CAST(:agenceId AS BIGINT) IS NOT NULL AND d.agence = CAST(:agenceId AS BIGINT))
                OR (CAST(:agenceId AS BIGINT) IS NULL AND CAST(:delegationId AS BIGINT) IS NOT NULL
                    AND d.delegation = CAST(:delegationId AS BIGINT)))
              AND (
                    (d.statut_demande = 'EN_ATTENTE' AND d.validation_state IN (
                        'NOUVEAU', 'SELECTION', 'APPROVED',
                        'CORRECTION', 'CORRECTION_DR', 'CORRECTION_DE', 'RETOUR_AGENT',
                        'VALIDATED_DA', 'VALIDATED_DR', 'PENDING_DG', 'REJETE_DG'
                    ))
                 OR (d.validation_state = 'VALIDATED_FINAL'
                     AND COALESCE(d.date_validation_dg, d.date_validation_de, d.createdat)
                         >= CURRENT_DATE - INTERVAL '12 months')
              )
            ORDER BY d.createdat DESC
            """;

    // ==================== DI - INSPECTION (credits valides par le DR) ====================

    /**
     * Inspection : tous les credits (gros ou petit) valides par un DR, sur TOUT le reseau
     * (aucun filtre de perimetre). Critere = date_validation_dr renseignee, donc quel que soit
     * l'etat courant du dossier apres le DR (VALIDATED_DR, PENDING_DG, VALIDATED_FINAL, etc.).
     * Trie par montant decroissant pour faire ressortir les gros credits en tete.
     */
    public static final String SELECT_INSPECTION_CREDITS_DR = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.cod_usuarios AS "codUsuarios",
                   d.avis_da AS "avisDa",
                   d.avis_dr AS "avisDr",
                   d.avis_de AS "avisDe",
                   d.avis_dg AS "avisDg",
                   d.validated_by_da AS "validatedByDa",
                   d.validated_by_dr AS "validatedByDr",
                   d.validated_by_de AS "validatedByDe",
                   d.date_validation_da AS "dateValidationDa",
                   d.date_validation_dr AS "dateValidationDr",
                   d.date_validation_de AS "dateValidationDe",
                   d.date_validation_dg AS "dateValidationDg",
                   d.createdat AS "createdAt",
                   del.libele AS "delegationLibele",
                   ag.libele AS "agenceLibele",
                   pv.libele AS "pointventeLibele"
            FROM demandeindividuel d
            LEFT JOIN delegation del ON d.delegation = del.id
            LEFT JOIN agence ag ON d.agence = ag.id
            LEFT JOIN pointvente pv ON d.pos = pv.id
            WHERE d.date_validation_dr IS NOT NULL
               OR (d.validation_state = 'VALIDATED_FINAL' AND d.date_validation_da IS NOT NULL)
            ORDER BY d.montant_demande DESC, COALESCE(d.date_validation_dr, d.date_validation_da) DESC
            """;

    // ==================== DA - DEMANDES AFFECTEES ====================

    public static final String SELECT_DEMANDES_AFFECTEES_DA = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.cod_usuarios AS "codUsuarios",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.validation_state IN ('SELECTION', 'APPROVED')
              AND d.statut_demande = 'EN_ATTENTE'
              AND d.agence = :agenceId
            ORDER BY d.createdat DESC
            """;

    public static final String UPDATE_ANNULER_AFFECTATION = """
            UPDATE demandeindividuel
            SET validation_state = 'NOUVEAU',
                cod_usuarios = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'SELECTION'
              AND statut_demande = 'EN_ATTENTE'
            """;

    // ==================== DG (Directeur General) ====================

    /** Credits en attente de visa DG : valides par le DE avec montant >= 100M (etat PENDING_DG). National. */
    public static final String SELECT_A_VALIDER_DG = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.avis_da AS "avisDa",
                   d.avis_dr AS "avisDr",
                   d.avis_de AS "avisDe",
                   d.validated_by_de AS "validatedByDe",
                   d.date_validation_de AS "dateValidationDe",
                   d.createdat AS "createdAt",
                   del.libele AS "delegationLibele",
                   ag.libele AS "agenceLibele"
            FROM demandeindividuel d
            LEFT JOIN delegation del ON d.delegation = del.id
            LEFT JOIN agence ag ON d.agence = ag.id
            WHERE d.validation_state = 'PENDING_DG'
            ORDER BY d.montant_demande DESC, d.createdat DESC
            """;

    /** Rejets DG en attente de confirmation par le DE. National. */
    public static final String SELECT_REJETS_DG_A_CONFIRMER = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.avis_de AS "avisDe",
                   d.motif_rejet_dg AS "motifRejetDg",
                   d.validated_by_dg AS "validatedByDg",
                   d.date_rejet_dg AS "dateRejetDg",
                   d.createdat AS "createdAt",
                   del.libele AS "delegationLibele",
                   ag.libele AS "agenceLibele"
            FROM demandeindividuel d
            LEFT JOIN delegation del ON d.delegation = del.id
            LEFT JOIN agence ag ON d.agence = ag.id
            WHERE d.validation_state = 'REJETE_DG'
            ORDER BY d.date_rejet_dg DESC NULLS LAST, d.createdat DESC
            """;

    /** Credits vises favorablement par le DG (historique). */
    public static final String SELECT_VALIDES_DG = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.avis_de AS "avisDe",
                   d.avis_dg AS "avisDg",
                   d.validated_by_dg AS "validatedByDg",
                   d.date_validation_dg AS "dateValidationDg",
                   d.createdat AS "createdAt",
                   del.libele AS "delegationLibele",
                   ag.libele AS "agenceLibele"
            FROM demandeindividuel d
            LEFT JOIN delegation del ON d.delegation = del.id
            LEFT JOIN agence ag ON d.agence = ag.id
            WHERE d.validation_state = 'VALIDATED_FINAL'
              AND d.date_validation_dg IS NOT NULL
            ORDER BY d.date_validation_dg DESC NULLS LAST, d.createdat DESC
            """;

    public static final String UPDATE_VALIDER_DG = """
            UPDATE demandeindividuel
            SET validation_state = 'VALIDATED_FINAL',
                avis_dg = :avis,
                validated_by_dg = :validatedBy,
                date_validation_dg = CURRENT_TIMESTAMP,
                motif_rejet_dg = NULL,
                date_rejet_dg = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'PENDING_DG'
            """;

    /** Rejet DG : remarques simples (motif libre, pas de sections). */
    public static final String UPDATE_REJETER_DG = """
            UPDATE demandeindividuel
            SET validation_state = 'REJETE_DG',
                motif_rejet_dg = :motifRejet,
                validated_by_dg = :validatedBy,
                date_rejet_dg = CURRENT_TIMESTAMP,
                date_validation_dg = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'PENDING_DG'
            """;

    /**
     * Le DE confirme le rejet DG -> la demande repart chez l'agent en CORRECTION_DE (decision
     * du 2026-09-23) : apres correction, la resoumission (UPDATE_RESOUMETTRE_CORRECTION) la
     * repositionne directement dans la file du DE (VALIDATED_DR), qui la renvoie au DG. Le DA et
     * le DR voient le dossier (listes de suivi) mais n'ont aucune action dessus. Avant cette
     * date l'etat etait CORRECTION : le dossier refaisait tout le circuit DA -> DR -> DE -> DG.
     * Le motif DG (motif_rejet_dg) reste visible jusqu'a la validation DG ; motif_rejet_de reste
     * NULL, ce qui distingue ce cas d'un rejet DE classique.
     */
    public static final String UPDATE_CONFIRMER_REJET_DG = """
            UPDATE demandeindividuel
            SET validation_state = 'CORRECTION_DE',
                motif_rejet_de = NULL,
                instructions_de = :instructions,
                sections_a_revoir_de = :sectionsARevoir,
                confirmed_by_de = :confirmedBy,
                date_confirmation_rejet_de = CURRENT_TIMESTAMP
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'REJETE_DG'
            """;

    // ==================== ACCUEIL (reception des demandes) ====================

    /**
     * Marque une demande fraichement creee comme receptionnee par l'agent d'accueil :
     * traceur de saisie uniquement. L'accueil n'affecte pas ; la demande part en
     * file EN_ATTENTE_DA et c'est le DA qui choisit l'agent de credit.
     */
    public static final String UPDATE_MARQUER_RECEPTION = """
            UPDATE demandeindividuel
            SET validation_state = 'EN_ATTENTE_DA',
                saisie_par = :userId,
                saisie_par_role = 'AGENT_ACCUEIL',
                cod_usuarios = :codUsuarios
            WHERE demandeindividuel_id = :demandeId
              AND validation_state IN ('NOUVEAU', 'EN_ATTENTE_DA')
            """;

    /**
     * Suivi des affectations pour le DA : toutes les demandes de son agence encore en
     * phase d'instruction (proprietaire = agent_credit_affecte), pour REORIENTATION
     * si l'agent n'est plus disponible. Inclut les EN_ATTENTE_DA legacy.
     */
    public static final String SELECT_A_AFFECTER_DA = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.cod_usuarios AS "codUsuarios",
                   d.saisie_par AS "saisiePar",
                   d.saisie_par_role AS "saisieParRole",
                   d.agent_credit_affecte AS "agentCreditAffecte",
                   TRIM(COALESCE(u.first_name, '') || ' ' || COALESCE(u.last_name, '')) AS "agentAffecteNom",
                   d.affecte_par_da AS "affecteParDa",
                   d.date_affectation_ac AS "dateAffectationAc",
                   d.createdat AS "createdAt",
                   pv.libele AS "pointventeLibele"
            FROM demandeindividuel d
            LEFT JOIN users u ON u.user_id = d.agent_credit_affecte
            LEFT JOIN pointvente pv ON d.pos = pv.id
            WHERE d.validation_state IN ('EN_ATTENTE_DA', 'AFFECTEE', 'SELECTION', 'CORRECTION', 'CORRECTION_ACCUEIL', 'CORRECTION_DR', 'CORRECTION_DE')
              AND d.agence = :agenceId
            ORDER BY CASE d.validation_state WHEN 'EN_ATTENTE_DA' THEN 0 WHEN 'AFFECTEE' THEN 1 ELSE 2 END, d.createdat DESC
            """;

    /**
     * Le DA reoriente la demande vers un autre agent de credit (agent indisponible).
     * L'etat d'instruction est conserve ; seule une demande non encore affectee passe en AFFECTEE.
     */
    public static final String UPDATE_AFFECTER_AC = """
            UPDATE demandeindividuel
            SET validation_state = CASE WHEN validation_state = 'EN_ATTENTE_DA' THEN 'AFFECTEE' ELSE validation_state END,
                agent_credit_affecte = :agentUserId,
                affecte_par_da = :affectePar,
                date_affectation_ac = CURRENT_TIMESTAMP,
                motif_annulation_da = NULL,
                date_annulation_da = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state IN ('EN_ATTENTE_DA', 'AFFECTEE', 'SELECTION', 'CORRECTION', 'CORRECTION_DR', 'CORRECTION_DE')
            """;

    /**
     * Reattribution par le DA (rotation, absence, depart) : le dossier change d'agent sans changer
     * d'etape. En correction accueil, c'est la saisie elle-meme qui passe au nouvel agent, sinon
     * personne ne pourrait la corriger (la liste impose saisie_par = utilisateur).
     */
    public static final String UPDATE_REATTRIBUER = """
            UPDATE demandeindividuel
            SET agent_credit_affecte = :agentUserId,
                affecte_par_da = :affectePar,
                date_affectation_ac = CURRENT_TIMESTAMP,
                saisie_par = CASE WHEN validation_state = 'CORRECTION_ACCUEIL' THEN :agentUserId ELSE saisie_par END,
                saisie_par_role = CASE WHEN validation_state = 'CORRECTION_ACCUEIL' THEN 'AGENT_CREDIT' ELSE saisie_par_role END,
                cod_usuarios = CASE WHEN validation_state = 'CORRECTION_ACCUEIL' THEN :nomAgent ELSE cod_usuarios END
            WHERE demandeindividuel_id = :demandeId
              AND COALESCE(statut_demande, '') NOT IN ('REJET', 'REJECTED', 'ANNULE')
              AND validation_state IN ('AFFECTEE', 'SELECTION', 'CORRECTION', 'CORRECTION_DR', 'CORRECTION_DE',
                                       'RETOUR_AGENT', 'CORRECTION_ACCUEIL')
            """;

    public static final String SELECT_INFOS_REATTRIBUTION = """
            SELECT d.agence, d.pos, d.validation_state, d.agent_credit_affecte, d.saisie_par,
                   u.pointvente_id AS agent_pointvente_id,
                   TRIM(COALESCE(u.first_name, '') || ' ' || COALESCE(u.last_name, '')) AS agent_nom
            FROM demandeindividuel d
            LEFT JOIN users u ON u.user_id = :agentUserId
            WHERE d.demandeindividuel_id = :demandeId
            """;

    public static final String INSERT_HISTORIQUE_REATTRIBUTION = """
            INSERT INTO demande_etat_historique (demandeindividuel_id, evenement, ancien_etat, nouvel_etat,
                                                 ancien_statut, nouveau_statut, ancien_agent, nouvel_agent, acteur, motif)
            SELECT demandeindividuel_id, 'REATTRIBUTION', validation_state, validation_state, statut_demande, statut_demande,
                   :ancienAgent, :agentUserId, :acteur, :motif
            FROM demandeindividuel WHERE demandeindividuel_id = :demandeId
            """;

    /**
     * Le DA annule une demande saisie par l'accueil : retour en correction avec motif.
     * L'agent affecte est conserve : apres correction et rediligence, le dossier lui revient.
     */
    public static final String UPDATE_ANNULER_ACCUEIL = """
            UPDATE demandeindividuel
            SET validation_state = 'CORRECTION_ACCUEIL',
                motif_annulation_da = :motif,
                date_annulation_da = CURRENT_TIMESTAMP,
                saisie_par = COALESCE(saisie_par, agent_credit_affecte),
                saisie_par_role = CASE WHEN saisie_par IS NULL AND agent_credit_affecte IS NOT NULL
                                       THEN 'AGENT_CREDIT' ELSE saisie_par_role END
            WHERE demandeindividuel_id = :demandeId
              AND validation_state IN ('EN_ATTENTE_DA', 'AFFECTEE')
            """;

    /** Suivi de l'agent d'accueil : ses saisies encore dans le circuit de reception. */
    public static final String SELECT_MES_RECEPTIONS = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.motif_annulation_da AS "motifAnnulationDa",
                   d.date_annulation_da AS "dateAnnulationDa",
                   TRIM(COALESCE(u.first_name, '') || ' ' || COALESCE(u.last_name, '')) AS "agentAffecteNom",
                   d.date_affectation_ac AS "dateAffectationAc",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            LEFT JOIN users u ON u.user_id = d.agent_credit_affecte
            WHERE d.saisie_par = :userId
              AND d.validation_state IN ('EN_ATTENTE_DA', 'CORRECTION_ACCUEIL', 'AFFECTEE')
            ORDER BY CASE d.validation_state WHEN 'CORRECTION_ACCUEIL' THEN 0 ELSE 1 END, d.createdat DESC
            """;

    /** L'accueil rediligente une demande corrigee : retour vers l'agent de credit affecte. */
    public static final String UPDATE_REDILIGENTER_ACCUEIL = """
            UPDATE demandeindividuel
            SET validation_state = CASE WHEN agent_credit_affecte IS NOT NULL THEN 'AFFECTEE' ELSE 'EN_ATTENTE_DA' END,
                motif_annulation_da = NULL,
                date_annulation_da = NULL
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'CORRECTION_ACCUEIL'
              AND saisie_par = :userId
            """;

    /** Demandes affectees a l'agent de credit connecte (a prendre en charge). */
    public static final String SELECT_MES_AFFECTATIONS_AC = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.cod_usuarios AS "codUsuarios",
                   d.affecte_par_da AS "affecteParDa",
                   d.date_affectation_ac AS "dateAffectationAc",
                   d.createdat AS "createdAt"
            FROM demandeindividuel d
            WHERE d.agent_credit_affecte = :userId
              AND d.validation_state = 'AFFECTEE'
            ORDER BY d.date_affectation_ac DESC NULLS LAST
            """;

    /** L'AC prend en charge une demande affectee -> SELECTION (circuit existant). */
    public static final String UPDATE_PRENDRE_EN_CHARGE_AC = """
            UPDATE demandeindividuel
            SET validation_state = 'SELECTION'
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'AFFECTEE'
              AND agent_credit_affecte = :userId
            """;

    // ==================== DA - GESTION DES FONCTIONS D'AGENCE ====================

    /** Agents (credit + accueil) de l'agence avec l'etat de leurs fonctions. */
    public static final String SELECT_AGENTS_AGENCE = """
            SELECT u.user_id AS "userId",
                   u.first_name AS "firstName",
                   u.last_name AS "lastName",
                   u.email,
                   u.username,
                   r.name AS "role",
                   u.pointvente_id AS "pointventeId",
                   pv.libele AS "pointventeLibele",
                   COALESCE(BOOL_OR(af.fonction = 'ACCUEIL' AND af.actif), FALSE) AS "fonctionAccueil",
                   COALESCE(BOOL_OR(af.fonction = 'CREDIT' AND af.actif), FALSE) AS "fonctionCredit",
                   COALESCE(BOOL_OR(af.fonction = 'CONTENTIEUX' AND af.actif), FALSE) AS "fonctionContentieux",
                   (COALESCE(u.enabled, TRUE) AND COALESCE(u.account_non_locked, TRUE)) AS "compteActif"
            FROM users u
            JOIN user_roles ur ON ur.user_id = u.user_id
            JOIN roles r ON r.role_id = ur.role_id
            LEFT JOIN pointvente pv ON u.pointvente_id = pv.id
            LEFT JOIN agent_fonctions af ON af.user_id = u.user_id
            WHERE r.name IN ('AGENT_CREDIT', 'AGENT_ACCUEIL')
              AND u.agence_id = :agenceId
            GROUP BY u.user_id, u.first_name, u.last_name, u.email, u.username, r.name, u.pointvente_id, pv.libele, u.enabled, u.account_non_locked
            ORDER BY u.last_name, u.first_name
            """;

    /** Compte utilisable (ni desactive ni verrouille) : un compte bloque ne peut pas recevoir d'affectation (2026-09-24). */
    public static final String SELECT_COMPTE_ACTIF = """
            SELECT (COALESCE(u.enabled, TRUE) AND COALESCE(u.account_non_locked, TRUE))
            FROM users u WHERE u.user_id = :userId
            """;

    /** Active/desactive une fonction pour un agent (upsert, horodate et nominatif). */
    public static final String UPSERT_AGENT_FONCTION = """
            INSERT INTO agent_fonctions (user_id, fonction, actif, affecte_par, date_affectation, date_desaffectation)
            VALUES (:userId, :fonction, :actif, :affectePar, CURRENT_TIMESTAMP, CASE WHEN :actif THEN NULL ELSE CURRENT_TIMESTAMP END)
            ON CONFLICT (user_id, fonction) DO UPDATE
            SET actif = :actif,
                affecte_par = :affectePar,
                date_affectation = CASE WHEN :actif THEN CURRENT_TIMESTAMP ELSE agent_fonctions.date_affectation END,
                date_desaffectation = CASE WHEN :actif THEN NULL ELSE CURRENT_TIMESTAMP END
            """;

    /** Agence de rattachement d'un utilisateur (controle de perimetre du DA). */
    public static final String SELECT_AGENCE_OF_USER = """
            SELECT u.agence_id FROM users u WHERE u.user_id = :userId
            """;

    /** Fonctions actives de l'utilisateur connecte (pilote l'affichage du menu). */
    public static final String SELECT_MES_FONCTIONS = """
            SELECT af.fonction FROM agent_fonctions af
            WHERE af.user_id = :userId AND af.actif
            """;

    /** Roles de connexion d'un utilisateur (controle d'eligibilite a l'affectation). */
    public static final String SELECT_ROLES_OF_USER = """
            SELECT r.name FROM user_roles ur
            JOIN roles r ON r.role_id = ur.role_id
            WHERE ur.user_id = :userId
            """;

    // ==================== ANNULATION DU DOSSIER (V163, puis V216 DSIG 2026-11-19) ====================
    /*
     * V163 : l'agent demande, son DA tranche. V216 : annulation possible a TOUTE etape, par TOUT
     * role du circuit, selon une regle unique portee par dossier/AnnulationDossier.java — celui
     * qui tient le dossier a son etape l'annule directement, les autres demandent et le tenant
     * tranche. Les requetes ne portent plus la regle de role : elles gardent l'etat (statut vivant,
     * etape lue juste avant, demande en attente) et ecrivent la trace. Le dossier se fige entre la
     * demande et la decision : aucune transition du circuit ne reconnait 'ANNULATION_DEMANDEE'.
     */

    /** Ce que la regle a besoin de savoir du dossier, en une lecture. */
    public static final String SELECT_DOSSIER_POUR_ANNULATION = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.agence, d.delegation, d.pos,
                   d.agent_credit_affecte AS "agentCreditAffecte",
                   d.cod_usuarios AS "codUsuarios",
                   d.saisie_par AS "saisiePar",
                   d.numero_membre AS "numeroMembre",
                   d.nom, d.prenom, d.montant_demande AS "montantDemande",
                   d.etat_avant_annulation AS "etatAvantAnnulation",
                   d.annulation_dossier_demandee_par AS "annulationDemandeePar",
                   d.annulation_dossier_demandee_par_id AS "annulationDemandeeParId",
                   d.date_decision_annulation_dossier AS "dateDecisionAnnulation",
                   COALESCE(d.date_validation_dg, d.date_validation_de, d.date_validation_dr, d.date_validation_da)
                       AS "dateValidationFinale"
            FROM demandeindividuel d
            WHERE d.demandeindividuel_id = :demandeId
            """;

    /**
     * Le tenant de l'etape annule sur-le-champ (ou la DSIG). L'etape atteinte est gardee, comme
     * pour un rejet, pour que l'audit sache ou le dossier s'est arrete. La garde sur l'etape lue
     * juste avant protege d'un dossier qui aurait bouge entre la lecture et l'ecriture.
     */
    public static final String UPDATE_ANNULER_DIRECTEMENT = """
            UPDATE demandeindividuel
            SET statut_demande = 'ANNULE',
                etat_avant_annulation = validation_state,
                annulation_dossier_mode = 'DIRECTE',
                annulation_dossier_role = :role,
                annulation_dossier_motif_code = :motifCode,
                annulation_dossier_motif = :motif,
                annulation_dossier_demandee_par = :par,
                annulation_dossier_demandee_par_id = :parId,
                date_demande_annulation_dossier = CURRENT_TIMESTAMP,
                annulation_dossier_decidee_par = :par,
                date_decision_annulation_dossier = CURRENT_TIMESTAMP,
                annulation_dossier_motif_refus = NULL
            WHERE demandeindividuel_id = :demandeId
              AND statut_demande = 'EN_ATTENTE'
              AND COALESCE(validation_state, 'NOUVEAU') = :etape
            """;

    /** Un autre acteur du dossier demande : le dossier se fige, le tenant de l'etape memorisee tranchera. */
    public static final String UPDATE_DEMANDER_ANNULATION = """
            UPDATE demandeindividuel
            SET etat_avant_annulation = COALESCE(validation_state, 'NOUVEAU'),
                validation_state = 'ANNULATION_DEMANDEE',
                annulation_dossier_mode = 'DEMANDEE',
                annulation_dossier_role = NULL,
                annulation_dossier_motif_code = :motifCode,
                annulation_dossier_motif = :motif,
                annulation_dossier_demandee_par = :par,
                annulation_dossier_demandee_par_id = :parId,
                date_demande_annulation_dossier = CURRENT_TIMESTAMP,
                annulation_dossier_decidee_par = NULL,
                date_decision_annulation_dossier = NULL,
                annulation_dossier_motif_refus = NULL
            WHERE demandeindividuel_id = :demandeId
              AND statut_demande = 'EN_ATTENTE'
              AND COALESCE(validation_state, 'NOUVEAU') = :etape
            """;

    /**
     * Le tenant valide : le dossier sort du circuit. Le statut porte la cloture (c'est lui que
     * lisent la liste des dossiers et l'anti-doublon), l'etape revient a celle atteinte avant la
     * demande. Le perimetre du decideur est controle par la regle, pas par la requete.
     */
    public static final String UPDATE_VALIDER_ANNULATION = """
            UPDATE demandeindividuel
            SET statut_demande = 'ANNULE',
                validation_state = COALESCE(etat_avant_annulation, validation_state),
                annulation_dossier_role = :role,
                annulation_dossier_decidee_par = :decideePar,
                date_decision_annulation_dossier = CURRENT_TIMESTAMP
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'ANNULATION_DEMANDEE'
            """;

    /** Le tenant refuse : le dossier reprend sa course exactement la ou il etait. */
    public static final String UPDATE_REFUSER_ANNULATION = """
            UPDATE demandeindividuel
            SET validation_state = COALESCE(etat_avant_annulation, 'SELECTION'),
                etat_avant_annulation = NULL,
                annulation_dossier_role = :role,
                annulation_dossier_motif_refus = :motifRefus,
                annulation_dossier_decidee_par = :decideePar,
                date_decision_annulation_dossier = CURRENT_TIMESTAMP
            WHERE demandeindividuel_id = :demandeId
              AND validation_state = 'ANNULATION_DEMANDEE'
            """;

    /**
     * Reouverture par le tenant (arbitrage 4) : dans les trente jours de la decision, avec motif.
     * Le dossier revient vivant a l'etape ou il s'etait arrete ; la trace de l'annulation reste.
     */
    public static final String UPDATE_REOUVRIR_DOSSIER = """
            UPDATE demandeindividuel
            SET statut_demande = 'EN_ATTENTE',
                date_reouverture_dossier = CURRENT_TIMESTAMP,
                reouverture_dossier_par = :par,
                reouverture_dossier_motif = :motif
            WHERE demandeindividuel_id = :demandeId
              AND statut_demande = 'ANNULE'
              AND date_decision_annulation_dossier >= CURRENT_TIMESTAMP - make_interval(days => :jours)
            """;

    /** Le tenant d'une demande en attente, deduit de l'etape memorisee (meme table que la regle Java). */
    private static final String TENANT_SQL = """
            CASE etat_avant_annulation
                WHEN 'VALIDATED_DA' THEN 'DR'
                WHEN 'VALIDATED_DR' THEN 'DE'
                WHEN 'VALIDATED_FINAL' THEN 'DE'
                WHEN 'PENDING_DG' THEN 'DG'
                ELSE 'DA'
            END""";

    /**
     * File d'un decideur : les demandes en attente dont il est le tenant, dans son perimetre
     * (agence pour un DA, delegation pour un DR, tout le reseau pour la DE, la DG et la DSIG qui
     * passent NULL partout).
     */
    public static final String SELECT_ANNULATIONS_A_DECIDER = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.description_activite AS "descriptionActivite",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.etat_avant_annulation AS "etatAvantAnnulation",
                   d.annulation_dossier_motif_code AS "annulationMotifCode",
                   d.annulation_dossier_motif AS "annulationMotif",
                   d.annulation_dossier_demandee_par AS "annulationDemandeePar",
                   d.annulation_dossier_mode AS "annulationMode",
                   d.date_demande_annulation_dossier AS "dateDemandeAnnulation",
                   d.avis_agent_credit AS "avisAgentCredit",
                   d.createdat AS "createdAt",
                   a.libele AS "agenceLibele", dl.libele AS "delegationLibele", pv.libele AS "pointventeLibele"
            FROM demandeindividuel d
            LEFT JOIN pointvente pv ON pv.id = d.pos
            LEFT JOIN agence a ON a.id = d.agence
            LEFT JOIN delegation dl ON dl.id = d.delegation
            WHERE d.validation_state = 'ANNULATION_DEMANDEE'
              AND (%s) = :tenant
              AND (CAST(:agenceId AS BIGINT) IS NULL OR d.agence = CAST(:agenceId AS BIGINT))
              AND (CAST(:delegationId AS BIGINT) IS NULL OR d.delegation = CAST(:delegationId AS BIGINT))
            ORDER BY d.date_demande_annulation_dossier
            """.formatted(TENANT_SQL.replace("etat_avant_annulation", "d.etat_avant_annulation"));

    /**
     * Suivi de l'agent : ses demandes en attente de decision, et celles que le DA a refusees
     * (motif de refus renseigne, dossier revenu dans le circuit).
     */
    public static final String SELECT_ANNULATIONS_AC = """
            SELECT d.demandeindividuel_id AS "demandeIndividuelId",
                   d.nom, d.prenom, d.telephone,
                   d.numero_membre AS "numeroMembre",
                   d.membre_verifie_saf AS "membreVerifieSaf", d.membre_inconnu_saf AS "membreInconnuSaf", d.membre_nom_saf AS "membreNomSaf",
                   d.delegation, d.agence, d.pos,
                   d.montant_demande AS "montantDemande",
                   d.object_credit AS "objectCredit",
                   d.nature_client AS "natureClient",
                   d.validation_state AS "validationState",
                   d.statut_demande AS "statutDemande",
                   d.etat_avant_annulation AS "etatAvantAnnulation",
                   d.annulation_dossier_motif_code AS "annulationMotifCode",
                   d.annulation_dossier_motif AS "annulationMotif",
                   d.annulation_dossier_demandee_par AS "annulationDemandeePar",
                   d.date_demande_annulation_dossier AS "dateDemandeAnnulation",
                   d.annulation_dossier_decidee_par AS "annulationDecideePar",
                   d.date_decision_annulation_dossier AS "dateDecisionAnnulation",
                   d.annulation_dossier_motif_refus AS "annulationMotifRefus",
                   d.createdAt AS "createdAt"
            FROM demandeindividuel d
            WHERE (d.agent_credit_affecte = :userId
                   OR d.cod_usuarios = :codUsuarios
                   OR d.cod_usuarios = :username)
              AND (d.validation_state = 'ANNULATION_DEMANDEE'
                   OR d.annulation_dossier_motif_refus IS NOT NULL)
            ORDER BY d.date_demande_annulation_dossier DESC
            """;
}
