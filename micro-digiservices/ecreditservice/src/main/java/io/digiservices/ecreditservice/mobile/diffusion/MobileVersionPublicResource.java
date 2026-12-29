package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.VersionVue;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * La page de téléchargement de l'application mobile, côté serveur. PUBLIC (préfixe
 * {@code /ecredit/public/**}, sans jeton) : un agent qui installe l'application pour la
 * première fois n'est pas connecté à la plateforme sur son téléphone. L'APK ne contient aucun
 * secret et ne sert à rien sans compte.
 */
@RestController
@RequestMapping("/ecredit/public/application-mobile")
@RequiredArgsConstructor
public class MobileVersionPublicResource {

    private static final MediaType APK = MediaType.parseMediaType("application/vnd.android.package-archive");

    private final MobileVersionService service;

    /** La version en ligne, ou {@code disponible = false} s'il n'y en a pas. */
    @GetMapping
    public ResponseEntity<Response> version(HttpServletRequest request) {
        Map<String, Object> donnees = new HashMap<>();
        var version = service.publique();
        donnees.put("disponible", version.isPresent());
        version.ifPresent(v -> donnees.put("version", v));
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(getResponse(request, donnees, "Application mobile Digi-CRG", OK));
    }

    /**
     * Le fichier. Les téléchargements partiels (en-tête {@code Range}) sont servis par Spring :
     * sur un réseau mobile qui coupe, le navigateur reprend où il s'était arrêté au lieu de
     * tout recommencer. Seule la première demande est comptée, pas les reprises.
     */
    @GetMapping("/apk")
    public ResponseEntity<Resource> telecharger(@RequestHeader(value = HttpHeaders.RANGE, required = false) String plage) {
        Optional<VersionVue> enLigne = service.enLigne();
        if (enLigne.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        VersionVue version = enLigne.get();
        if (plage == null || plage.strip().startsWith("bytes=0-")) {
            service.compterTelechargement(version.id());
        }
        return ResponseEntity.ok()
                .contentType(APK)
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("digi-crg-" + version.versionNom() + ".apk").build().toString())
                .eTag("\"" + version.sha256() + "\"")
                .cacheControl(CacheControl.noCache())
                .body(new FileSystemResource(service.fichier(version.id())));
    }
}
