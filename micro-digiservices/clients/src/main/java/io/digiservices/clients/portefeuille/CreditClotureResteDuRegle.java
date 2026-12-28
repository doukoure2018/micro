package io.digiservices.clients.portefeuille;

import java.math.BigDecimal;
import java.time.LocalDate;

import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.CAPITAL_NON_REMBOURSE;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.CLOTURE_SANS_PAIEMENT;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.INTERETS_NON_ENCAISSES;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.PLAN_NON_MIS_A_JOUR;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.REFINANCEMENT_PROBABLE;

/**
 * La regle des credits clotures avec reste du, ecrite UNE fois.
 *
 * <p>Elle sert a deux endroits qui doivent dire exactement la meme chose : ebanking classe la
 * liste lue dans SAF, et ecreditservice rejoue la regle sur le dossier d'un seul credit quand on
 * le verifie a la demande. Si les deux divergeaient, un credit paraitrait regularise quand
 * l'agence clique, puis reviendrait au passage horaire suivant — ou l'inverse. Les comptes mal
 * adosses ont du entretenir deux versions (SQL et Java) de leur regle ; ici le SQL ne fait que
 * filtrer et calculer les montants, le classement est en Java, a un seul endroit.</p>
 *
 * <p>Classe pure : ni base, ni Spring, ni horloge.</p>
 */
public final class CreditClotureResteDuRegle {

    private CreditClotureResteDuRegle() {
    }

    private static BigDecimal z(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** Capital + interets + autres, chaque terme absent compte pour zero. */
    public static BigDecimal resteTotal(BigDecimal capital, BigDecimal interets, BigDecimal autres) {
        return z(capital).add(z(interets)).add(z(autres));
    }

    /**
     * Le credit est-il en anomalie ? Meme filtre que la requete SAF
     * ({@code SQL_CREDITS_CLOTURES_RESTE_DU}).
     *
     * <ul>
     *   <li>clos ({@code C}) avec un solde nul ;</li>
     *   <li>cloture a partir de la date de depart, une date FIXE ;</li>
     *   <li>au moins une echeance encore ouverte ;</li>
     *   <li>un reste total strictement superieur au seuil, ni capital ni interets negatifs — un
     *       reste negatif est un trop-percu, pas un manque a gagner.</li>
     * </ul>
     */
    public static boolean enAnomalie(String indEstado, BigDecimal monSaldo, LocalDate fecCancelacion,
                                     LocalDate dateDebut, Integer nbEcheances, BigDecimal resteCapital,
                                     BigDecimal resteInterets, BigDecimal resteAutres, BigDecimal seuil) {
        if (!"C".equalsIgnoreCase(indEstado == null ? "" : indEstado.trim())) {
            return false;
        }
        if (monSaldo == null || monSaldo.signum() != 0) {
            return false;
        }
        if (fecCancelacion == null || (dateDebut != null && fecCancelacion.isBefore(dateDebut))) {
            return false;
        }
        if (nbEcheances == null || nbEcheances <= 0) {
            return false;
        }
        if (z(resteCapital).signum() < 0 || z(resteInterets).signum() < 0) {
            return false;
        }
        return resteTotal(resteCapital, resteInterets, resteAutres).compareTo(z(seuil)) > 0;
    }

    /**
     * La famille, dans l'ordre de priorite : une seule par credit.
     *
     * <ol>
     *   <li>un autre credit du client ouvert a 15 jours de la cloture : refinancement probable,
     *       le reste a pu etre repris dans le nouveau credit ;</li>
     *   <li>aucun paiement enregistre : cloture sans paiement ;</li>
     *   <li>du capital reste et le client n'a pas paye tout le montant octroye ;</li>
     *   <li>le capital est solde, il ne reste que des interets ou des frais ;</li>
     *   <li>tous les autres cas : le capital a ete paye mais le plan n'a pas suivi.</li>
     * </ol>
     */
    public static String famille(Long creditSuivant, Integer nbPaiements, BigDecimal resteCapital,
                                 BigDecimal capitalPaye, BigDecimal monCredito,
                                 BigDecimal resteInterets, BigDecimal resteAutres) {
        if (creditSuivant != null) {
            return REFINANCEMENT_PROBABLE;
        }
        if (nbPaiements == null || nbPaiements == 0) {
            return CLOTURE_SANS_PAIEMENT;
        }
        if (z(resteCapital).signum() > 0 && monCredito != null
                && z(capitalPaye).compareTo(monCredito) < 0) {
            return CAPITAL_NON_REMBOURSE;
        }
        if (z(resteCapital).signum() == 0 && z(resteInterets).add(z(resteAutres)).signum() > 0) {
            return INTERETS_NON_ENCAISSES;
        }
        return PLAN_NON_MIS_A_JOUR;
    }

    /** Le dernier prelevement automatique a preleve moins que ce qui etait du. */
    public static boolean prelevementPartiel(BigDecimal du, BigDecimal paye) {
        return du != null && paye != null && paye.compareTo(du) < 0;
    }

    /**
     * Le compte de remboursement couvre le reste du a l'instant.
     *
     * Jamais pour un refinancement probable (decision DSIG du 15/12/2026) : le nouveau credit a
     * le plus souvent ete decaisse sur le meme compte, et le solde qui couvre le reste du est
     * alors l'argent du nouveau pret, pas une epargne disponible. L'afficher « recuperable »
     * invitait a rembourser l'ancien credit avec le nouveau.
     */
    public static boolean recuperableSurCompte(String famille, BigDecimal soldeCompte, BigDecimal resteTotal) {
        return !REFINANCEMENT_PROBABLE.equals(famille)
                && soldeCompte != null && resteTotal != null && soldeCompte.compareTo(resteTotal) >= 0;
    }

    /** Complete une ligne lue dans SAF : reste total, famille et indicateurs. */
    public static CreditClotureResteDuDto completer(CreditClotureResteDuDto c) {
        BigDecimal total = resteTotal(c.getResteCapital(), c.getResteInterets(), c.getResteAutres());
        c.setResteTotal(total);
        c.setFamille(famille(c.getCreditSuivant(), c.getNbPaiements(), c.getResteCapital(),
                c.getCapitalPaye(), c.getMonCredito(), c.getResteInterets(), c.getResteAutres()));
        c.setPrelevementPartiel(prelevementPartiel(c.getPrelevementDu(), c.getPrelevementPaye()));
        c.setRecuperableSurCompte(recuperableSurCompte(c.getFamille(), c.getSoldeCompteRemb(), total));
        return c;
    }

    /**
     * Le code d'operation SAF ecrit en clair. Seuls les codes dont le sens est etabli sont
     * traduits ; les autres (9 et 11 notamment) sont rendus tels quels, sans interpretation.
     */
    public static String libelleOperation(Integer code) {
        if (code == null) {
            return "";
        }
        return switch (code) {
            case 1 -> "Frais (1)";
            case 3 -> "Décaissement (3)";
            case 4 -> "Paiement (4)";
            // Constate sur SAF le 28/12/2026 (credit 604/499617) : capital et interets courus
            // encaisses en un recu, avant le terme.
            case 7 -> "Remboursement anticipé (7)";
            case 31 -> "Approbation (31)";
            case 40 -> "Remboursement total (40)";
            default -> "Code " + code;
        };
    }
}
