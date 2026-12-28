package io.digiservices.clients.portefeuille;

import java.math.BigDecimal;
import java.time.LocalDate;

import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.CLOS_SANS_PAIEMENT;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.ECHEANCE_NON_ENCAISSEE;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.PLAN_SOLDE_CAPITAL_DU;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.REFINANCEMENT_PROBABLE;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.VOLET_CAPITAL_NON_ENCAISSE;

/**
 * La regle des credits clos dont le capital n'a pas ete encaisse (DSIG, 28/12/2026), ecrite UNE
 * fois.
 *
 * <p>Le credit est clos, son plan n'a plus aucune echeance ouverte : rien ne le signale, ni le
 * portefeuille, ni le premier volet (qui se lit sur les echeances restees ouvertes). Pourtant le
 * capital decaisse n'a jamais ete encaisse en totalite.</p>
 *
 * <p><b>Aucun temoin n'est fiable seul</b> (trois mesures du 28/12/2026 sur la production) :</p>
 * <ul>
 *   <li>{@code PR_RECIBOS} est incomplet : 612/486009, le paiement du 11/02/2026 est dans les
 *       mouvements et pas dans les recus ;</li>
 *   <li>{@code PR_MOVIMIENTOS} garde des operations en double (558/276326, 29/02/2024) et ne
 *       commence vraiment qu'en 2019 ;</li>
 *   <li>le plan garde ses montants d'origine apres une operation de cloture anticipee.</li>
 * </ul>
 * <p>Le capital encaisse est donc le PLUS GRAND des deux totaux, et le capital manque quand ni
 * les recus ni les mouvements ne le montrent encaisse. Un temoin gonfle (operation en double)
 * peut cacher un manque ; il n'en invente jamais.</p>
 *
 * <p>Releve du 28/12/2026 sur la production, par la requete meme de digi (clotures de 2026) :
 * 319 credits, 264,5 millions GNF, dont 38 refinancements probables (26,7 M).</p>
 *
 * <p>Deux mecanismes ont ete lus dans SAF :</p>
 * <ul>
 *   <li>362/494933, 102/522014, 558/276326 : le solde du credit perd exactement une echeance
 *       sans recu ni mouvement ; au paiement suivant une operation 40 clot le credit pour
 *       quelques centimes, et la derniere echeance reste au plan, fermee, avec son capital ;</li>
 *   <li>704/487341, 357/486813 : le plan du credit est remplace par celui d'un homonyme cree
 *       dans une autre agence ; le surplus n'a aucune echeance et le credit est clos a la main.</li>
 * </ul>
 *
 * <p>Comme les deux autres regles, cette classe sert a deux endroits qui doivent dire la meme
 * chose : ebanking classe la liste lue dans SAF, ecreditservice rejoue la regle sur le dossier
 * d'un seul credit. Classe pure : ni base, ni Spring, ni horloge.</p>
 */
public final class CreditCapitalNonEncaisseRegle {

    /** Le type du recu d'une operation de cloture anticipee. */
    public static final int OPERATION_CLOTURE_ANTICIPEE = 40;
    /** Au-dela de ce delai entre le dernier recu et la cloture, le credit a ete clos sans paiement. */
    public static final int JOURS_SANS_PAIEMENT = 30;

    private CreditCapitalNonEncaisseRegle() {
    }

    private static BigDecimal z(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** Le capital encaisse : le plus grand des deux temoins, recus et mouvements. */
    public static BigDecimal capitalEncaisse(BigDecimal capitalRecus, BigDecimal capitalMouvements) {
        return z(capitalRecus).max(z(capitalMouvements));
    }

    /** Le capital decaisse que ni les recus ni les mouvements ne montrent encaisse. Jamais negatif. */
    public static BigDecimal manque(BigDecimal monDecaisse, BigDecimal capitalRecus,
                                    BigDecimal capitalMouvements) {
        BigDecimal ecart = z(monDecaisse).subtract(capitalEncaisse(capitalRecus, capitalMouvements));
        return ecart.signum() < 0 ? BigDecimal.ZERO : ecart;
    }

    /**
     * Le credit est-il en anomalie ? Meme filtre que la requete SAF
     * ({@code SQL_CREDITS_CAPITAL_NON_ENCAISSE}).
     *
     * <ul>
     *   <li>clos (etat {@code C}), a partir de la date de depart de la surveillance ;</li>
     *   <li>ouvert a partir de {@code ouvertureDebut} : avant, l'historique des deux temoins est
     *       trop incomplet ;</li>
     *   <li>aucune echeance ouverte dans son plan : sinon c'est le premier volet qui le porte ;</li>
     *   <li>un manque strictement superieur au seuil.</li>
     * </ul>
     */
    public static boolean enAnomalie(String indEstado, LocalDate fecApertura, LocalDate fecCancelacion,
                                     Integer nbOuvertes, BigDecimal monDecaisse, BigDecimal capitalRecus,
                                     BigDecimal capitalMouvements, LocalDate dateDebut,
                                     LocalDate ouvertureDebut, BigDecimal seuil) {
        if (!"C".equalsIgnoreCase(indEstado == null ? "" : indEstado.trim())) {
            return false;
        }
        if (fecCancelacion == null || (dateDebut != null && fecCancelacion.isBefore(dateDebut))) {
            return false;
        }
        if (fecApertura == null || (ouvertureDebut != null && fecApertura.isBefore(ouvertureDebut))) {
            return false;
        }
        if (nbOuvertes != null && nbOuvertes > 0) {
            return false;
        }
        return manque(monDecaisse, capitalRecus, capitalMouvements).compareTo(z(seuil)) > 0;
    }

    /**
     * La famille, dans l'ordre de priorite : une seule par credit. A n'appeler que pour un credit
     * {@link #enAnomalie en anomalie}.
     *
     * <ol>
     *   <li>le membre a un autre credit ouvert a quinze jours de la cloture : le capital a
     *       probablement ete repris dans le nouveau credit ;</li>
     *   <li>le dernier recu est une operation de cloture anticipee (type 40) : le credit a ete
     *       clos alors qu'une echeance au moins n'etait pas encaissee ;</li>
     *   <li>aucun recu, ou une cloture plus de trente jours apres le dernier : clos sans
     *       paiement ;</li>
     *   <li>sinon, clos par un paiement ordinaire avec un plan solde.</li>
     * </ol>
     */
    public static String famille(Long creditSuivant, Integer typeDernierRecu, LocalDate dernierRecu,
                                 LocalDate fecCancelacion) {
        if (creditSuivant != null) {
            return REFINANCEMENT_PROBABLE;
        }
        if (typeDernierRecu != null && typeDernierRecu == OPERATION_CLOTURE_ANTICIPEE) {
            return ECHEANCE_NON_ENCAISSEE;
        }
        if (dernierRecu == null || (fecCancelacion != null
                && dernierRecu.plusDays(JOURS_SANS_PAIEMENT).isBefore(fecCancelacion))) {
            return CLOS_SANS_PAIEMENT;
        }
        return PLAN_SOLDE_CAPITAL_DU;
    }

    /**
     * Complete une ligne lue dans SAF : volet, famille, et les montants que le journal attend.
     * {@code resteCapital} et {@code resteTotal} recoivent le capital manquant ; ce volet ne dit
     * rien des interets.
     */
    public static CreditClotureResteDuDto completer(CreditClotureResteDuDto c) {
        c.setVolet(VOLET_CAPITAL_NON_ENCAISSE);
        c.setFamille(famille(c.getCreditSuivant(), c.getTypeDernierRecu(), c.getDernierRecu(),
                c.getFecCancelacion()));
        BigDecimal manque = manque(c.getMonDecaisse(), c.getCapitalPaye(), c.getCapitalMouvements());
        c.setResteCapital(manque);
        c.setResteInterets(BigDecimal.ZERO);
        c.setResteAutres(BigDecimal.ZERO);
        c.setResteTotal(manque);
        c.setPrelevementPartiel(CreditClotureResteDuRegle.prelevementPartiel(
                c.getPrelevementDu(), c.getPrelevementPaye()));
        // « Recuperable » : le compte de remboursement couvre a lui seul le capital manquant.
        c.setRecuperableSurCompte(manque.signum() > 0 && c.getSoldeCompteRemb() != null
                && c.getSoldeCompteRemb().compareTo(manque) >= 0);
        return c;
    }
}
