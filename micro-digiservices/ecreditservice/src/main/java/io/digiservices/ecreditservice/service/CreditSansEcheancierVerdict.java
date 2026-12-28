package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditClotureResteDuDto;
import io.digiservices.clients.portefeuille.CreditSansEcheancierRegle;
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
 * Ce que SAF dit MAINTENANT d'un credit vivant sans echeancier (volet SANS_ECHEANCIER, V244).
 *
 * <p>Meme role que {@link CreditClotureResteDuVerdict} pour l'autre volet : la verification
 * demandee a l'ecran rejoue sur le dossier d'un seul credit la regle que le passage horaire
 * applique a la liste ({@link CreditSansEcheancierRegle}). Les echeances ouvertes sont celles de
 * l'AGENCE du credit, comme dans la liste : sinon les deux lectures se contrediraient et la
 * ligne se refermerait pour se rouvrir une heure plus tard.</p>
 *
 * <p>Classe pure : ni base, ni Spring. La date du jour est fournie par l'appelant.</p>
 */
public final class CreditSansEcheancierVerdict {

    private CreditSansEcheancierVerdict() {
    }

    private static BigDecimal z(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String montant(BigDecimal v) {
        return NumberFormat.getIntegerInstance(Locale.FRANCE).format(z(v).longValue()) + " GNF";
    }

    /**
     * @param dossier    le dossier SAF, ou {@code null} si le credit n'existe plus
     * @param aujourdhui la date du jour : elle dit si la derniere ligne du plan est echue
     * @param seuil      le solde en dessous duquel l'ecart est un arrondi
     */
    public static Verdict verdict(DossierCreditClotureSafDto dossier, LocalDate aujourdhui, BigDecimal seuil) {
        if (dossier == null) {
            return new Verdict(HORS_PERIMETRE, null, null, "Ce crédit n'existe plus dans SAF.");
        }
        String etat = dossier.getIndEstado() == null ? "" : dossier.getIndEstado().trim().toUpperCase();
        BigDecimal solde = z(dossier.getMonSaldo());
        if ("C".equals(etat)) {
            return new Verdict(CORRIGE, null, BigDecimal.ZERO,
                    "Le crédit est maintenant clôturé dans SAF (solde " + montant(solde) + ").");
        }
        if (!"D".equals(etat)) {
            // Radie, contentieux... : le solde n'a pas ete regularise, le credit a change de suivi.
            return new Verdict(HORS_PERIMETRE, null, solde, "Le crédit n'est plus à l'état vivant (état "
                    + (etat.isEmpty() ? "vide" : etat) + ") : il sort de cette surveillance, son solde reste de "
                    + montant(solde) + ".");
        }
        if (solde.compareTo(z(seuil)) <= 0) {
            return new Verdict(CORRIGE, null, BigDecimal.ZERO, "Le solde du crédit n'est plus que de "
                    + montant(solde) + " : il n'y a plus rien à appeler.");
        }
        Integer ouvertes = dossier.getNbEcheancesAgence();
        BigDecimal capitalOuvert = z(dossier.getCapitalOuvertAgence());
        boolean anomalie = CreditSansEcheancierRegle.enAnomalie(etat, solde, dossier.getNbLignesPlan(),
                ouvertes, capitalOuvert, dossier.getResteOuvertAgence(), dossier.getNbEcheancesPrevues(),
                dossier.getDerniereEcheance(), aujourdhui, seuil);
        if (!anomalie) {
            return new Verdict(CORRIGE, null, BigDecimal.ZERO, "Le plan de paiement porte de nouveau "
                    + (ouvertes == null ? 0 : ouvertes) + " échéance(s) ouverte(s) pour " + montant(capitalOuvert)
                    + " de capital, face à un solde de " + montant(solde) + ".");
        }
        String famille = CreditSansEcheancierRegle.famille(dossier.getMonCredito(),
                dossier.getCapitalPayeAgence(), seuil, dossier.getNbLignesPlan(), ouvertes,
                dossier.getResteOuvertAgence(), dossier.getNbEcheancesPrevues());
        if (CreditClotureResteDuDto.PAYE_NON_SOLDE.equals(famille)) {
            return new Verdict(TOUJOURS_EN_ANOMALIE, famille, BigDecimal.ZERO,
                    "Les reçus couvrent le capital octroyé (" + montant(dossier.getCapitalPayeAgence())
                            + " payés), mais SAF affiche encore un solde de " + montant(solde)
                            + " et le crédit reste vivant.");
        }
        BigDecimal sansEcheance = CreditSansEcheancierRegle.capitalSansEcheance(solde, capitalOuvert);
        return new Verdict(TOUJOURS_EN_ANOMALIE, famille, sansEcheance, "Le crédit porte un solde de "
                + montant(solde) + ", dont " + montant(sansEcheance) + " qu'aucune échéance ouverte n'appelle ("
                + (dossier.getNbLignesPlan() == null ? 0 : dossier.getNbLignesPlan()) + " ligne(s) au plan pour "
                + (dossier.getNbEcheancesPrevues() == null ? "?" : dossier.getNbEcheancesPrevues())
                + " échéance(s) prévue(s)).");
    }
}
