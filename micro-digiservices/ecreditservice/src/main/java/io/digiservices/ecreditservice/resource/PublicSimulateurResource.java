package io.digiservices.ecreditservice.resource;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.dto.SimulationPubliqueRequest;
import io.digiservices.ecreditservice.service.LimiteAppelsPublics;
import io.digiservices.ecreditservice.service.SimulateurCreditService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

/**
 * Simulateur de crédit de la page publique (sans authentification).
 * Le préfixe /ecredit/public/** est déjà en permitAll (gateway + resource server).
 *
 * <p>Aucune donnée personnelle n'est demandée ni gardée ; rien n'est lu ni écrit, ni dans SAF ni
 * dans la base de digi.</p>
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/ecredit/public/simulateur")
public class PublicSimulateurResource {

    private final SimulateurCreditService service;
    private final LimiteAppelsPublics limite;

    /** Les types de crédit proposés, avec leur taux, leurs frais et leur durée maximale. */
    @GetMapping("/produits")
    public ResponseEntity<Response> produits(HttpServletRequest request) {
        if (!limite.admet(adresse(request))) {
            return tropDAppels(request);
        }
        return ResponseEntity.ok(getResponse(request, service.referentielPublic(),
                "Types de crédit proposés à la simulation", OK));
    }

    /** L'échéancier, les frais retenus et ce que le client reçoit. */
    @PostMapping("/echeancier")
    public ResponseEntity<Response> echeancier(@RequestBody SimulationPubliqueRequest simulation,
                                               HttpServletRequest request) {
        if (!limite.admet(adresse(request))) {
            return tropDAppels(request);
        }
        return ResponseEntity.ok(getResponse(request,
                Map.of("simulation", service.simulerPublic(simulation)), "Simulation calculée", OK));
    }

    private static ResponseEntity<Response> tropDAppels(HttpServletRequest request) {
        return ResponseEntity.status(TOO_MANY_REQUESTS).body(getResponse(request, Map.of(),
                "Trop de simulations en peu de temps. Réessayez dans une minute.", TOO_MANY_REQUESTS));
    }

    private static String adresse(HttpServletRequest request) {
        String transmise = request.getHeader("X-Forwarded-For");
        return StringUtils.hasText(transmise) ? transmise.split(",")[0].trim() : request.getRemoteAddr();
    }
}
