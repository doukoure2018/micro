package io.digiservices.ecreditservice.resource;

import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.service.ReconstitutionPlanEcritureService;
import io.digiservices.ecreditservice.service.ReconstitutionPlanListeService;
import io.digiservices.ecreditservice.service.ReconstitutionPlanService;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

/**
 * Reconstitution du plan de paiement d'un credit de SAF : l'apercu (lot 1, sans ecriture), la
 * demande, la validation par une seconde personne et le retour a l'etat initial (lot 2, ecriture
 * dans SAF, eteinte sans la cle), et la liste de travail (lot 3). L'habilitation (equipe
 * operationnelle de la DSIG) est verifiee par le service a chaque appel.
 */
@RestController
@RequestMapping("/ecredit/reconstitution-plan")
@RequiredArgsConstructor
public class ReconstitutionPlanResource {

    private final ReconstitutionPlanService service;
    private final ReconstitutionPlanEcritureService ecriture;
    private final ReconstitutionPlanListeService listeDeTravail;

    /** Le corps des demandes d'ecriture : chaque adresse n'en lit que ses champs. */
    public record Saisie(String agence, Long credit, String motif, Long numeroConfirme) {
    }

    @GetMapping("/droits")
    public ResponseEntity<Response> droits(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("droits", ecriture.droits(authentication.getName())),
                "Droits sur la reconstitution du plan", OK));
    }

    /** Ce que le compte SAF de digi peut faire sur PR.PR_PLAN_PAGOS (lecture du catalogue). */
    @GetMapping("/capacites")
    public ResponseEntity<Response> capacites(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("capacites", ecriture.capacites(authentication.getName())),
                "Capacités du compte SAF de digi", OK));
    }

    @GetMapping("/journal")
    public ResponseEntity<Response> journal(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("journal", ecriture.journal(authentication.getName())),
                "Journal des reconstitutions", OK));
    }

    // ---- lot 3 : la liste de travail

    /** Les credits vivants sans echeancier, avec le verdict du controle et la derniere demande. */
    @GetMapping("/liste")
    public ResponseEntity<Response> liste(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("liste", listeDeTravail.liste(authentication.getName())),
                "Liste de travail de la reconstitution", OK));
    }

    /** Relance le controle de toute la liste, en tache de fond. Lecture de SAF seulement. */
    @PostMapping("/liste/controler")
    public ResponseEntity<Response> controler(@NotNull Authentication authentication, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("controle", listeDeTravail.lancer(authentication.getName())),
                "Contrôle de la liste lancé", OK));
    }

    @PostMapping("/liste/ecarter")
    public ResponseEntity<Response> ecarter(@NotNull Authentication authentication, @RequestBody Saisie saisie,
                                            HttpServletRequest request) {
        listeDeTravail.ecarter(authentication.getName(), saisie.agence(), saisie.credit(), saisie.motif());
        return ResponseEntity.ok(getResponse(request, Map.of(), "Crédit écarté de la liste de travail", OK));
    }

    @PostMapping("/liste/remettre")
    public ResponseEntity<Response> remettre(@NotNull Authentication authentication, @RequestBody Saisie saisie,
                                             HttpServletRequest request) {
        listeDeTravail.remettre(authentication.getName(), saisie.agence(), saisie.credit());
        return ResponseEntity.ok(getResponse(request, Map.of(), "Crédit remis dans la liste de travail", OK));
    }

    /** La demande : rien n'est ecrit dans SAF. */
    @PostMapping("/demandes")
    public ResponseEntity<Response> demander(@NotNull Authentication authentication, @RequestBody Saisie saisie,
                                             HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("demande",
                        ecriture.demander(authentication.getName(), saisie.agence(), saisie.credit(), saisie.motif())),
                "Demande enregistrée : une seconde personne de l'équipe doit la valider", OK));
    }

    /** La validation par une seconde personne : c'est elle qui declenche l'ecriture dans SAF. */
    @PostMapping("/demandes/{id}/valider")
    public ResponseEntity<Response> valider(@NotNull Authentication authentication, @PathVariable("id") Long id,
                                            @RequestBody Saisie saisie, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("demande",
                        ecriture.valider(authentication.getName(), id, saisie.numeroConfirme())),
                "Plan reconstitué dans SAF et relu", OK));
    }

    @PostMapping("/demandes/{id}/refuser")
    public ResponseEntity<Response> refuser(@NotNull Authentication authentication, @PathVariable("id") Long id,
                                            @RequestBody Saisie saisie, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("demande",
                        ecriture.refuser(authentication.getName(), id, saisie.motif())),
                "Demande écartée : rien n'a été écrit dans SAF", OK));
    }

    /** Le retour a l'etat initial d'une reconstitution effectuee. */
    @PostMapping("/demandes/{id}/annuler")
    public ResponseEntity<Response> annuler(@NotNull Authentication authentication, @PathVariable("id") Long id,
                                            @RequestBody Saisie saisie, HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request, Map.of("demande",
                        ecriture.annuler(authentication.getName(), id, saisie.motif(), saisie.numeroConfirme())),
                "Plan remis à son état initial dans SAF et relu", OK));
    }

    @GetMapping("/apercu")
    public ResponseEntity<Response> apercu(@NotNull Authentication authentication,
                                           @RequestParam("agence") String agence,
                                           @RequestParam("credit") Long credit,
                                           HttpServletRequest request) {
        return ResponseEntity.ok(getResponse(request,
                Map.of("apercu", service.apercu(authentication.getName(), agence, credit)),
                "Aperçu de la reconstitution, rien n'est écrit dans SAF", OK));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exporter(@NotNull Authentication authentication,
                                           @RequestParam("agence") String agence,
                                           @RequestParam("credit") Long credit) {
        byte[] contenu = service.exporter(authentication.getName(), agence, credit);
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
