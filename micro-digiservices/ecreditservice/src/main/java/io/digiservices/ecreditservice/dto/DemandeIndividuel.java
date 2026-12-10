package io.digiservices.ecreditservice.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;


@Getter
@Setter
@JsonIgnoreProperties(ignoreUnknown = true)
public class DemandeIndividuel {

    // ==================== IDENTIFIANT ====================
    private Long demandeIndividuelId;

    // ==================== INFORMATIONS DE BASE ====================
    private String nom;
    private String prenom;
    private String sernom; // Surnom du demandeur
    private String telephone;
    private String email; // NOUVEAU V80: Email du demandeur
    private String numeroMembre;
    /** Verification SAF (V180/V181) : TRUE trouve, FALSE non verifie (SAF muet), null anterieur au controle. */
    private Boolean membreVerifieSaf;
    /** TRUE : la reprise a confirme que le numero n'existe pas dans SAF. */
    private Boolean membreInconnuSaf;
    private String membreNomSaf;

    // ==================== LOCALISATION ADMINISTRATIVE ====================
    private Integer delegation;
    private Integer agence;
    private Integer pos;
    private String prefecture; // Préfecture de résidence
    private String sousPrefecture; // Sous-préfecture de résidence

    // ==================== NATURE DU CLIENT ====================
    /**
     * Nature du client - Valeurs possibles:
     * - "Demande credit Pour Particulier" (par défaut)
     * - "Demande de Credit Pour PME/PMI"
     * - "Demande de credit Pour Professionnels"
     * - "Demande de credit Pour Fonctionnaire" (V120)
     */
    private String natureClient = "Demande credit Pour Particulier";
    private String nomPersonneMorale; // Nom de l'entreprise (obligatoire si PME/PMI)
    private String sigle; // NOUVEAU V80: Sigle de l'entreprise (pour PME/PMI)
    private DemandeFonctionnaire demandeFonctionnaire; // NOUVEAU V120: extension fonctionnaire (obligatoire si Fonctionnaire)

    // ==================== INFORMATIONS PERSONNELLES ====================
    private String typePiece;
    private String numId;
    private LocalDate dateNaissance;
    private String lieuxNaissance;
    private String genre;
    private String situationMatrimoniale;
    private Integer nombrePersonneEnCharge;
    private Integer nombrePersonneScolarise;
    private String nomPere; // Nom du père
    private String nomMere; // Nom de la mère
    private String nomConjoint; // Nom du conjoint
    private String addresseDomicileContact;
    private String typePropriete;
    private Integer nombreAnneeHabitation;

    // ==================== ACTIVITÉ ====================
    private String categorie; // Catégorie du demandeur
    private String typeActivite;
    private String sousActivite;
    private String sousSousActivite;
    private String descriptionActivite;
    private Integer nombreAnneeActivite;
    private String adresseLieuActivite;
    private String autreActivite;
    private String lieuActivite;
    private String natureActivite; // Nature de l'activité
    private String profession; // Profession (pour Particulier uniquement)
    private String secteurActivite; // Secteur d'activité (pour Particulier uniquement)

    // ==================== MODALITÉS DE CRÉDIT ====================
    private BigDecimal montantDemande;
    private Integer dureeDemande;
    private String periodiciteRemboursement;
    private BigDecimal tauxInteret;
    private Integer periodeDiffere;
    private Integer nombreEcheance;
    private BigDecimal echeance;
    /** Date d'octroi prévue (V147) : référence de l'échéancier prévisionnel avec moratoire. */
    private LocalDate dateOctroiPrevue;
    private String objectCredit;
    private String detailObjectCredit;
    private String statutCredit;
    private Integer rangCredit;
    /** V236 : SAF (statut et rang calcules par le serveur) ou SAISIE (SAF muet, valeurs de l'agent). */
    private String statutCreditSource;

    // ==================== PRE-SAISIE / RENOUVELLEMENT (V236) ====================
    /** Demande precedente du meme membre dont les champs stables ont ete repris. */
    private Long demandeOrigineId;
    /** Origine de chaque champ pre-rempli : DOSSIER, SAF ou SAISIE (non relu depuis la base : colonne pre_saisie_origine). */
    private java.util.Map<String, String> originePrefill;
    /** Credit SAF encore ouvert a la saisie, pose par le serveur (colonne pre_saisie_credit_en_cours). */
    private java.util.Map<String, Object> creditSafEnCours;
    /** Score de confiance du membre a la saisie, pose par le serveur (colonne pre_saisie_score). */
    private java.util.Map<String, Object> scoreConfianceSaisie;
    /** Motif donne par l'agent pour modifier un champ d'identite repris. */
    private String identiteDeverrouilleeMotif;

    // ==================== CHAMPS SYSTÈME ====================
    private Integer tipCredito;
    private String codUsuarios;
    private String statutDemande;
    private String validationState;
    private String currentActivite;
    private String statutSelection;
    // Verrou d'affectation : agent de crédit propriétaire du dossier (+ nom pour l'affichage)
    private Long agentCreditAffecte;
    private String agentAffecteNom;
    /** V149 : saisissant (circuit accueil) et motif du renvoi à l'accueil par le DA. */
    private Long saisiePar;
    private String saisieParRole;
    private String motifAnnulationDa;

    // Extension groupe solidaire (nature Groupe Solidaire) + membres
    private DemandeGroupe demandeGroupe;
    private java.util.List<MembreGroupe> membresGroupe;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime createdAt;

    private Integer age;

    // ==================== GARANTIES ====================
    private List<GarantiePropose> garanties;

    // ==================== WORKFLOW HIERARCHIQUE ====================
    // AC
    private String avisAgentCredit;
    // DA
    private String avisDa;
    private String motifRejetDa;
    private String sectionsARevoirDa;
    private String instructionsAc;
    private LocalDateTime dateValidationDa;
    private String validatedByDa;
    // DR
    private String avisDr;
    private String motifRejetDr;
    private String sectionsARevoirDr;
    private String instructionsDa;
    private LocalDateTime dateValidationDr;
    private String validatedByDr;
    // DE
    private String avisDe;
    private String motifRejetDe;
    private String sectionsARevoirDe;
    private String instructionsDr;
    private LocalDateTime dateValidationDe;
    private String validatedByDe;
    // DG (rejet + confirmation du rejet par le DE)
    private String motifRejetDg;
    private String validatedByDg;
    private LocalDateTime dateRejetDg;
    private String instructionsDe;
    private String confirmedByDe;
    private LocalDateTime dateConfirmationRejetDe;

    // ==================== CHAMPS POUR AFFICHAGE (libellés) ====================
    private String delegationLibele;
    private String agenceLibele;
    private String pointVenteLibele;
}