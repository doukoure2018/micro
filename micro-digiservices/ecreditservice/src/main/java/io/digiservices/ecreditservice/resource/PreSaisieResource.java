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
        return ResponseEntity.ok(getResponse(request, Map.of("dossier", service.assembler(authentication.getName(), numeroMembre)),
                "Dossier de pré-saisie du membre", OK));
    }

    /**
     * Lecture DA d'un dossier : d'ou vient la demande (dossier d'origine), ce qui a change,
     * credit SAF en cours et score a la saisie, motif d'un deverrouillage de l'identite.
     */
    @GetMapping("/dossiers/{demandeId}/renouvellement")
    public ResponseEntity<Response> renouvellement(@NotNull Authentication authentication,
                                                   @PathVariable("demandeId") Long demandeId,
                                                   HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("renouvellement", service.renouvellement(demandeId)),
                "Origine et reprise du dossier", OK));
    }

    /**
     * Cle secondaire : l'agent n'a sous les yeux que le contrat du credit precedent. Agence SAF +
     * numero de credit retrouvent le membre en production, puis le meme dossier est assemble.
     * 404 si le credit n'existe pas dans cette agence.
     */
    @GetMapping("/par-credit/{codAgencia}/{numCredito}")
    public ResponseEntity<Response> parCredit(@NotNull Authentication authentication,
                                              @PathVariable("codAgencia") String codAgencia,
                                              @PathVariable("numCredito") Long numCredito,
                                              HttpServletRequest request) {
        return service.membreDuCredit(codAgencia, numCredito)
                .map(numero -> ResponseEntity.ok(getResponse(request,
                        Map.of("numeroMembre", numero, "dossier", service.assembler(authentication.getName(), numero)),
                        "Dossier de pré-saisie du membre titulaire du crédit", OK)))
                .orElseGet(() -> ResponseEntity.status(org.springframework.http.HttpStatus.NOT_FOUND)
                        .body(getResponse(request, Map.of(),
                                "Aucun crédit n° " + numCredito + " dans l'agence SAF " + codAgencia,
                                org.springframework.http.HttpStatus.NOT_FOUND)));
    }
}
