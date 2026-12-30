package io.digiservices.ecreditservice.resource;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.dto.SimulationCreditRequest;
import io.digiservices.ecreditservice.service.SimulateurCreditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * Simulateur de crédit : aucune lecture de dossier, aucune écriture. Les calculs sont faits ici,
 * le navigateur n'a aucune formule.
 */
@RestController
@RequestMapping("/ecredit/simulateur")
@RequiredArgsConstructor
public class SimulateurCreditResource {

    private final SimulateurCreditService service;

    /** Produits ouverts au simulateur et listes de choix de l'écran. */
    @GetMapping("/referentiel")
    public ResponseEntity<Response> referentiel(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, service.referentiel(authentication.getName()),
                "Référentiel du simulateur de crédit", OK));
    }

    /** Combien le membre remboursera : l'échéancier complet. */
    @PostMapping("/echeancier")
    public ResponseEntity<Response> echeancier(@NotNull Authentication authentication,
                                               @RequestBody SimulationCreditRequest simulation,
                                               HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request,
                Map.of("simulation", service.simuler(authentication.getName(), simulation)),
                "Simulation calculée", OK));
    }

    /** Combien le membre peut emprunter, d'après ce qu'il peut payer par échéance. */
    @PostMapping("/capacite")
    public ResponseEntity<Response> capacite(@NotNull Authentication authentication,
                                             @RequestBody SimulationCreditRequest simulation,
                                             HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request,
                Map.of("simulation", service.capacite(authentication.getName(), simulation)),
                "Montant maximal calculé", OK));
    }

    @PostMapping("/export")
    public ResponseEntity<byte[]> exporter(@NotNull Authentication authentication,
                                           @RequestBody SimulationCreditRequest simulation) {
        byte[] contenu = service.exporter(authentication.getName(), simulation);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDispositionFormData("attachment", "Simulation_credit_" + LocalDate.now() + ".xlsx");
        headers.setCacheControl("must-revalidate, post-check=0, pre-check=0");
        headers.setContentLength(contenu.length);
        return ResponseEntity.ok().headers(headers).body(contenu);
    }
}
