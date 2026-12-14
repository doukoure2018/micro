package io.digiservices.ecreditservice.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class WorkflowDemandeDto {
    private Long demandeIndividuelId;
    private String nom;
    private String prenom;
    private String telephone;
    private String numeroMembre;
    private Boolean membreVerifieSaf;
    private Boolean membreInconnuSaf;
    private String membreNomSaf;
    private Long delegation;
    private Long agence;
    private Long pos;
    private BigDecimal montantDemande;
    private String objectCredit;
    private String descriptionActivite;
    private String natureClient;
    private String validationState;
    private String statutDemande;
    private String codUsuarios;
    private String avisAgentCredit;
    private String avisDa;
    private String avisDr;
    private String avisDe;
    private String validatedByDa;
    private String validatedByDr;
    private String validatedByDe;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateValidationDa;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateValidationDr;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateValidationDe;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime createdAt;
    private String agenceLibele;
    private String delegationLibele;
    private String pointventeLibele;
    // Correction fields
    private String motifRejetDa;
    private String sectionsARevoirDa;
    private String instructionsAc;
    private String renvoiAgentMotif;
    private String renvoiAgentBy;
    private String motifRejetDr;
    private String sectionsARevoirDr;
    private String instructionsDa;
    private Integer joursAttente;
    private String motifRejetDe;
    private String sectionsARevoirDe;
    private String instructionsDr;
    // Analyse financiere (garde-fou AC : BROUILLON = a finaliser, SOUMISE = a approuver)
    private String statutAnalyse;
    // Confirmation de rejet DG par le DE (feedback vers l'agent)
    private String instructionsDe;
    private String confirmedByDe;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateConfirmationRejetDe;
    // Validation DG
    private String avisDg;
    private String motifRejetDg;
    private String validatedByDg;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateValidationDg;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateRejetDg;

    /** Moment du dernier passage en CORRECTION_DR, lu dans demande_etat_historique (V149). */
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateRejetDr;

    // Reception par l'accueil (V116)
    private Long saisiePar;
    private String saisieParRole;
    private Long agentCreditAffecte;
    private String agentAffecteNom;
    private String affecteParDa;
    private String motifAnnulationDa;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateAffectationAc;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateAnnulationDa;

    // Annulation du dossier demandee par l'agent, tranchee par le DA (V163)
    private String etatAvantAnnulation;
    private String annulationMotifCode;
    private String annulationMotif;
    private String annulationDemandeePar;
    private String annulationDecideePar;
    private String annulationMotifRefus;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateDemandeAnnulation;

    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd HH:mm:ss.SSSSSS")
    private LocalDateTime dateDecisionAnnulation;
    // V216 : annulation à toute étape
    private String annulationMode;          // DIRECTE, DEMANDEE, HISTORIQUE_SANS_TRACE
    private String annulationRole;          // DA, DR, DE, DG, DSIG
    private Long annulationDemandeeParId;
    private LocalDateTime dateValidationFinale;      // COALESCE des dates DG, DE, DR, DA
    private LocalDateTime dateReouverture;
    private String reouverturePar;
}
