package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditClotureResteDuRegle;
import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.util.Locale;

/**
 * Ce que SAF repond quand on lui redemande, a l'instant, si un credit cloture garde un reste du.
 *
 * <p>La detection horaire filtre en SQL et classe avec {@link CreditClotureResteDuRegle}. Pour
 * UN credit, ce verdict relit le dossier SAF et applique la meme regle, dans le meme ordre. Les
 * deux doivent dire la meme chose : sinon un credit paraitrait regularise quand l'agence clique,
 * puis reviendrait au passage suivant. {@code CreditClotureResteDuVerdictTest} le verifie.</p>
 *
 * <p>Classe pure : aucune base, aucun Spring, aucune horloge.</p>
 */
public final class CreditClotureResteDuVerdict {

    /** Le credit n'est plus en anomalie : plan solde, ou credit rouvert. La ligne se referme. */
    public static final String CORRIGE = "CORRIGE";
    /** Le credit sort de la regle (disparu de SAF, clos avant la date de depart, reste negatif). */
    public static final String HORS_PERIMETRE = "HORS_PERIMETRE";
    /** L'anomalie tient. Sa famille et son reste ont pu changer. */
    public static final String TOUJOURS_EN_ANOMALIE = "TOUJOURS_EN_ANOMALIE";

    /**
     * @param conclusion  l'une des trois constantes ci-dessus
     * @param famille     la famille constatee maintenant, ou {@code null} si la ligne se referme
     * @param resteTotal  le reste du constate maintenant
     * @param explication une phrase pour l'ecran et le journal
     */
    public record Verdict(String conclusion, String famille, BigDecimal resteTotal, String explication) {

        /** La ligne doit-elle se refermer ? */
        public boolean ferme() {
            return !TOUJOURS_EN_ANOMALIE.equals(conclusion);
        }
    }

    private CreditClotureResteDuVerdict() {
    }

    private static BigDecimal z(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String montant(BigDecimal v) {
        return NumberFormat.getIntegerInstance(Locale.FRANCE).format(z(v).longValue()) + " GNF";
    }

    /**
     * Le verdict pour un credit, d'apres ce que SAF montre a l'instant.
     *
     * @param dossier   le dossier SAF, ou {@code null} si le credit n'existe plus
     * @param dateDebut la date de depart de la surveillance (reglage, date fixe)
     * @param seuil     le reste en dessous duquel l'ecart est un arrondi
     */
    public static Verdict verdict(DossierCreditClotureSafDto dossier, LocalDate dateDebut, BigDecimal seuil) {
        if (dossier == null) {
            return new Verdict(HORS_PERIMETRE, null, null, "Ce crédit n'existe plus dans SAF.");
        }
        BigDecimal reste = CreditClotureResteDuRegle.resteTotal(dossier.getResteCapital(),
                dossier.getResteInterets(), dossier.getResteAutres());
        String etat = dossier.getIndEstado() == null ? "" : dossier.getIndEstado().trim().toUpperCase();
        if (!"C".equals(etat)) {
            return new Verdict(CORRIGE, null, reste, "Le crédit a été rouvert (état "
                    + (etat.isEmpty() ? "vide" : etat) + ") : il n'est plus clôturé avec un reste dû.");
        }
        if (dossier.getMonSaldo() == null || dossier.getMonSaldo().signum() != 0) {
            return new Verdict(CORRIGE, null, reste, "Le crédit porte de nouveau un solde ("
                    + montant(dossier.getMonSaldo()) + ") : SAF le suit comme une créance.");
        }
        if (dossier.getFecCancelacion() == null
                || (dateDebut != null && dossier.getFecCancelacion().isBefore(dateDebut))) {
            return new Verdict(HORS_PERIMETRE, null, reste,
                    "Le crédit a été clôturé avant la date de départ de la surveillance.");
        }
        if (dossier.getNbEcheances() == null || dossier.getNbEcheances() <= 0) {
            return new Verdict(CORRIGE, null, BigDecimal.ZERO,
                    "Le plan de paiement est soldé : plus aucune échéance ouverte.");
        }
        if (z(dossier.getResteCapital()).signum() < 0 || z(dossier.getResteInterets()).signum() < 0) {
            return new Verdict(HORS_PERIMETRE, null, reste,
                    "Le plan montre un reste négatif (trop-perçu) : il sort de la règle.");
        }
        if (reste.compareTo(z(seuil)) <= 0) {
            return new Verdict(CORRIGE, null, reste, "Le reste dû n'est plus que de " + montant(reste)
                    + " : sous le seuil, le plan est considéré comme soldé.");
        }
        String famille = CreditClotureResteDuRegle.famille(dossier.getCreditSuivant(),
                dossier.getNbPaiements(), dossier.getResteCapital(), dossier.getCapitalPaye(),
                dossier.getMonCredito(), dossier.getResteInterets(), dossier.getResteAutres());
        return new Verdict(TOUJOURS_EN_ANOMALIE, famille, reste, "Le crédit reste clôturé avec "
                + montant(reste) + " dû, dont " + montant(dossier.getResteCapital()) + " de capital.");
    }
}
