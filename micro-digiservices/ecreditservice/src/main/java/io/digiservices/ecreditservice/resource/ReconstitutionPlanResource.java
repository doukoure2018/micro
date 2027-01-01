package io.digiservices.ecreditservice.resource;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.service.ReconstitutionPlanService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * Reconstitution du plan de paiement d'un credit de SAF, lot 1 : l'apercu, sans ecriture.
 * L'habilitation (equipe operationnelle de la DSIG) est verifiee par le service a chaque appel.
 */
@RestController
@RequestMapping("/ecredit/reconstitution-plan")
@RequiredArgsConstructor
public class ReconstitutionPlanResource {

    private final ReconstitutionPlanService service;

    @GetMapping("/droits")
    public ResponseEntity<Response> droits(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("droits", service.droits(authentication.getName())),
                "Droits sur la reconstitution du plan", OK));
    }

    @GetMapping("/apercu")
    public ResponseEntity<Response> apercu(@NotNull Authentication authentication,
                                           @RequestParam("agence") String agence,
                                           @RequestParam("credit") Long credit,
                                           @RequestParam(name = "echeances", required = false) String echeances,
                                           HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request,
                Map.of("apercu", service.apercu(authentication.getName(), agence, credit, echeances)),
                "Aperçu de la reconstitution, rien n'est écrit dans SAF", OK));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exporter(@NotNull Authentication authentication,
                                           @RequestParam("agence") String agence,
                                           @RequestParam("credit") Long credit,
                                           @RequestParam(name = "echeances", required = false) String echeances) {
        byte[] contenu = service.exporter(authentication.getName(), agence, credit, echeances);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDispositionFormData("attachment",
                "Reconstitution_plan_" + agence.trim() + "_" + credit + "_" + LocalDate.now() + ".xlsx");
        headers.setCacheControl("must-revalidate, post-check=0, pre-check=0");
        headers.setContentLength(contenu.length);
        return ResponseEntity.ok().headers(headers).body(contenu);
    }
}
