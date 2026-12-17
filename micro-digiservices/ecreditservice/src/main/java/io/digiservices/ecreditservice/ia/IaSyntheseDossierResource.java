package io.digiservices.ecreditservice.ia;

import io.digiservices.ecreditservice.domain.Response;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/** Synthese IA du dossier de credit (V241). Les regles sont dans {@link IaSyntheseDossierService}. */
@RestController
@RequestMapping("/ecredit/ia/synthese")
@RequiredArgsConstructor
public class IaSyntheseDossierResource {

    private final IaSyntheseDossierService service;

    @GetMapping("/{demandeId}")
    public ResponseEntity<Response> derniere(@NotNull Authentication authentication, @PathVariable Long demandeId,
                                             HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, service.derniere(authentication.getName(), demandeId), "Synthèse IA", OK));
    }

    @PostMapping("/{demandeId}/regenerer")
    public ResponseEntity<Response> regenerer(@NotNull Authentication authentication, @PathVariable Long demandeId,
                                              HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, service.regenerer(authentication.getName(), demandeId),
                "Synthèse IA en cours de préparation", OK));
    }
}
