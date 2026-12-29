package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.clients.UserClient;
import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.InstallationDeclaree;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * Le téléphone déclare la version qu'il a d'installée, à chaque ouverture. Sur la voie des
 * téléphones ({@code /ecredit/mobile}), et sans rapport avec les notifications : un agent qui
 * les refuse n'a pas de jeton d'appareil, mais il a bien une application à tenir à jour.
 */
@RestController
@RequestMapping("/ecredit/mobile/installation")
@RequiredArgsConstructor
public class MobileInstallationResource {

    private final MobileParcService parc;
    private final UserClient userClient;

    @PostMapping
    public ResponseEntity<Response> declarer(@NotNull Authentication authentication,
                                             @RequestBody InstallationDeclaree installation,
                                             HttpServletRequest request) {
        var user = userClient.getUserByUuid(authentication.getName());
        if (user == null) {
            throw new ApiException("Utilisateur non identifié");
        }
        parc.declarer(user.getUserId(), installation);
        return ResponseEntity.ok(getResponse(request, Map.of(), "Installation déclarée", OK));
    }
}
