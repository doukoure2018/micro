package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditCapitalNonEncaisseRegle;
import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto;
import io.digiservices.ecreditservice.service.CreditClotureResteDuVerdict.Verdict;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.Locale;

import static io.digiservices.ecreditservice.service.CreditClotureResteDuVerdict.CORRIGE;
import static io.digiservices.ecreditservice.service.CreditClotureResteDuVerdict.HORS_PERIMETRE;
import static io.digiservices.ecreditservice.service.CreditClotureResteDuVerdict.TOUJOURS_EN_ANOMALIE;

/**
 * Ce que SAF dit MAINTENANT d'un credit clos dont le capital n'a pas ete encaisse (volet
 * CAPITAL_NON_ENCAISSE, V245).
 *
 * <p>Meme role que {@link CreditClotureResteDuVerdict} et {@link CreditSansEcheancierVerdict} :
 * la verification demandee a l'ecran rejoue sur le dossier d'un seul credit la regle que le
 * passage horaire applique a la liste ({@link CreditCapitalNonEncaisseRegle}). Les recus, les
 * mouvements et les echeances sont ceux de l'AGENCE du credit, comme dans la liste : sinon les
 * deux lectures se contrediraient et la ligne se refermerait pour se rouvrir une heure plus tard.</p>
 *
 * <p>Classe pure : ni base, ni Spring, ni horloge.</p>
 */
public final class CreditCapitalNonEncaisseVerdict {

    private CreditCapitalNonEncaisseVerdict() {
    }

    private static BigDecimal z(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String montant(BigDecimal v) {
        return NumberFormat.getIntegerInstance(Locale.FRANCE).format(z(v).longValue()) + " GNF";
    }

    /**
     * @param dossier        le dossier SAF, ou {@code null} si le credit n'existe plus
     * @param dateDebut      la date de depart de la surveillance (reglage, date fixe)
     * @param ouvertureDebut la date d'ouverture a partir de laquelle un credit est surveille
     * @param seuil          le manque en dessous duquel l'ecart est un arrondi
     */
    public static Verdict verdict(DossierCreditClotureSafDto dossier, LocalDate dateDebut,
                                  LocalDate ouvertureDebut, BigDecimal seuil) {
        if (dossier == null) {
            return new Verdict(HORS_PERIMETRE, null, null, "Ce crédit n'existe plus dans SAF.");
        }
        BigDecimal manque = CreditCapitalNonEncaisseRegle.manque(dossier.getMonDecaisse(),
                dossier.getCapitalPayeAgence(), dossier.getCapitalMouvementsAgence());
        String etat = dossier.getIndEstado() == null ? "" : dossier.getIndEstado().trim().toUpperCase();
        if (!"C".equals(etat)) {
            return new Verdict(CORRIGE, null, manque, "Le crédit a été rouvert (état "
                    + (etat.isEmpty() ? "vide" : etat) + ", solde " + montant(dossier.getMonSaldo())
                    + ") : SAF le suit de nouveau comme une créance.");
        }
        if (dossier.getFecCancelacion() == null
                || (dateDebut != null && dossier.getFecCancelacion().isBefore(dateDebut))) {
            return new Verdict(HORS_PERIMETRE, null, manque,
                    "Le crédit a été clôturé avant la date de départ de la surveillance.");
        }
        if (dossier.getFecApertura() == null
                || (ouvertureDebut != null && dossier.getFecApertura().isBefore(ouvertureDebut))) {
            return new Verdict(HORS_PERIMETRE, null, manque,
                    "Le crédit a été ouvert avant la période dont l'historique SAF est exploitable.");
        }
        Integer ouvertes = dossier.getNbEcheancesAgence();
        if (ouvertes != null && ouvertes > 0) {
            return new Verdict(HORS_PERIMETRE, null, manque, "Le plan porte de nouveau " + ouvertes
                    + " échéance(s) ouverte(s) : le crédit relève des crédits clôturés avec reste dû.");
        }
        if (manque.compareTo(z(seuil)) <= 0) {
            return new Verdict(CORRIGE, null, BigDecimal.ZERO, "Le capital décaissé ("
                    + montant(dossier.getMonDecaisse()) + ") est maintenant encaissé : "
                    + montant(dossier.getCapitalPayeAgence()) + " d'après les reçus, "
                    + montant(dossier.getCapitalMouvementsAgence()) + " d'après les mouvements.");
        }
        String famille = CreditCapitalNonEncaisseRegle.famille(dossier.getCreditSuivant(),
                dossier.getTypeDernierRecuAgence(), dossier.getDernierRecuAgence(),
                dossier.getFecCancelacion());
        return new Verdict(TOUJOURS_EN_ANOMALIE, famille, manque, "Le crédit est clos, mais sur "
                + montant(dossier.getMonDecaisse()) + " décaissés, " + montant(manque)
                + " ne sont encaissés ni d'après les reçus (" + montant(dossier.getCapitalPayeAgence())
                + ") ni d'après les mouvements (" + montant(dossier.getCapitalMouvementsAgence()) + ").");
    }
}
