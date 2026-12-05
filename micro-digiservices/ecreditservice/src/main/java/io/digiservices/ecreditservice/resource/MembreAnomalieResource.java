package io.digiservices.ecreditservice.resource;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.service.MembreAnomalieService;
import io.digiservices.ecreditservice.service.MembreAnomalieSuiviService;
import io.digiservices.ecreditservice.service.MembreAnomalieSuiviService.Filtres;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * Membres en anomalie. Le releve tourne seul chaque matin (V232) ; {@code /essai} et
 * {@code /relever} servent a l'essayer et a le relancer (rubrique ANOMALIES_MEMBRES). L'ecran de
 * suivi et son export (V233, lot 2) sont bornes au perimetre du compte par le service.
 */
@RestController
@RequestMapping("/ecredit/membres-anomalie")
@RequiredArgsConstructor
public class MembreAnomalieResource {

    private final MembreAnomalieService service;
    private final MembreAnomalieSuiviService suivi;

    /** L'ecran : tuiles et syntheses sur tout le perimetre du compte, liste selon les filtres. */
    @GetMapping
    public ResponseEntity<Response> situation(@NotNull Authentication authentication,
                                              @RequestParam(name = "etat", required = false) String etat,
                                              @RequestParam(name = "agence", required = false) String agence,
                                              @RequestParam(name = "creePar", required = false) String creePar,
                                              @RequestParam(name = "anomalie", required = false) String anomalie,
                                              @RequestParam(name = "recherche", required = false) String recherche,
                                              @RequestParam(name = "tout", defaultValue = "false") boolean tout,
                                              HttpServletRequest request) {
        Filtres f = new Filtres(etat, agence, creePar, anomalie, recherche, tout);
        return ResponseEntity.ok(getResponse(request,
                Map.of("situation", suivi.situation(authentication.getName(), f)),
                "Membres en anomalie", OK));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exporter(@NotNull Authentication authentication,
                                           @RequestParam(name = "etat", required = false) String etat,
                                           @RequestParam(name = "agence", required = false) String agence,
                                           @RequestParam(name = "creePar", required = false) String creePar,
                                           @RequestParam(name = "anomalie", required = false) String anomalie,
                                           @RequestParam(name = "recherche", required = false) String recherche,
                                           @RequestParam(name = "tout", defaultValue = "false") boolean tout) {
        byte[] contenu = suivi.exporter(authentication.getName(),
                new Filtres(etat, agence, creePar, anomalie, recherche, tout));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDispositionFormData("attachment", "Membres_en_anomalie_" + LocalDate.now() + ".xlsx");
        headers.setCacheControl("must-revalidate, post-check=0, pre-check=0");
        headers.setContentLength(contenu.length);
        return ResponseEntity.ok().headers(headers).body(contenu);
    }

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
