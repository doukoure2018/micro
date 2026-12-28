package io.digiservices.ecreditservice.resource;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository.Filtres;
import io.digiservices.ecreditservice.service.CreditClotureResteDuService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * La page « Crédits clôturés avec reste dû » (V240). Jumelle de {@link CompteMalAdosseResource}.
 *
 * <p>Lecture ouverte a la rubrique des credits negatifs et au groupe Audit ; l'ecriture (prise en
 * charge, verification) a la seule rubrique des credits negatifs. Le controle est fait par le
 * service a chaque appel.</p>
 */
@RestController
@RequestMapping("/ecredit/credits-clotures-reste-du")
@RequiredArgsConstructor
@Slf4j
public class CreditClotureResteDuResource {

    private final CreditClotureResteDuService service;
    private final io.digiservices.ecreditservice.service.CreditClotureRetablissementService retablissements;

    /** La situation. Par defaut la liste ne montre que les cas a traiter ; les compteurs, tout. */
    @GetMapping
    public ResponseEntity<Response> situation(@NotNull Authentication authentication,
                                              @RequestParam(name = "volet", required = false) String volet,
                                              @RequestParam(name = "famille", required = false) String famille,
                                              @RequestParam(name = "agence", required = false) String agence,
                                              @RequestParam(name = "saisiPar", required = false) String saisiPar,
                                              @RequestParam(name = "recherche", required = false) String recherche,
                                              @RequestParam(name = "recuperables", defaultValue = "false") boolean recuperables,
                                              @RequestParam(name = "inclureCorriges", defaultValue = "false") boolean inclureCorriges,
                                              @RequestParam(name = "tout", defaultValue = "false") boolean tout,
                                              HttpServletRequest request) {
        Filtres f = new Filtres(volet, famille, agence, saisiPar, recherche, recuperables, inclureCorriges, tout);
        return ResponseEntity.ok(getResponse(request,
                Map.of("situation", service.situation(authentication.getName(), f)),
                "Crédits clôturés avec reste dû", OK));
    }

    /** Prise en charge, ou retour a « a traiter » : digi note qui s'en occupe, il ne regularise pas SAF. */
    @PostMapping("/{id}/suivi")
    public ResponseEntity<Response> suivi(@NotNull Authentication authentication,
                                          @PathVariable("id") Long id,
                                          @RequestParam(name = "traite", defaultValue = "true") boolean traite,
                                          @RequestParam(name = "commentaire", required = false) String commentaire,
                                          HttpServletRequest request) {
        String message = service.marquerTraite(authentication.getName(), id, commentaire, traite);
        return ResponseEntity.ok(getResponse(request, Map.of(), message, OK));
    }

    /** Confronte UNE anomalie a la production, tout de suite. */
    @PostMapping("/{id}/verifier")
    public ResponseEntity<Response> verifier(@NotNull Authentication authentication,
                                             @PathVariable("id") Long id,
                                             HttpServletRequest request) {
        var v = service.verifier(authentication.getName(), id);
        return ResponseEntity.ok(getResponse(request, Map.of("verification", v), v.explication(), OK));
    }

    /** Confronte a la production toutes les anomalies prises en charge et encore ouvertes. */
    @PostMapping("/verifier-prises-en-charge")
    public ResponseEntity<Response> verifierPrisesEnCharge(@NotNull Authentication authentication,
                                                           HttpServletRequest request) {
        var resultats = service.verifierPrisesEnCharge(authentication.getName());
        long fermees = resultats.stream().filter(v -> v.ferme()).count();
        String message = resultats.isEmpty()
                ? "Aucune anomalie prise en charge à vérifier"
                : resultats.size() + " crédit(s) confronté(s) à SAF, " + fermees + " régularisé(s)";
        return ResponseEntity.ok(getResponse(request, Map.of("verifications", resultats), message, OK));
    }

    /**
     * Le dossier d'un credit en regard de SAF : echeances ouvertes, recus, derniere operation,
     * prelevement automatique et solde du compte de remboursement.
     */
    @GetMapping("/{id}/dossier")
    public ResponseEntity<Response> dossier(@NotNull Authentication authentication,
                                            @PathVariable("id") Long id,
                                            HttpServletRequest request) {
        var dossier = service.dossier(authentication.getName(), id);
        String volet = service.volet(id);
        if (!io.digiservices.clients.portefeuille.CreditClotureResteDuDto.VOLET_CLOTURE.equals(volet)) {
            // Le retablissement rouvre un credit clos qui garde des echeances ouvertes : un credit
            // vivant n'a rien a retablir, et un credit clos au plan solde n'a pas d'echeance a rouvrir.
            return ResponseEntity.ok(getResponse(request, Map.of("dossier", dossier, "volet", volet),
                    "Dossier SAF du credit", OK));
        }
        return ResponseEntity.ok(getResponse(request,
                Map.of("dossier", dossier, "volet", volet,
                        "retablissement", service.simulerRetablissement(dossier),
                        "droitsRetablissement", retablissements.droits(authentication.getName(),
                                dossier.getCodAgencia(), dossier.getNumCredito())),
                "Dossier SAF du credit", OK));
    }

    /**
     * Retablit ce credit dans SAF (V242) : solde = capital des echeances ouvertes, etat C -> D.
     * Reserve a l'administrateur, eteint tant que la cle interne n'est pas configuree.
     */
    @PostMapping("/{id}/retablir")
    public ResponseEntity<Response> retablir(@NotNull Authentication authentication,
                                             @PathVariable("id") Long id,
                                             @RequestParam(name = "motif", required = false) String motifParam,
                                             @RequestParam(name = "numeroConfirme", required = false) Long numeroParam,
                                             @RequestParam(name = "leverRefinancement", defaultValue = "false") boolean leverParam,
                                             @RequestBody(required = false) Map<String, Object> corps,
                                             HttpServletRequest request) {
        // Le motif voyage dans le corps : en parametre d'adresse, un accent (« dû ») arrivait a
        // Tomcat en octet brut et la requete etait rejetee avant le controleur (17/12/2026).
        String motif = texteDuCorps(corps, "motif", motifParam);
        Long numeroConfirme = nombreDuCorps(corps, "numeroConfirme", numeroParam);
        boolean leverRefinancement = corps != null && corps.get("leverRefinancement") != null
                ? Boolean.parseBoolean(String.valueOf(corps.get("leverRefinancement"))) : leverParam;
        var ligne = retablissements.retablir(authentication.getName(), id, motif, numeroConfirme, leverRefinancement);
        return ResponseEntity.ok(getResponse(request, Map.of("retablissement", ligne),
                "Crédit " + ligne.numCredito() + " rétabli dans SAF", OK));
    }

    /** Le journal des retablissements, du plus recent au plus ancien. */
    @GetMapping("/retablissements")
    public ResponseEntity<Response> retablissements(@NotNull Authentication authentication,
                                                    HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, retablissements.journal(authentication.getName()),
                "Journal des retablissements", OK));
    }

    /** Remet un credit retabli a son etat initial ; refuse si le credit a change depuis. */
    @PostMapping("/retablissements/{retablissementId}/annuler")
    public ResponseEntity<Response> annulerRetablissement(@NotNull Authentication authentication,
                                                          @PathVariable("retablissementId") Long retablissementId,
                                                          @RequestParam(name = "motif", required = false) String motifParam,
                                                          @RequestParam(name = "numeroConfirme", required = false) Long numeroParam,
                                                          @RequestBody(required = false) Map<String, Object> corps,
                                                          HttpServletRequest request) {
        String motif = texteDuCorps(corps, "motif", motifParam);
        Long numeroConfirme = nombreDuCorps(corps, "numeroConfirme", numeroParam);
        var ligne = retablissements.annuler(authentication.getName(), retablissementId, motif, numeroConfirme);
        return ResponseEntity.ok(getResponse(request, Map.of("retablissement", ligne),
                "Crédit " + ligne.numCredito() + " remis à son état initial dans SAF", OK));
    }

    private static String texteDuCorps(Map<String, Object> corps, String cle, String defaut) {
        Object v = corps == null ? null : corps.get(cle);
        return v == null ? defaut : String.valueOf(v);
    }

    private static Long nombreDuCorps(Map<String, Object> corps, String cle, Long defaut) {
        Object v = corps == null ? null : corps.get(cle);
        if (v == null) {
            return defaut;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.valueOf(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @GetMapping("/retablissements/export")
    public ResponseEntity<byte[]> exporterRetablissements(@NotNull Authentication authentication) {
        byte[] contenu = io.digiservices.ecreditservice.utils.CreditClotureRetablissementExcelUtils
                .classeur(retablissements.lignesDuJournal(authentication.getName()));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDispositionFormData("attachment", "Retablissements_credits_" + LocalDate.now() + ".xlsx");
        headers.setContentLength(contenu.length);
        return ResponseEntity.ok().headers(headers).body(contenu);
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exporter(@NotNull Authentication authentication,
                                           @RequestParam(name = "volet", required = false) String volet,
                                           @RequestParam(name = "famille", required = false) String famille,
                                           @RequestParam(name = "agence", required = false) String agence,
                                           @RequestParam(name = "saisiPar", required = false) String saisiPar,
                                           @RequestParam(name = "recherche", required = false) String recherche,
                                           @RequestParam(name = "recuperables", defaultValue = "false") boolean recuperables,
                                           @RequestParam(name = "inclureCorriges", defaultValue = "false") boolean inclureCorriges,
                                           @RequestParam(name = "tout", defaultValue = "false") boolean tout) {
        Filtres f = new Filtres(volet, famille, agence, saisiPar, recherche, recuperables, inclureCorriges, tout);
        byte[] contenu = service.exporter(authentication.getName(), f);
        String voletDemande = volet == null ? "" : volet.trim();
        String nom = (io.digiservices.clients.portefeuille.CreditClotureResteDuDto.VOLET_SANS_ECHEANCIER
                .equalsIgnoreCase(voletDemande) ? "Credits_vivants_sans_echeancier_"
                : io.digiservices.clients.portefeuille.CreditClotureResteDuDto.VOLET_CAPITAL_NON_ENCAISSE
                .equalsIgnoreCase(voletDemande) ? "Credits_clos_capital_non_encaisse_"
                : "Credits_clotures_reste_du_") + LocalDate.now() + ".xlsx";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDispositionFormData("attachment", nom);
        headers.setCacheControl("must-revalidate, post-check=0, pre-check=0");
        headers.setContentLength(contenu.length);
        return ResponseEntity.ok().headers(headers).body(contenu);
    }
}
