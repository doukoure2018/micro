package io.digiservices.clients.portefeuille;

import java.math.BigDecimal;
import java.time.LocalDate;

import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.ECHEANCES_A_ZERO;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.ECHEANCES_FERMEES;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.PAYE_NON_SOLDE;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.PLAN_AMPUTE;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.PLAN_EPUISE;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.VOLET_SANS_ECHEANCIER;

/**
 * La regle des credits vivants sans echeancier (DSIG, 28/12/2026), ecrite UNE fois.
 *
 * <p>Un credit a l'etat {@code D} porte un solde, mais son plan de paiement n'a plus rien a
 * appeler : le credit n'aura jamais de retard dans les calculs (le retard se lit sur les
 * echeances), et personne ne sera relance. Releve du 28/12/2026 sur la production, par la requete
 * meme de digi : 346 credits, 1,09 milliard GNF de solde. Trois mecanismes ont ete lus dans SAF :</p>
 * <ul>
 *   <li>558/551319 : la seule ligne du plan est payee d'avance, les echeances 2 a 13 n'existent
 *       pas ;</li>
 *   <li>344/486888 : un debit insuffisant ferme l'echeance (capital ecrit en negatif) ; les deux
 *       echeances sont fermees et 25 M de capital restent dus ;</li>
 *   <li>336/541751 : le recu paie tout, l'echeance est fermee, mais le solde du credit ne bouge
 *       pas.</li>
 * </ul>
 *
 * <p><b>Ce qui n'est PAS une anomalie.</b> SAF ne cree que la premiere ligne du plan a l'octroi
 * et complete le plan a la premiere echeance (3 793 credits de 2026 le 28/12/2026 : tous a une
 * seule ligne, aucune deja echue). Un plan incomplet dont la derniere ligne n'est pas encore
 * echue et porte encore un reste n'entre donc pas dans la regle.</p>
 *
 * <p>Comme {@link CreditClotureResteDuRegle}, cette classe sert a deux endroits qui doivent dire
 * la meme chose : ebanking classe la liste lue dans SAF, ecreditservice rejoue la regle sur le
 * dossier d'un seul credit. Classe pure : ni base, ni Spring, ni horloge.</p>
 */
public final class CreditSansEcheancierRegle {

    private CreditSansEcheancierRegle() {
    }

    private static BigDecimal z(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static int z(Integer v) {
        return v == null ? 0 : v;
    }

    /** Le plan n'a plus aucune echeance ouverte (ou n'a aucune ligne). */
    static boolean aucuneEcheanceOuverte(Integer nbOuvertes) {
        return z(nbOuvertes) == 0;
    }

    /** Des echeances restent ouvertes, mais elles ne portent plus ni capital, ni interets, ni frais. */
    static boolean echeancesOuvertesVides(Integer nbOuvertes, BigDecimal resteOuvert) {
        return z(nbOuvertes) > 0 && z(resteOuvert).signum() <= 0;
    }

    /**
     * Le plan a moins de lignes que prevu et sa derniere ligne est deja echue : SAF n'a pas cree
     * la suite. Un nombre prevu inconnu ne permet pas de le dire.
     */
    static boolean planEpuise(Integer nbLignes, Integer nbPrevues, LocalDate derniereEcheance,
                              LocalDate aujourdhui) {
        return nbPrevues != null && z(nbLignes) < nbPrevues
                && derniereEcheance != null && aujourdhui != null && derniereEcheance.isBefore(aujourdhui);
    }

    /** La part du solde qu'aucune echeance ouverte ne porte. Jamais negative. */
    public static BigDecimal capitalSansEcheance(BigDecimal monSaldo, BigDecimal capitalOuvert) {
        BigDecimal ecart = z(monSaldo).subtract(z(capitalOuvert));
        return ecart.signum() < 0 ? BigDecimal.ZERO : ecart;
    }

    /**
     * Le credit est-il en anomalie ? Meme filtre que la requete SAF
     * ({@code SQL_CREDITS_SANS_ECHEANCIER}).
     *
     * <ul>
     *   <li>vivant (etat {@code D}) avec un solde strictement superieur au seuil ;</li>
     *   <li>et l'un des trois constats : aucune echeance ouverte ; des echeances ouvertes qui ne
     *       portent plus rien ; un plan incomplet deja echu qui laisse plus que le seuil sans
     *       echeance.</li>
     * </ul>
     */
    public static boolean enAnomalie(String indEstado, BigDecimal monSaldo, Integer nbLignes,
                                     Integer nbOuvertes, BigDecimal capitalOuvert, BigDecimal resteOuvert,
                                     Integer nbPrevues, LocalDate derniereEcheance, LocalDate aujourdhui,
                                     BigDecimal seuil) {
        if (!"D".equalsIgnoreCase(indEstado == null ? "" : indEstado.trim())) {
            return false;
        }
        if (monSaldo == null || monSaldo.compareTo(z(seuil)) <= 0) {
            return false;
        }
        if (aucuneEcheanceOuverte(nbOuvertes) || echeancesOuvertesVides(nbOuvertes, resteOuvert)) {
            return true;
        }
        return planEpuise(nbLignes, nbPrevues, derniereEcheance, aujourdhui)
                && capitalSansEcheance(monSaldo, capitalOuvert).compareTo(z(seuil)) > 0;
    }

    /**
     * La famille, dans l'ordre de priorite : une seule par credit. A n'appeler que pour un credit
     * {@link #enAnomalie en anomalie}.
     *
     * <ol>
     *   <li>les recus couvrent tout le capital octroye (au seuil pres) : le credit est paye, c'est
     *       le solde affiche par SAF qui est faux ;</li>
     *   <li>plus aucune echeance ouverte et un plan plus court que prevu : la suite du plan n'a
     *       jamais ete creee ;</li>
     *   <li>plus aucune echeance ouverte et un plan complet : les echeances ont ete fermees sans
     *       que le capital soit paye ;</li>
     *   <li>des echeances ouvertes qui ne portent plus rien ;</li>
     *   <li>sinon, un plan incomplet deja echu.</li>
     * </ol>
     */
    public static String famille(BigDecimal monCredito, BigDecimal capitalPaye, BigDecimal seuil,
                                 Integer nbLignes, Integer nbOuvertes, BigDecimal resteOuvert,
                                 Integer nbPrevues) {
        if (monCredito != null && monCredito.signum() > 0
                && z(capitalPaye).compareTo(monCredito.subtract(z(seuil))) >= 0) {
            return PAYE_NON_SOLDE;
        }
        if (aucuneEcheanceOuverte(nbOuvertes)) {
            return nbPrevues != null && z(nbLignes) < nbPrevues ? PLAN_AMPUTE : ECHEANCES_FERMEES;
        }
        // Les echeances ouvertes vides passent avant le plan epuise : rien n'est appelable du tout.
        return echeancesOuvertesVides(nbOuvertes, resteOuvert) ? ECHEANCES_A_ZERO : PLAN_EPUISE;
    }

    /**
     * Complete une ligne lue dans SAF : volet, famille, et les montants que le journal attend.
     *
     * <p>{@code resteCapital} recoit le capital qu'aucune echeance ne porte, sauf pour un credit
     * paye non solde : rien n'y est du, le montant en cause est le solde affiche
     * ({@code monSaldo}), et l'additionner au « reste du » de l'ecran serait faux.</p>
     *
     * @param resteOuvert capital, interets et frais des echeances ouvertes : il dit si elles
     *                    portent encore quelque chose, et n'est pas conserve
     */
    public static CreditClotureResteDuDto completer(CreditClotureResteDuDto c, BigDecimal resteOuvert,
                                                    BigDecimal seuil) {
        c.setVolet(VOLET_SANS_ECHEANCIER);
        String famille = famille(c.getMonCredito(), c.getCapitalPaye(), seuil, c.getNbLignesPlan(),
                c.getNbEcheances(), resteOuvert, c.getNbEcheancesPrevues());
        c.setFamille(famille);
        BigDecimal sansEcheance = PAYE_NON_SOLDE.equals(famille) ? BigDecimal.ZERO
                : capitalSansEcheance(c.getMonSaldo(), c.getCapitalOuvert());
        c.setResteCapital(sansEcheance);
        c.setResteInterets(BigDecimal.ZERO);
        c.setResteAutres(BigDecimal.ZERO);
        c.setResteTotal(sansEcheance);
        c.setPrelevementPartiel(CreditClotureResteDuRegle.prelevementPartiel(
                c.getPrelevementDu(), c.getPrelevementPaye()));
        // « Recuperable » : le compte couvre le capital sans echeance. Jamais pour un credit paye.
        c.setRecuperableSurCompte(sansEcheance.signum() > 0 && c.getSoldeCompteRemb() != null
                && c.getSoldeCompteRemb().compareTo(sansEcheance) >= 0);
        return c;
    }
}
