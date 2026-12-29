package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.AnnonceDemandee;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.DepotOuvert;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.Retouche;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * Dépôt et mise en ligne des versions de l'application mobile. Réservé à l'administrateur :
 * ce qui est mis en ligne ici s'installe sur les téléphones de tout le réseau.
 *
 * <p>Le préfixe n'est pas {@code /ecredit/mobile} : celui-là est la voie des téléphones.</p>
 */
@RestController
@RequestMapping("/ecredit/application-mobile")
@RequiredArgsConstructor
public class MobileVersionResource {

    private final MobileVersionService service;
    private final UserClient userClient;
    private final MobileParcService parc;

    @GetMapping("/versions")
    public ResponseEntity<Response> lister(@NotNull Authentication authentication, HttpServletRequest request) {
        exigerAdministrateur(authentication);
        return ResponseEntity.ok(getResponse(request, Map.of("versions", service.lister()),
                "Versions de l'application mobile", OK));
    }

    /** Ouvre un dépôt ; le fichier suit par morceaux. */
    @PostMapping("/versions")
    public ResponseEntity<Response> ouvrir(@NotNull Authentication authentication,
                                           @RequestBody DepotOuvert depot, HttpServletRequest request) {
        Long id = service.ouvrir(depot, nom(exigerAdministrateur(authentication)));
        return ResponseEntity.ok(getResponse(request,
                Map.of("id", id, "morceauMax", MobileVersionService.MORCEAU_MAX), "Dépôt ouvert", OK));
    }

    /** Un morceau du fichier, corps brut. La réponse dit toujours où en est le serveur. */
    @PutMapping(value = "/versions/{id}/morceaux", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<Response> recevoir(@NotNull Authentication authentication,
                                             @PathVariable Long id, @RequestParam long position,
                                             HttpServletRequest request) throws IOException {
        exigerAdministrateur(authentication);
        long recu = service.recevoir(id, position, request.getInputStream());
        return ResponseEntity.ok(getResponse(request, Map.of("recu", recu), "Morceau reçu", OK));
    }

    @PostMapping("/versions/{id}/cloture")
    public ResponseEntity<Response> clore(@NotNull Authentication authentication,
                                          @PathVariable Long id, HttpServletRequest request) {
        exigerAdministrateur(authentication);
        return ResponseEntity.ok(getResponse(request, Map.of("version", service.clore(id)),
                "APK déposé et vérifié", OK));
    }

    @PostMapping("/versions/{id}/mise-en-ligne")
    public ResponseEntity<Response> mettreEnLigne(@NotNull Authentication authentication,
                                                  @PathVariable Long id, HttpServletRequest request) {
        String par = nom(exigerAdministrateur(authentication));
        return ResponseEntity.ok(getResponse(request, Map.of("version", service.mettreEnLigne(id, par)),
                "Version mise en ligne", OK));
    }

    @PostMapping("/versions/{id}/retrait")
    public ResponseEntity<Response> retirer(@NotNull Authentication authentication,
                                            @PathVariable Long id, HttpServletRequest request) {
        exigerAdministrateur(authentication);
        service.retirer(id);
        return ResponseEntity.ok(getResponse(request, Map.of("id", id), "Version retirée de la page publique", OK));
    }

    @PutMapping("/versions/{id}")
    public ResponseEntity<Response> retoucher(@NotNull Authentication authentication, @PathVariable Long id,
                                              @RequestBody Retouche retouche, HttpServletRequest request) {
        exigerAdministrateur(authentication);
        return ResponseEntity.ok(getResponse(request, Map.of("version", service.retoucher(id, retouche)),
                "Version mise à jour", OK));
    }

    @DeleteMapping("/versions/{id}")
    public ResponseEntity<Response> supprimer(@NotNull Authentication authentication,
                                              @PathVariable Long id, HttpServletRequest request) {
        exigerAdministrateur(authentication);
        service.supprimer(id);
        return ResponseEntity.ok(getResponse(request, Map.of("id", id), "Version supprimée", OK));
    }

    /** Qui a quelle version : le parc des téléphones, compte par compte. */
    @GetMapping("/parc")
    public ResponseEntity<Response> parc(@NotNull Authentication authentication, HttpServletRequest request) {
        exigerAdministrateur(authentication);
        return ResponseEntity.ok(getResponse(request, Map.of("parc", parc.parc()),
                "Parc de l'application mobile", OK));
    }

    /** Annonce la version en ligne : notification dans l'application, SMS en option. */
    @PostMapping("/versions/{id}/annonce")
    public ResponseEntity<Response> annoncer(@NotNull Authentication authentication, @PathVariable Long id,
                                             @RequestBody(required = false) AnnonceDemandee demande,
                                             HttpServletRequest request) {
        String par = nom(exigerAdministrateur(authentication));
        boolean avecSms = demande != null && Boolean.TRUE.equals(demande.sms());
        return ResponseEntity.ok(getResponse(request, Map.of("annonce", parc.annoncer(id, avecSms, par)),
                "Version annoncée", OK));
    }

    private User exigerAdministrateur(Authentication authentication) {
        User user = userClient.getUserByUuid(authentication.getName());
        if (user == null || !"SUPER_ADMIN".equals(user.getRole())) {
            throw new ApiException("La diffusion de l'application mobile est réservée à l'administrateur");
        }
        return user;
    }

    private static String nom(User user) {
        return user.getFirstName() + " " + user.getLastName();
    }
}
