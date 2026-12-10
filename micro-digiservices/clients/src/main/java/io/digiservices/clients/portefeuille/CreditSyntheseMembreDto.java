package io.digiservices.clients.portefeuille;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Un credit SAF d'un membre, avec le comportement de remboursement lu dans son plan de
 * paiement : ce que l'agent et le comite doivent savoir d'un client qui revient.
 *
 * <p>Lu dans la SAUVEGARDE (J-1) : l'issue d'un credit vieux de plusieurs mois ne change pas
 * dans la journee. Seul l'etat d'un credit encore ouvert est relu en production par
 * l'appelant, car c'est lui qui decide si le membre a un credit en cours.</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CreditSyntheseMembreDto {

    private String codAgencia;
    private String desAgencia;
    private Long numCredito;
    private Integer tipCredito;
    private String desTipCredito;
    /** D en cours, I apure, J contentieux, C clos, T transfere, X annule ; inconnu = en cours. */
    private String indEstado;
    private BigDecimal monCredito;
    private BigDecimal monDesembolsado;
    private BigDecimal monSaldo;
    private Integer plazoCredito;
    private Integer cantCuotas;
    private LocalDate fecApertura;
    private LocalDate fecVencimiento;
    private LocalDate fecCancelacion;
    /** Plus ancienne echeance impayee ; vide quand le credit est a jour. */
    private LocalDate datPremImp;
    private BigDecimal monCapitalImpaye;
    private BigDecimal monInteretImpaye;
    /** Echeances du plan (hors echeance 0). */
    private Integer nbEcheances;
    /** Echeances payees (date de paiement renseignee). */
    private Integer nbPayees;
    /** Echeances echues et toujours impayees a la date de la copie. */
    private Integer nbImpayeesEchues;
    /** Plus grand retard constate sur une echeance, payee ou non, en jours. */
    private Integer retardMaxJours;
    /** Vrai quand l'etat et le solde ont ete relus en PRODUCTION apres la copie ; null sinon. */
    private Boolean confirmeProduction;

    public String getSituation() {
        String code = indEstado == null ? "" : indEstado.trim().toUpperCase();
        return switch (code) {
            case "X" -> "Annule";
            case "T" -> "Transfere";
            case "C" -> "Solde";
            case "J" -> "Contentieux";
            case "I" -> "Apure";
            default -> estEteint() ? "Solde" : "En cours";
        };
    }

    /** Le credit est-il solde ? Etat C, ou solde a zero sans impaye ouvert. */
    public boolean isSolde() {
        return "C".equalsIgnoreCase(indEstado == null ? null : indEstado.trim()) || estEteint();
    }

    private boolean estEteint() {
        return monSaldo != null && monSaldo.signum() <= 0 && datPremImp == null;
    }

    /** Le credit court-il encore (solde positif, ou contentieux / apure) ? */
    public boolean isVivant() {
        String s = getSituation();
        return "En cours".equals(s) || "Contentieux".equals(s) || "Apure".equals(s);
    }

    /**
     * Un credit qui ne compte pas dans le rang : annule, transfere, ou jamais decaisse. Un
     * membre dont le premier credit a ete annule le jour de l'octroi n'a pas « un credit
     * derriere lui ».
     */
    public boolean isExcluDuRang() {
        String s = getSituation();
        if ("Annule".equals(s) || "Transfere".equals(s)) {
            return true;
        }
        // Decaissement connu et nul, rien a recouvrer : le credit n'a jamais vecu. Un decaissement
        // inconnu (null) ne suffit pas a exclure : on ne devine pas contre le membre.
        return monDesembolsado != null && monDesembolsado.signum() <= 0
                && (monSaldo == null || monSaldo.signum() <= 0);
    }
}
