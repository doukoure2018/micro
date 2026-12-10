package io.digiservices.ecreditservice.resource;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.service.PreSaisieService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * Le dossier de pre-saisie d'une demande de credit, appele par le formulaire a la sortie du
 * champ N° membre : membre SAF, credits et score, verdict Nouveau / Renouvellement, demande
 * de reference avec ses garanties, anti-doublon. Un seul appel a la place de quatre.
 */
@RestController
@RequestMapping("/ecredit/demandes/pre-saisie")
@RequiredArgsConstructor
public class PreSaisieResource {

    private final PreSaisieService service;

    @GetMapping("/{numeroMembre}")
    public ResponseEntity<Response> dossier(@NotNull Authentication authentication,
                                            @PathVariable("numeroMembre") String numeroMembre,
                                            HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("dossier", service.assembler(numeroMembre)),
                "Dossier de pré-saisie du membre", OK));
    }
}
