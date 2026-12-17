package io.digiservices.clients.portefeuille;

import io.digiservices.clients.portefeuille.SimulationRetablissementDto.ControleDto;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * La regle du retablissement d'un credit cloture avec reste du, a un seul endroit.
 *
 * <p>Elle ne lit que le dossier SAF du credit et ne fait aucun appel : la simulation (lot 1) et,
 * plus tard, l'ecriture rejouent exactement les memes controles.</p>
 *
 * <ul>
 *   <li>le credit doit etre cloture (C) avec un solde nul ;</li>
 *   <li>au moins une echeance ouverte doit porter un reste du, en capital OU en interets :
 *       un credit aux seuls interets ouverts est retabli avec un solde nul ;</li>
 *   <li>le capital ouvert ne peut pas depasser le montant octroye ;</li>
 *   <li>un credit suivant (refinancement probable) bloque le retablissement par defaut.</li>
 * </ul>
 */
public final class RetablissementCreditCloture {

    public static final String ETAT_CLOTURE = "C";
    public static final String ETAT_RETABLI = "D";

    public static final String CTRL_ETAT = "ETAT";
    public static final String CTRL_RESTE = "RESTE_DU";
    public static final String CTRL_PLAFOND = "PLAFOND";
    public static final String CTRL_REFINANCEMENT = "REFINANCEMENT";

    private RetablissementCreditCloture() {
    }

    /** La simulation du retablissement pour ce dossier ; {@code dossier} ne doit pas etre null. */
    public static SimulationRetablissementDto simuler(DossierCreditClotureSafDto dossier) {
        BigDecimal capital = BigDecimal.ZERO;
        BigDecimal interets = BigDecimal.ZERO;
        BigDecimal autres = BigDecimal.ZERO;
        int nb = 0;
        if (dossier.getEcheancesOuvertes() != null) {
            for (DossierCreditClotureSafDto.EcheanceDto e : dossier.getEcheancesOuvertes()) {
                nb++;
                capital = capital.add(zero(e.getSalPrincipal()));
                interets = interets.add(zero(e.getSalInt()));
                autres = autres.add(zero(e.getSalComision())).add(zero(e.getSalPoliza()));
            }
        }
        BigDecimal total = capital.add(interets).add(autres);
        BigDecimal solde = zero(dossier.getMonSaldo());
        String etat = dossier.getIndEstado() == null ? "" : dossier.getIndEstado().trim();

        List<ControleDto> controles = new ArrayList<>();
        boolean etatOk = ETAT_CLOTURE.equalsIgnoreCase(etat) && solde.signum() == 0;
        controles.add(controle(CTRL_ETAT, "Crédit clôturé avec un solde nul", etatOk,
                "État " + (etat.isEmpty() ? "inconnu" : etat) + ", solde " + gnf(solde)));

        boolean resteOk = nb > 0 && total.signum() > 0;
        controles.add(controle(CTRL_RESTE, "Au moins une échéance ouverte avec un reste dû", resteOk,
                nb + " échéance(s) ouverte(s) : capital " + gnf(capital) + ", intérêts " + gnf(interets)
                        + (autres.signum() != 0 ? ", autres " + gnf(autres) : "")));

        BigDecimal octroye = dossier.getMonCredito();
        boolean plafondOk = octroye == null || capital.compareTo(octroye) <= 0;
        controles.add(controle(CTRL_PLAFOND, "Capital ouvert inférieur ou égal au montant octroyé", plafondOk,
                "Capital ouvert " + gnf(capital) + " pour " + (octroye == null ? "un montant octroyé inconnu"
                        : gnf(octroye) + " octroyés")));

        boolean refinance = dossier.getCreditSuivant() != null;
        controles.add(controle(CTRL_REFINANCEMENT, "Aucun crédit suivant pour ce membre", !refinance,
                refinance ? "Crédit suivant n° " + dossier.getCreditSuivant() + " : la dette a peut-être été reprise"
                        : "Aucun crédit suivant détecté"));

        boolean eligible = etatOk && resteOk && plafondOk;
        String motif = null;
        if (!etatOk) {
            motif = "Le crédit n'est plus clôturé avec un solde nul : il a changé dans SAF depuis l'alerte.";
        } else if (!resteOk) {
            motif = "Plus rien n'est dû sur l'échéancier : le crédit est bien clôturé.";
        } else if (!plafondOk) {
            motif = "Le capital des échéances ouvertes dépasse le montant octroyé : échéancier à faire vérifier dans SAF.";
        } else if (refinance) {
            motif = "Un crédit suivant existe : rétablir celui-ci pourrait faire porter deux fois la même dette.";
        }

        BigDecimal compte = dossier.getSoldeCompteRemb();
        return SimulationRetablissementDto.builder()
                .eligible(eligible)
                .bloqueRefinancement(eligible && refinance)
                .motifRefus(motif)
                .etatAvant(etat.isEmpty() ? null : etat)
                .soldeAvant(dossier.getMonSaldo())
                .dateClotureAvant(dossier.getFecCancelacion())
                .etatApres(eligible ? ETAT_RETABLI : null)
                .soldeApres(eligible ? capital : null)
                .nbEcheances(nb)
                .capitalOuvert(capital).interetsOuverts(interets).autresOuverts(autres).resteTotal(total)
                .interetsSeuls(resteOk && capital.signum() == 0)
                .soldeCompteRemb(compte)
                .compteCouvreLeReste(compte != null && total.signum() > 0 && compte.compareTo(total) >= 0)
                .creditSuivant(dossier.getCreditSuivant())
                .controles(controles)
                .build();
    }

    private static ControleDto controle(String code, String libelle, boolean passe, String constat) {
        return ControleDto.builder().code(code).libelle(libelle).passe(passe).constat(constat).build();
    }

    private static BigDecimal zero(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String gnf(BigDecimal v) {
        DecimalFormatSymbols s = new DecimalFormatSymbols(Locale.ROOT);
        s.setGroupingSeparator(' ');
        return new DecimalFormat("#,##0", s).format(v) + " GNF";
    }
}
