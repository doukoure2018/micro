package io.digiservices.ebanking.controller;

import io.digiservices.clients.portefeuille.PlanCreditEcritureDto;
import io.digiservices.clients.portefeuille.PlanCreditEcritureResultat;
import io.digiservices.ebanking.repository.PlanCreditEcritureRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Reconstitution du plan d'un credit, lot 2 : l'ECRITURE dans PR.PR_PLAN_PAGOS (PRODUCTION).
 *
 * <p>/ebanking/portefeuille/** n'exige aucun jeton : l'ecriture porte donc sa propre cle, distincte
 * de celle du retablissement pour que l'une s'allume sans l'autre. Sans cle configuree sur le
 * serveur, la fonction est eteinte et tout appel est refuse. L'habilitation de la personne, la
 * demande et la validation par une seconde personne sont portees par ecreditservice.</p>
 */
@RestController
@RequestMapping("/ebanking/portefeuille")
@RequiredArgsConstructor
@Slf4j
public class PlanCreditEcritureController {

    public static final String EN_TETE_CLE = "X-Reconstitution-Cle";

    private final PlanCreditEcritureRepository repository;

    /** Cle interne partagee avec ecreditservice ; vide = ecriture eteinte. */
    @Value("${saf.reconstitution.cle:}")
    private String cle;

    /**
     * Les droits du compte SAF de digi sur PR.PR_PLAN_PAGOS, et l'etat de l'interrupteur. Lecture
     * du catalogue seulement ; les droits sont absents quand SAF n'a pas repondu.
     */
    @GetMapping("/capacites/reconstitution-plan")
    public ResponseEntity<Map<String, Object>> capacite() {
        Map<String, Object> reponse = new java.util.LinkedHashMap<>(repository.droits());
        reponse.put("actif", cle != null && !cle.isBlank());
        return ResponseEntity.ok(reponse);
    }

    /** Ecrit le plan d'UN credit, ou le remet a son etat initial. Un refus n'a rien modifie. */
    @PostMapping("/credits/{codAgencia}/{numCredito}/reconstituer-plan")
    public ResponseEntity<?> ecrire(@PathVariable("codAgencia") String codAgencia,
                                    @PathVariable("numCredito") Long numCredito,
                                    @RequestBody PlanCreditEcritureDto ecriture,
                                    @RequestHeader(name = EN_TETE_CLE, required = false) String cleRecue) {
        if (cle == null || cle.isBlank()) {
            log.warn("[RECONSTITUTION] Appel refuse pour {}/{} : fonction eteinte (aucune cle configuree)", codAgencia, numCredito);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "Reconstitution eteinte sur ce serveur"));
        }
        if (cleRecue == null || !MessageDigest.isEqual(cleRecue.getBytes(StandardCharsets.UTF_8),
                cle.getBytes(StandardCharsets.UTF_8))) {
            log.warn("[RECONSTITUTION] Appel refuse pour {}/{} : cle absente ou fausse", codAgencia, numCredito);
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", "Acces refuse"));
        }
        if (ecriture == null || ecriture.getCodAgencia() == null || ecriture.getNumCredito() == null
                || !codAgencia.trim().equals(ecriture.getCodAgencia().trim())
                || !numCredito.equals(ecriture.getNumCredito())) {
            return ResponseEntity.ok(PlanCreditEcritureResultat.refuse("La demande ne porte pas sur le crédit de l'adresse"));
        }
        return ResponseEntity.ok(repository.ecrire(ecriture));
    }
}
