package io.digiservices.ecreditservice.dto;

import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Résultat d'une simulation de crédit à capital constant (simulateur, lot 1).
 * Calculé à la demande, jamais stocké : le simulateur n'écrit ni dans digi ni dans SAF.
 */
@Getter
@Builder(toBuilder = true)
public class SimulationCreditDto {

    // ---- Produit retenu (null en saisie libre, quand le catalogue SAF est indisponible)
    private Long typeCredit;
    private String libelleProduit;

    // ---- Paramètres effectivement appliqués
    private BigDecimal montant;
    /** Taux annuel en % (36 = 36 % l'an). */
    private BigDecimal tauxAnnuel;
    /** Le même taux ramené au mois, pour l'affichage (3 = 3 % par mois). */
    private BigDecimal tauxMensuel;
    private int dureeMois;
    private int differeMois;
    /** Code SAF de la périodicité (ME, BI, TR, CU, SE, AN). */
    private String periodicite;
    private String periodiciteLibelle;
    private int moisParPeriode;
    private int nombreEcheances;
    private LocalDate miseEnPlace;
    /** FORFAIT_360 ou REEL_365. */
    private String base;
    private String baseLibelle;
    /** DEGRESSIF (type d'échéance 1 de SAF) ou LINEAIRE (type 7). */
    private String mode;
    private String modeLibelle;
    /** Vrai quand la date de première échéance a été saisie à la main. */
    private boolean premiereEcheanceSaisie;
    /** Vrai quand la règle agricole du 18/09/2026 a fixé la première échéance et ses intérêts. */
    private boolean regleAgricole;
    /** Jours de la première période qui précèdent une période ordinaire : le différé (0 sans différé). */
    private long joursDiffere;

    // ---- Résultat
    private List<Ligne> lignes;
    private BigDecimal totalCapital;
    private BigDecimal totalInterets;
    private BigDecimal totalARembourser;
    /** Échéance la plus élevée : c'est elle que le membre doit pouvoir payer. */
    private BigDecimal echeanceMax;
    private int numeroEcheanceMax;
    /** Total des intérêts rapporté au montant, en %. */
    private BigDecimal coutPourcent;
    private LocalDate datePremiereEcheance;
    private LocalDate dateDerniereEcheance;

    // ---- Frais retenus à l'ouverture (barème du type de crédit ; vide en saisie libre)
    private List<Frais> frais;
    private BigDecimal totalFrais;
    /** Ce que le membre reçoit : le montant du crédit moins les frais retenus. */
    private BigDecimal montantNet;
    /** Intérêts + frais : ce que le crédit coûte au membre. */
    private BigDecimal coutTotal;

    /** Calcul inverse : ce que le membre a déclaré pouvoir payer par échéance (null sinon). */
    private BigDecimal echeanceSupportable;

    /** Repères pour la saisie manuelle dans SAF. */
    private ReperesSaf reperesSaf;

    /** Écarts avec le produit (minimum, taux, mode, base). Une alerte n'empêche pas de simuler. */
    private List<String> alertes;

    @Getter
    @Builder
    public static class Ligne {
        private int numero;
        private LocalDate dateEcheance;
        /** Jours d'intérêts de la période (forfaitaires en 30/360, réels sinon). */
        private long jours;
        private BigDecimal capitalRestantAvant;
        private BigDecimal capital;
        private BigDecimal interet;
        private BigDecimal montant;
        private BigDecimal capitalRestantApres;
    }

    @Getter
    @Builder
    public static class Frais {
        /** GESTION ou SOLIDARITE. */
        private String categorie;
        private String libelle;
        /** % du montant du crédit ; null pour un frais de montant fixe. */
        private BigDecimal tauxPourcent;
        private BigDecimal montant;
    }

    @Getter
    @Builder
    public static class ReperesSaf {
        /** PLAZO_CREDITO : durée totale en jours. */
        private long plazoCreditoJours;
        /** CANT_CUOTAS. */
        private int cantCuotas;
        /** PER_CUOTA. */
        private String perCuota;
        /** TASA_INTERES : taux annuel en %. */
        private BigDecimal tasaInteresAnnuelle;
        /** TIP_CALENDARIO : 2 = 30/360, 1 = jours réels / 365. */
        private int tipCalendario;
        /** TIP_CUOTA : 1 = intérêts dégressifs, 7 = intérêts linéaires. */
        private String tipCuota;
        /** FEC_INICIO_PLAN : date de la première échéance. */
        private LocalDate fecInicioPlan;
    }
}
