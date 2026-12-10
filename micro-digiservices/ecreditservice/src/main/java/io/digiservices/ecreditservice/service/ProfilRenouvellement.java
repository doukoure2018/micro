package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditSyntheseMembreDto;
import io.digiservices.ecreditservice.dto.PreSaisieDtos;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Profil;

import java.util.Comparator;
import java.util.List;

/**
 * La regle du renouvellement, ecrite une fois et cote serveur.
 *
 * <p>Jusqu'au 10/12/2026 le navigateur decidait seul : « un credit a solde nul = un credit
 * solde », sans regarder l'etat SAF. Un credit annule le jour de l'octroi, ou transfere vers
 * une autre agence, comptait comme un credit rembourse, et le rang s'en trouvait faux.</p>
 *
 * <ul>
 *   <li>Exclus du rang : annules, transferes, jamais decaisses.</li>
 *   <li>Soldes : etat C, ou solde nul sans echeance impayee.</li>
 *   <li>En cours : tout le reste (solde positif, contentieux, apure).</li>
 * </ul>
 *
 * <p>Statut Renouvellement des qu'un credit solde ou en cours existe ; rang = credits soldes
 * + credits en cours + 1. Un membre avec un credit en cours n'est pas un nouveau client, et
 * son credit en cours est signale a part pour que le DA le voie.</p>
 */
public final class ProfilRenouvellement {

    private ProfilRenouvellement() {
    }

    public static Profil calculer(List<CreditSyntheseMembreDto> credits) {
        List<CreditSyntheseMembreDto> tous = credits == null ? List.of() : credits;
        List<CreditSyntheseMembreDto> comptes = tous.stream()
                .filter(c -> !c.isExcluDuRang())
                .sorted(Comparator.comparing(CreditSyntheseMembreDto::getFecApertura,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        int exclus = tous.size() - comptes.size();

        List<CreditSyntheseMembreDto> soldes = comptes.stream().filter(CreditSyntheseMembreDto::isSolde).toList();
        List<CreditSyntheseMembreDto> enCours = comptes.stream().filter(c -> !c.isSolde()).toList();

        int anterieurs = soldes.size() + enCours.size();
        boolean renouvellement = anterieurs > 0;
        CreditSyntheseMembreDto creditEnCours = enCours.isEmpty() ? null : enCours.get(0);
        CreditSyntheseMembreDto dernierSolde = soldes.isEmpty() ? null : soldes.get(0);

        String message;
        if (!renouvellement) {
            message = exclus == 0 ? "Aucun crédit SAF antérieur : nouveau client"
                    : exclus + " crédit(s) annulé(s) ou transféré(s), aucun crédit vécu : nouveau client";
        } else if (creditEnCours != null) {
            message = soldes.size() + " crédit(s) soldé(s) et un crédit encore en cours (n° "
                    + creditEnCours.getNumCredito() + ", " + creditEnCours.getSituation().toLowerCase() + ")";
        } else {
            message = soldes.size() + " crédit(s) soldé(s), aucun en cours : renouvellement de rang " + (anterieurs + 1);
        }

        return Profil.builder()
                .statutCredit(renouvellement ? PreSaisieDtos.RENOUVELLEMENT : PreSaisieDtos.NOUVEAU)
                .rangCredit(anterieurs + 1)
                .nbCreditsSoldes(soldes.size())
                .nbCreditsEnCours(enCours.size())
                .nbCreditsExclus(exclus)
                .creditEnCours(creditEnCours)
                .dernierCreditSolde(dernierSolde)
                .message(message)
                .build();
    }
}
