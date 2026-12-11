package io.digiservices.ecreditservice.resource;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.service.CorrectionLotService;
import io.digiservices.ecreditservice.utils.CorrectionLotExcelUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * Les lots de corrections (V230) : l'import du DA, la liste de l'agent, le suivi de la
 * hierarchie. Toutes les regles sont dans {@link CorrectionLotService}.
 */
@RestController
@RequestMapping("/ecredit/corrections/lots")
@RequiredArgsConstructor
public class CorrectionLotResource {

    private final CorrectionLotService service;
    private final io.digiservices.ecreditservice.service.CorrectionScoreDaService scores;

    // ==================== Le DA ====================

    @GetMapping("/mon-lot")
    public ResponseEntity<Response> monLot(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("monLot", service.monLot(authentication.getName())), "Lot en cours", OK));
    }

    /** Lit le fichier et rend le compte rendu, sans rien enregistrer. */
    @PostMapping(value = "/analyser", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Response> analyser(@NotNull Authentication authentication, @RequestParam("file") MultipartFile file,
                                             HttpServletRequest request) {
        try (InputStream flux = file.getInputStream()) {
            CorrectionLotService.Rapport rapport = service.analyser(authentication.getName(), file.getOriginalFilename(), flux);
            Map<String, Object> corps = new LinkedHashMap<>();
            corps.put("nomFichier", rapport.nomFichier());
            corps.put("nbLignes", rapport.nbLignes());
            corps.put("nbDoublons", rapport.nbDoublons());
            corps.put("acceptees", rapport.acceptees());
            corps.put("refusees", rapport.refusees());
            corps.put("plafond", rapport.plafond());
            corps.put("blocage", rapport.blocage());
            corps.put("importable", rapport.importable());
            corps.put("nbConformes", rapport.nbConformes());
            corps.put("controleSaf", rapport.controleSaf());
            corps.put("avertissement", rapport.avertissement());
            return ResponseEntity.ok(getResponse(request, Map.of("rapport", corps),
                    rapport.acceptees().size() + " fiche(s) acceptée(s), " + rapport.refusees().size() + " refusée(s)", OK));
        } catch (IOException e) {
            throw new ApiException("Fichier illisible");
        }
    }

    /** Confirme l'import : cree le lot, repartit les fiches, fait partir le compteur de jours. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<Response> importer(@NotNull Authentication authentication, @RequestParam("file") MultipartFile file,
                                             HttpServletRequest request) {
        try (InputStream flux = file.getInputStream()) {
            Map<String, Object> r = service.importer(authentication.getName(), file.getOriginalFilename(), flux);
            return ResponseEntity.ok(getResponse(request, Map.of("import", r),
                    "Lot créé : " + r.get("nbFiches") + " fiche(s) réparties dans les points de service", OK));
        } catch (IOException e) {
            throw new ApiException("Fichier illisible");
        }
    }

    @GetMapping("/{lotId}/fiches")
    public ResponseEntity<Response> fiches(@NotNull Authentication authentication, @PathVariable("lotId") Long lotId,
                                           HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("fiches", service.fichesDuLot(authentication.getName(), lotId)),
                "Fiches du lot", OK));
    }

    @PutMapping("/fiches/{ficheId}/ecarter")
    public ResponseEntity<Response> ecarter(@NotNull Authentication authentication, @PathVariable("ficheId") Long ficheId,
                                            @RequestBody Map<String, Object> corps, HttpServletRequest request) {
        service.ecarter(authentication.getName(), ficheId,
                corps.get("motif") == null ? null : String.valueOf(corps.get("motif")),
                corps.get("commentaire") == null ? null : String.valueOf(corps.get("commentaire")));
        return ResponseEntity.ok(getResponse(request, Map.of("ecartee", true), "Fiche écartée du lot", OK));
    }

    // ==================== L'agent ====================

    @GetMapping("/a-faire")
    public ResponseEntity<Response> aFaire(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("aFaire", service.aFaire(authentication.getName())),
                "Corrections à faire", OK));
    }

    // ==================== Le suivi ====================

    @GetMapping("/suivi")
    public ResponseEntity<Response> suivi(@NotNull Authentication authentication,
                                          @RequestParam(value = "delegationId", required = false) Long delegationId,
                                          @RequestParam(value = "agenceId", required = false) Long agenceId,
                                          @RequestParam(value = "tous", defaultValue = "false") boolean tous,
                                          HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request,
                Map.of("suivi", service.suivi(authentication.getName(), delegationId, agenceId, tous)), "Suivi des corrections", OK));
    }

    @GetMapping("/suivi/export")
    public ResponseEntity<byte[]> exporter(@NotNull Authentication authentication,
                                           @RequestParam(value = "delegationId", required = false) Long delegationId,
                                           @RequestParam(value = "agenceId", required = false) Long agenceId,
                                           @RequestParam(value = "tous", defaultValue = "false") boolean tous) throws IOException {
        Map<String, Object> suivi = service.suivi(authentication.getName(), delegationId, agenceId, tous);
        String niveau = switch (String.valueOf(suivi.get("niveau"))) {
            case "PS" -> "agence " + suivi.get("agence") + ", par point de service";
            case "AGENCE" -> "délégation, par agence";
            default -> "réseau, par délégation";
        };
        byte[] classeur = CorrectionLotExcelUtils.classeur(suivi,
                "Suivi des lots de corrections au " + LocalDate.now() + " — " + niveau);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"suivi_corrections_" + LocalDate.now() + ".xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(classeur);
    }

    @GetMapping("/points-de-service/{codePs}")
    public ResponseEntity<Response> pointDeService(@NotNull Authentication authentication, @PathVariable("codePs") String codePs,
                                                   HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request,
                Map.of("pointDeService", service.pointDeService(authentication.getName(), codePs)), "Point de service", OK));
    }

    /** DSIG : repasse les fiches « a corriger » des lots ouverts au controle SAF ; sans {@code appliquer}, compte seulement. */
    @PostMapping("/controle-saf")
    public ResponseEntity<Response> controleSaf(@NotNull Authentication authentication,
                                                @RequestParam(name = "appliquer", defaultValue = "false") boolean appliquer,
                                                HttpServletRequest request) {
        Map<String, Object> bilan = service.controlerLesLotsOuverts(authentication.getName(), appliquer);
        return ResponseEntity.ok(getResponse(request, Map.of("bilan", bilan), String.valueOf(bilan.get("resume")), OK));
    }

    /** DSIG : relance la photo SAF du stock (si absente aujourd'hui) et le calcul du score des DA. */
    @PostMapping("/score-da/recalculer")
    public ResponseEntity<Response> recalculerScoreDa(@NotNull Authentication authentication, HttpServletRequest request) {
        Map<String, Object> bilan = scores.recalculer(authentication.getName());
        return ResponseEntity.ok(getResponse(request, Map.of("bilan", bilan), String.valueOf(bilan.get("resume")), OK));
    }

    @GetMapping("/parametres")
    public ResponseEntity<Response> parametres(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("parametres", service.parametres(authentication.getName())), "Paliers", OK));
    }

    @PutMapping("/parametres")
    public ResponseEntity<Response> regler(@NotNull Authentication authentication, @RequestBody Map<String, Object> corps,
                                           HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request,
                Map.of("parametres", service.reglerParametres(authentication.getName(), corps)), "Paliers enregistrés", OK));
    }
}
