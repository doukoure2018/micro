package io.digiservices.ecreditservice.resource;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.service.MembreAnomalieService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * Membres en anomalie (V232, lot 1) : le releve tourne seul chaque matin ; ces deux routes servent
 * a l'essayer et a le relancer. L'ecran de suivi vient au lot 2. Rubrique ANOMALIES_MEMBRES.
 */
@RestController
@RequestMapping("/ecredit/membres-anomalie")
@RequiredArgsConstructor
public class MembreAnomalieResource {

    private final MembreAnomalieService service;

    /** Envoie le courriel au seul demandeur, sans rien enregistrer. {@code depuis} : AAAA-MM-JJ, facultatif. */
    @PostMapping("/essai")
    public ResponseEntity<Response> essai(@NotNull Authentication authentication,
                                          @RequestParam(name = "depuis", required = false) String depuis,
                                          HttpServletRequest request) {
        String message = service.essai(authentication.getName(), depuis);
        return ResponseEntity.ok(getResponse(request, Map.of(), message, OK));
    }

    /** Lance le vrai releve tout de suite (journal et courriel aux destinataires). */
    @PostMapping("/relever")
    public ResponseEntity<Response> relever(@NotNull Authentication authentication, HttpServletRequest request) {
        String message = service.releverMaintenant(authentication.getName());
        return ResponseEntity.ok(getResponse(request, Map.of(), message, OK));
    }
}
