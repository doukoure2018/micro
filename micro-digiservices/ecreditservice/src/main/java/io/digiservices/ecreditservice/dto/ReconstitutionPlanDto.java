package io.digiservices.ecreditservice.dto;

import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * L'apercu de la reconstitution du plan de paiement d'un credit de SAF (lot 1, 01/01/2027) :
 * le credit, ce qui a ete rembourse, les controles, le plan tel qu'il est et le plan tel qu'il
 * serait ecrit. Rien n'est ecrit dans SAF.
 */
@Getter
@Builder
public class ReconstitutionPlanDto {

    public static final String BLOQUANT = "BLOQUANT";
    public static final String ATTENTION = "ATTENTION";
    public static final String OK = "OK";

    /** D'ou vient le nombre d'echeances du plan reconstitue. */
    public enum Source { CANT_CUOTAS, DUREE }

    @Getter
    @Builder
    public static class Credit {
        private String codEmpresa;
        private String codAgencia;
        private String desAgencia;
        private Long numCredito;
        private String codCliente;
        private String nomCliente;
        private String tipCredito;
        private String desTipCredito;
        private String indEstado;
        private BigDecimal monCredito;
        private BigDecimal monSaldo;
        private BigDecimal tasaInteres;
        private Integer cantCuotas;
        private String perCuota;
        private String tipCuota;
        private String tipCuotaLibelle;
        private String tipCalendario;
        private String calendrierLibelle;
        private Integer plazoCredito;
        private LocalDate fecApertura;
        private LocalDate fecVencimiento;
    }

    @Getter
    @Builder
    public static class Remboursements {
        private int lignesAuPlan;
        private int echeancesFermees;
        private int echeancesOuvertes;
        private BigDecimal capitalOuvert;
        private int nbMouvements;
        private BigDecimal capitalDesMouvements;
        private BigDecimal interetsDesMouvements;
        /** MON_CREDITO - MON_SALDO : ce que le solde dit du capital rembourse. */
        private BigDecimal capitalAttendu;
    }

    @Getter
    @Builder
    public static class Controle {
        private String niveau;
        private String controle;
        private String constat;
    }

    /** Une ligne de plan, reduite aux colonnes qui se lisent a l'ecran. */
    @Getter
    @Builder
    public static class Ligne {
        private Integer numCuota;
        private LocalDate fecCuota;
        private String indEstado;
        private BigDecimal diaInt;
        private BigDecimal monPrincipal;
        private BigDecimal monInt;
        private BigDecimal monCuota;
        private BigDecimal salPrincipal;
        private BigDecimal salInt;
        private BigDecimal salCredito;
        private LocalDate fecCancelacion;
        private String numRecibo;
        /** Plan reconstitue seulement. */
        private BigDecimal capitalRembourse;
        private BigDecimal interetsRembourses;
        /** MISE_A_JOUR, AJOUTEE, LIGNE_0 ou LIGNE_0_CREEE ; vide pour le plan actuel. */
        private String action;
        /** Vrai si au moins une colonne de la ligne change par rapport au plan actuel. */
        private boolean modifiee;
    }

    private Credit credit;
    private Remboursements remboursements;

    private Source source;
    /** Le nombre d'echeances retenu pour le plan reconstitue. */
    private Integer echeancesRetenues;
    /** Celui que la duree du contrat impose ; null si elle n'est pas un multiple de la periodicite. */
    private Integer echeancesSelonDuree;
    private Integer differeMois;
    private BigDecimal capitalParEcheance;

    private List<Controle> controles;
    private int nbBloquants;
    private int nbAttentions;
    /** Faux quand un controle empeche meme de calculer le plan. */
    private boolean calculable;

    private List<Ligne> planActuel;
    private List<Ligne> planReconstitue;
    private int lignesAjoutees;
    private int lignesModifiees;

    /** Le plan reconstitue aux colonnes de PR.PR_PLAN_PAGOS, dans l'ordre de la table. */
    private List<String> colonnes;
    private Map<String, String> typesColonnes;
    private List<Map<String, String>> lignesCompletes;

    private List<PlanCreditSafDto.Mouvement> mouvements;
    private LocalDateTime luLe;
}
