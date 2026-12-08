package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.MembreAnomalieDto;
import io.digiservices.clients.portefeuille.MembresAnomalieReleveDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.OuverteAgence;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bouton « Vérifier dans SAF » de l'écran des membres en anomalie (V234).
 *
 * <p>Le relevé du matin lit la SAUVEGARDE : une fiche corrigée aujourd'hui ne quitte la liste
 * que demain, et l'agence qui vient de corriger ne peut pas s'en assurer. Ce service relit dans
 * la PRODUCTION les fiches encore ouvertes du périmètre du compte, avec les mêmes règles que le
 * relevé, et ferme tout de suite celles qui sont devenues conformes.</p>
 *
 * <p>Ce qu'il ne fait pas : il n'ouvre aucune ligne (c'est le relevé qui découvre les nouveaux
 * membres), et il ne ferme pas un membre que la production ne rend pas — c'est un cas à
 * regarder, pas une correction. Digi n'écrit jamais dans SAF.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MembreAnomalieVerificationService {

    private final EbankingPortefeuilleClient portefeuilleClient;
    private final MembreAnomalieRepository repository;
    private final MembreAnomalieService releve;
    private final MembreAnomalieSuiviService suivi;
    private final HabilitationService habilitations;
    private final DonneesSafService donneesSaf;
    private final UserClient userClient;

    /** Ce que la vérification a constaté, pour l'écran. */
    public record Resultat(int verifiees, int corrigees, int toujoursEnAnomalie, int introuvables,
                           String dateLecture, String message) {
    }

    /** Toutes les fiches ouvertes du périmètre du compte. */
    public Resultat verifierTout(String uuid) {
        return verifier(uuid, null);
    }

    /** Une seule fiche ; {@code id} hors périmètre ou déjà fermée = refus. */
    public Resultat verifierUne(String uuid, Long id) {
        return verifier(uuid, id);
    }

    private Resultat verifier(String uuid, Long id) {
        // L'Audit garde l'écran en lecture : il ne ferme rien, même par constat.
        if (!habilitations.peutUneDe(uuid, HabilitationService.ANOMALIES_MEMBRES,
                HabilitationService.ANOMALIES_MEMBRES_SUIVI)) {
            throw new ApiException("La vérification dans SAF est réservée aux porteurs du suivi des membres en anomalie");
        }
        MembreAnomalieSuiviService.Portee portee = suivi.portee(uuid);
        List<OuverteAgence> cibles = repository.ouvertesAvecAgence().stream()
                .filter(o -> portee.couvre(o.codAgence()))
                .filter(o -> id == null || id.equals(o.id()))
                .toList();
        if (cibles.isEmpty()) {
            if (id != null) {
                throw new ApiException("Fiche introuvable, déjà corrigée ou hors de votre périmètre");
            }
            return new Resultat(0, 0, 0, 0, null, "Aucune fiche en anomalie à vérifier dans votre périmètre.");
        }
        if (donneesSaf.productionFermee()) {
            throw new ApiException("SAF production est fermée (clôture de la journée) : réessayez après la réouverture. Rien n'a été modifié.");
        }

        MembresAnomalieReleveDto lu;
        try {
            lu = portefeuilleClient.getMembresParCodesProduction(
                    cibles.stream().map(o -> o.codCliente().trim()).toList());
        } catch (Exception e) {
            throw new ApiException("SAF production n'a pas répondu : la vérification n'a rien changé. " + e.getMessage());
        }
        LocalDateTime lecture = lu != null && lu.getDateCopie() != null
                ? LocalDateTime.parse(lu.getDateCopie()) : LocalDateTime.now();
        Map<String, MembreAnomalieDto> parCode = new HashMap<>();
        if (lu != null && lu.getMembres() != null) {
            for (MembreAnomalieDto m : lu.getMembres()) {
                if (m.getCodCliente() != null) {
                    parCode.putIfAbsent(m.getCodCliente().trim(), m);
                }
            }
        }

        String par = auteur(uuid);
        int corrigees = 0;
        int toujours = 0;
        int introuvables = 0;
        for (OuverteAgence o : cibles) {
            MembreAnomalieDto m = parCode.get(o.codCliente().trim());
            if (m == null) {
                introuvables++;
                continue;
            }
            List<String> defauts = releve.anomaliesDe(m);
            if (defauts.isEmpty()) {
                corrigees += repository.cloreApresVerification(o.id(), lecture, par);
            } else {
                repository.marquerVerifiee(o.id(), String.join(",", defauts), par);
                toujours++;
            }
        }
        log.info("[MEMBRES EN ANOMALIE] Verification en production par {} : {} fiche(s), {} corrigee(s), {} toujours en anomalie, {} introuvable(s)",
                par, cibles.size(), corrigees, toujours, introuvables);
        return new Resultat(cibles.size(), corrigees, toujours, introuvables, lecture.toString(),
                message(cibles.size(), corrigees, toujours, introuvables));
    }

    static String message(int verifiees, int corrigees, int toujours, int introuvables) {
        StringBuilder sb = new StringBuilder();
        sb.append(verifiees).append(" fiche(s) relue(s) dans SAF production : ");
        sb.append(corrigees).append(" corrigée(s) et retirée(s) de la liste, ");
        sb.append(toujours).append(" toujours en anomalie");
        if (introuvables > 0) {
            sb.append(", ").append(introuvables).append(" introuvable(s) dans SAF (laissée(s) en l'état)");
        }
        return sb.append('.').toString();
    }

    private String auteur(String uuid) {
        try {
            User u = userClient.getUserByUuid(uuid);
            if (u != null) {
                String nom = ((u.getFirstName() == null ? "" : u.getFirstName()) + " "
                        + (u.getLastName() == null ? "" : u.getLastName())).trim();
                String r = (nom.isEmpty() ? (u.getUsername() == null ? uuid : u.getUsername()) : nom)
                        + " (" + u.getUserId() + ")";
                return r.length() > 150 ? r.substring(0, 150) : r;
            }
        } catch (Exception e) {
            log.debug("Auteur de la verification non resolu : {}", e.getMessage());
        }
        return uuid;
    }
}
