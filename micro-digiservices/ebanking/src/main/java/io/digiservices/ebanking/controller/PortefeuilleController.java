package io.digiservices.ebanking.controller;

import io.digiservices.clients.agri.PageDto;
import io.digiservices.clients.portefeuille.AgenceSafDto;
import io.digiservices.clients.portefeuille.PortefeuilleCreditDto;
import io.digiservices.clients.portefeuille.PortefeuilleEcheanceDto;
import io.digiservices.clients.portefeuille.PortefeuilleIndicateursDto;
import io.digiservices.ebanking.exception.BlogAPIException;
import io.digiservices.ebanking.repository.PortefeuilleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Endpoints internes du suivi du portefeuille credits SAF (phase 1), consommes par
 * ecreditservice via Feign. Lecture seule sur la datasource primary.
 *
 * <p>Ne PAS exposer ces routes au gateway public : la securite metier (roles
 * DA/DR/DE/DG) est portee par ecreditservice.</p>
 */
@RestController
@RequestMapping("/ebanking/portefeuille")
@RequiredArgsConstructor
@Slf4j
public class PortefeuilleController {

    private static final int MAX_PAGE_SIZE = 100;

    /** Membres acceptes en un seul appel de /credits-des-membres. */
    private static final int MEMBRES_MAX = 500;

    private final PortefeuilleRepository repository;
    private final io.digiservices.ebanking.service.SafSanteProbe santeProbe;

    /** Etat des connexions aux bases SAF, base par base, en quelques secondes. */
    @GetMapping("/sante")
    public ResponseEntity<io.digiservices.clients.portefeuille.SanteSafDto> sante() {
        return ResponseEntity.ok(santeProbe.sonder());
    }

    @GetMapping("/agences")
    public ResponseEntity<List<AgenceSafDto>> getAgences() {
        return ResponseEntity.ok(repository.findAgences());
    }

    @GetMapping("/credits")
    public ResponseEntity<PageDto<PortefeuilleCreditDto>> getCredits(
            @RequestParam(name = "codAgencia") String codAgencia,
            @RequestParam(name = "statut", defaultValue = "actifs") String statut,
            @RequestParam(name = "tranche", required = false) String tranche,
            @RequestParam(name = "recherche", required = false) String recherche,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST,
                    "Pagination invalide (page >= 0, 1 <= size <= " + MAX_PAGE_SIZE + ")");
        }
        boolean seulementRetard = switch (statut == null ? "" : statut.trim().toLowerCase()) {
            case "retard" -> true;
            case "", "actifs" -> false;
            default -> throw new BlogAPIException(HttpStatus.BAD_REQUEST,
                    "Le parametre 'statut' doit valoir 'actifs' ou 'retard'");
        };
        int[] bornes = bornesTranche(tranche);
        Integer retardMin = bornes != null ? bornes[0] : null;
        Integer retardMax = bornes != null && bornes[1] > 0 ? bornes[1] : null;
        long total = repository.countCredits(codAgencia, seulementRetard, retardMin, retardMax, recherche);
        List<PortefeuilleCreditDto> content =
                repository.findCredits(codAgencia, seulementRetard, retardMin, retardMax, recherche, page * size, size);
        return ResponseEntity.ok(PageDto.of(content, page, size, total));
    }

    /**
     * Tranches de retard (PAR) : 1-30, 31-60, 61-90, 91-120, 120+ (jours de retard
     * de la plus ancienne echeance impayee). null = pas de filtre de tranche.
     */
    private static int[] bornesTranche(String tranche) {
        if (tranche == null || tranche.isBlank()) return null;
        return switch (tranche.trim()) {
            case "1-30" -> new int[]{1, 30};
            case "31-60" -> new int[]{31, 60};
            case "61-90" -> new int[]{61, 90};
            case "91-120" -> new int[]{91, 120};
            // "120+" devient "120 " via Feign (le '+' est encode en espace) puis "120" apres trim :
            // on accepte toutes les formes, la valeur canonique cote frontend est "plus120"
            case "120+", "+120", "120", "plus120" -> new int[]{121, 0};
            default -> throw new BlogAPIException(HttpStatus.BAD_REQUEST,
                    "Le parametre 'tranche' doit valoir 1-30, 31-60, 61-90, 91-120 ou 120+");
        };
    }

    /** Tous les credits vivants d'un point de service, sans pagination (affectation aux agents, V159). */
    @GetMapping("/credits-complets")
    public ResponseEntity<List<PortefeuilleCreditDto>> getTousCredits(
            @RequestParam(name = "codAgencia") String codAgencia) {
        return ResponseEntity.ok(repository.findTousCredits(codAgencia));
    }

    @GetMapping("/indicateurs")
    public ResponseEntity<PortefeuilleIndicateursDto> getIndicateurs(
            @RequestParam(name = "codAgencia") String codAgencia,
            @RequestParam(name = "statut", defaultValue = "actifs") String statut,
            @RequestParam(name = "tranche", required = false) String tranche,
            @RequestParam(name = "recherche", required = false) String recherche) {
        boolean seulementRetard = "retard".equalsIgnoreCase(statut);
        int[] bornes = bornesTranche(tranche);
        Integer retardMin = bornes != null ? bornes[0] : null;
        Integer retardMax = bornes != null && bornes[1] > 0 ? bornes[1] : null;
        return ResponseEntity.ok(repository.indicateurs(codAgencia, seulementRetard, retardMin, retardMax, recherche));
    }

    // ==================== TT1 (lot 1) : echeances de la periode ====================

    /**
     * Echeances du plan de paiement tombant dans [du, au] sur les codes agence SAF donnes.
     * La securite (perimetre par role) est assuree par ecreditservice, jamais ici.
     */
    @GetMapping("/echeances-periode")
    public ResponseEntity<PageDto<io.digiservices.clients.portefeuille.EcheancePeriodeDto>> getEcheancesPeriode(
            @RequestParam(name = "codes") List<String> codes,
            @RequestParam(name = "du") String du,
            @RequestParam(name = "au") String au,
            @RequestParam(name = "etat", defaultValue = "toutes") String etat,
            @RequestParam(name = "recherche", required = false) String recherche,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "50") int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST,
                    "Pagination invalide (page >= 0, 1 <= size <= " + MAX_PAGE_SIZE + ")");
        }
        java.time.LocalDate[] bornes = bornesPeriode(du, au);
        String etatNorme = etatEcheance(etat);
        long total = repository.countEcheancesPeriode(codes, bornes[0], bornes[1], etatNorme, recherche);
        var content = repository.findEcheancesPeriode(codes, bornes[0], bornes[1], etatNorme, recherche, page * size, size);
        return ResponseEntity.ok(PageDto.of(content, page, size, total));
    }

    /** Synthese TT1 (lot 2) : agregats par code agence SAF. */
    @GetMapping("/echeances-periode/synthese")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.EcheancesSyntheseDto>> getEcheancesPeriodeSynthese(
            @RequestParam(name = "codes") List<String> codes,
            @RequestParam(name = "du") String du,
            @RequestParam(name = "au") String au,
            @RequestParam(name = "etat", defaultValue = "toutes") String etat,
            @RequestParam(name = "recherche", required = false) String recherche) {
        java.time.LocalDate[] bornes = bornesPeriode(du, au);
        return ResponseEntity.ok(repository.syntheseEcheancesParAgence(codes, bornes[0], bornes[1], etatEcheance(etat), recherche));
    }

    @GetMapping("/echeances-periode/indicateurs")
    public ResponseEntity<io.digiservices.clients.portefeuille.EcheancesIndicateursDto> getEcheancesPeriodeIndicateurs(
            @RequestParam(name = "codes") List<String> codes,
            @RequestParam(name = "du") String du,
            @RequestParam(name = "au") String au,
            @RequestParam(name = "etat", defaultValue = "toutes") String etat,
            @RequestParam(name = "recherche", required = false) String recherche) {
        java.time.LocalDate[] bornes = bornesPeriode(du, au);
        return ResponseEntity.ok(repository.indicateursEcheancesPeriode(codes, bornes[0], bornes[1], etatEcheance(etat), recherche));
    }

    /** Periode ISO bornee a 366 jours pour proteger la base SAF. */
    private static java.time.LocalDate[] bornesPeriode(String du, String au) {
        java.time.LocalDate d, a;
        try {
            d = java.time.LocalDate.parse(du);
            a = java.time.LocalDate.parse(au);
        } catch (Exception e) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "Dates attendues au format yyyy-MM-dd");
        }
        if (a.isBefore(d)) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "La date de fin doit etre posterieure a la date de debut");
        }
        if (java.time.temporal.ChronoUnit.DAYS.between(d, a) > 366) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "La periode ne peut pas depasser un an");
        }
        return new java.time.LocalDate[]{d, a};
    }

    private static String etatEcheance(String etat) {
        String e = etat == null ? "toutes" : etat.trim().toLowerCase();
        return switch (e) {
            case "", "toutes" -> "toutes";
            case "reglees", "aechoir", "impayees" -> e;
            default -> throw new BlogAPIException(HttpStatus.BAD_REQUEST,
                    "Le parametre 'etat' doit valoir toutes, reglees, aechoir ou impayees");
        };
    }

    // ==================== Alertes (phase 3) ====================

    /**
     * Credits a solde negatif, lus en PRODUCTION (V177). Reserve a la surveillance DSIG : le
     * depot force lui-meme la cible, la liste des chemins n'a pas a connaitre cet appel.
     */
    /**
     * Un client SAF par son numero de membre, lu dans la base de PRODUCTION (le depot force la
     * cible). 404 quand le numero est inconnu, pour que l'appelant distingue « inconnu » de
     * « SAF indisponible ».
     */
    @GetMapping("/membres/{codCliente}")
    public ResponseEntity<io.digiservices.clients.portefeuille.MembreSafDto> getMembre(
            @PathVariable("codCliente") String codCliente) {
        return repository.findMembre(codCliente)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Les credits d'un membre avec leur comportement de remboursement et le score de confiance
     * calcule sur ces memes credits, en une lecture de la sauvegarde. Un membre sans credit
     * rend une liste vide et un score « nouveau membre », jamais une erreur : c'est une
     * reponse, pas une absence.
     */
    @GetMapping("/membres/{codCliente}/credits")
    public ResponseEntity<io.digiservices.clients.portefeuille.SyntheseCreditsMembreDto> getSyntheseCreditsMembre(
            @PathVariable("codCliente") String codCliente) {
        List<io.digiservices.clients.portefeuille.CreditSyntheseMembreDto> credits =
                repository.findSyntheseCreditsMembre(codCliente);
        List<io.digiservices.ebanking.domain.CreditoDTO> pourScore = credits.stream()
                .map(c -> io.digiservices.ebanking.domain.CreditoDTO.builder()
                        .codEmpresa("00000").codAgencia(c.getCodAgencia()).numCredito(c.getNumCredito())
                        .tipCredito(c.getTipCredito()).codCliente(codCliente)
                        .monCredito(c.getMonCredito()).monSaldo(c.getMonSaldo())
                        .monDesembolsado(c.getMonDesembolsado()).plazoCredito(c.getPlazoCredito())
                        .cantCuotas(c.getCantCuotas()).indEstado(c.getIndEstado())
                        .fecApertura(c.getFecApertura() == null ? null : c.getFecApertura().atStartOfDay())
                        .fecVencimiento(c.getFecVencimiento() == null ? null : c.getFecVencimiento().atStartOfDay())
                        .fecCancelacion(c.getFecCancelacion() == null ? null : c.getFecCancelacion().atStartOfDay())
                        .build())
                .toList();
        io.digiservices.clients.domain.EvaluationRisqueDTO score = convertirScore(
                io.digiservices.ebanking.service.score.ScoreConfiance.surCredits(pourScore, java.time.LocalDateTime.now()));
        java.time.LocalDateTime dateCopie;
        try {
            dateCopie = repository.dateCopieSauvegarde();
        } catch (RuntimeException e) {
            log.warn("[PRE-SAISIE] date de la copie SAF illisible : {}", e.getMessage());
            dateCopie = null;
        }
        return ResponseEntity.ok(new io.digiservices.clients.portefeuille.SyntheseCreditsMembreDto(
                codCliente, dateCopie, credits, score));
    }

    /**
     * Le score voyage entre services sous la forme du module {@code clients} : memes champs,
     * memes noms. Le passage par JSON evite de maintenir deux copies champ par champ.
     */
    private static io.digiservices.clients.domain.EvaluationRisqueDTO convertirScore(
            io.digiservices.ebanking.dto.EvaluationRisqueDTO score) {
        if (score == null) {
            return null;
        }
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper()
                .findAndRegisterModules()
                .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        return mapper.convertValue(score, io.digiservices.clients.domain.EvaluationRisqueDTO.class);
    }

    /** Le membre titulaire d'un credit (PRODUCTION) ; 404 si le credit n'existe pas dans cette agence. */
    @GetMapping("/credits/{codAgencia}/{numCredito}/membre")
    public ResponseEntity<io.digiservices.clients.portefeuille.MembreSafDto> getMembreDuCredit(
            @PathVariable("codAgencia") String codAgencia, @PathVariable("numCredito") Long numCredito) {
        return repository.findMembreDuCredit(codAgencia, numCredito)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** L'etat d'un credit a l'instant, dans la base de PRODUCTION ; 404 si le credit n'existe pas. */
    @GetMapping("/credits/{codAgencia}/{numCredito}/etat")
    public ResponseEntity<io.digiservices.clients.portefeuille.CreditEtatDto> getEtatCredit(
            @PathVariable("codAgencia") String codAgencia, @PathVariable("numCredito") Long numCredito) {
        return repository.findEtatCredit(codAgencia, numCredito)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Les credits SAF d'une liste de membres : la situation des dossiers que digi a fait
     * valider. Lu dans la sauvegarde (le depot force la cible), car on rapproche une
     * delegation entiere et non une operation du matin.
     *
     * <p>Le paquet est plafonne : la liste voyage dans l'adresse de la requete, et une adresse
     * de 24 000 caracteres serait refusee par le serveur sans que l'appelant sache pourquoi.
     * C'est a ecreditservice de decouper, et ce plafond est la pour qu'il le fasse.</p>
     */
    @GetMapping("/credits-des-membres")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.CreditMembreSafDto>> getCreditsDesMembres(
            @RequestParam(name = "membres") List<String> membres) {
        if (membres.size() > MEMBRES_MAX) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST,
                    "Trop de membres en un appel (" + membres.size() + ") : decoupez par paquets de "
                            + MEMBRES_MAX);
        }
        return ResponseEntity.ok(repository.findCreditsDesMembres(membres));
    }

    @GetMapping("/credits-negatifs")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.CreditNegatifDto>> getCreditsNegatifs() {
        return ResponseEntity.ok(repository.findCreditsNegatifs());
    }

    /** Comptes de remboursement mal adosses : lecture de la PRODUCTION, forcee dans le depot. */
    @GetMapping("/comptes-mal-adosses")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.CompteMalAdosseDto>> getComptesMalAdosses() {
        return ResponseEntity.ok(repository.findComptesMalAdosses());
    }

    /**
     * Credits clotures par SAF avec un reste du : lecture de la PRODUCTION, forcee dans le depot.
     * La date de depart est FIXE et le seuil en GNF : tous deux sont des reglages
     * d'ecreditservice, envoyes a chaque appel.
     */
    @GetMapping("/credits-clotures-reste-du")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.CreditClotureResteDuDto>> getCreditsCloturesResteDu(
            @RequestParam("dateDebut") String dateDebut,
            @RequestParam("seuil") java.math.BigDecimal seuil) {
        java.time.LocalDate debut;
        try {
            debut = java.time.LocalDate.parse(dateDebut);
        } catch (java.time.format.DateTimeParseException e) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "dateDebut attendue au format AAAA-MM-JJ");
        }
        if (seuil == null || seuil.signum() < 0) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "seuil attendu positif ou nul");
        }
        return ResponseEntity.ok(repository.findCreditsCloturesResteDu(debut, seuil));
    }

    /**
     * Credits vivants sans echeancier : etat D, solde au-dela du seuil, et plus rien a appeler
     * dans le plan. Lecture de la PRODUCTION, forcee dans le depot.
     */
    @GetMapping("/credits-sans-echeancier")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.CreditClotureResteDuDto>> getCreditsSansEcheancier(
            @RequestParam("seuil") java.math.BigDecimal seuil) {
        if (seuil == null || seuil.signum() < 0) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "seuil attendu positif ou nul");
        }
        return ResponseEntity.ok(repository.findCreditsSansEcheancier(seuil, java.time.LocalDate.now()));
    }

    /**
     * Credits clos dont le capital decaisse n'a pas ete encaisse en totalite, ni d'apres les
     * recus ni d'apres les mouvements. Lecture de la PRODUCTION, forcee dans le depot.
     */
    @GetMapping("/credits-clos-capital-non-encaisse")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.CreditClotureResteDuDto>> getCreditsCapitalNonEncaisse(
            @RequestParam("dateDebut") String dateDebut,
            @RequestParam("ouvertureDebut") String ouvertureDebut,
            @RequestParam("seuil") java.math.BigDecimal seuil) {
        if (seuil == null || seuil.signum() < 0) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "seuil attendu positif ou nul");
        }
        java.time.LocalDate debut;
        java.time.LocalDate ouverture;
        try {
            debut = java.time.LocalDate.parse(dateDebut.trim());
            ouverture = java.time.LocalDate.parse(ouvertureDebut.trim());
        } catch (RuntimeException e) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "dates attendues au format aaaa-mm-jj");
        }
        return ResponseEntity.ok(repository.findCreditsCapitalNonEncaisse(debut, ouverture, seuil));
    }

    /**
     * Le dossier d'un credit cloture avec reste du : echeances ouvertes, recus, derniere
     * operation, prelevement automatique, solde du compte. Lecture de la PRODUCTION.
     */
    @GetMapping("/credits/{codAgencia}/{numCredito}/dossier-cloture")
    public ResponseEntity<io.digiservices.clients.portefeuille.DossierCreditClotureSafDto> getDossierCreditCloture(
            @PathVariable("codAgencia") String codAgencia,
            @PathVariable("numCredito") Long numCredito) {
        return repository.findDossierCreditCloture(codAgencia, numCredito)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Retablissement d'un credit cloture : le compte SAF de digi peut-il ecrire dans
     * PR.PR_CREDITOS en production ? Lecture du catalogue seulement ; {@code ecriture} est absent
     * quand SAF n'a pas repondu.
     */
    @GetMapping("/capacites/retablissement-credit")
    public ResponseEntity<java.util.Map<String, Object>> getCapaciteRetablissementCredit() {
        java.util.Map<String, Object> reponse = new java.util.HashMap<>();
        Boolean ecriture = repository.ecritureCreditosPossible();
        if (ecriture != null) {
            reponse.put("ecriture", ecriture);
        }
        return ResponseEntity.ok(reponse);
    }

    /**
     * Retablit UN credit cloture avec reste du (ecriture dans PR.PR_CREDITOS, PRODUCTION).
     * {@code capitalAttendu} est le capital ouvert que l'utilisateur a vu : SAF refuse s'il a change.
     * Rend {@code lignes} : 1 = ecrit, 0 = refuse par les controles de l'instruction.
     */
    public static final String EN_TETE_CLE_RETABLISSEMENT = "X-Retablissement-Cle";

    /** Cle interne partagee avec ecreditservice ; vide = retablissement eteint. */
    @org.springframework.beans.factory.annotation.Value("${saf.retablissement.cle:}")
    private String cleRetablissement;

    @org.springframework.web.bind.annotation.PostMapping("/credits/{codAgencia}/{numCredito}/retablir")
    public ResponseEntity<java.util.Map<String, Object>> retablirCreditCloture(
            @PathVariable("codAgencia") String codAgencia,
            @PathVariable("numCredito") Long numCredito,
            @RequestParam("capitalAttendu") java.math.BigDecimal capitalAttendu,
            @org.springframework.web.bind.annotation.RequestHeader(name = EN_TETE_CLE_RETABLISSEMENT, required = false) String cle) {
        ResponseEntity<java.util.Map<String, Object>> refus = refusRetablissement(cle, codAgencia, numCredito);
        if (refus != null) {
            return refus;
        }
        int lignes = repository.retablirCreditCloture(codAgencia, numCredito, capitalAttendu);
        return ResponseEntity.ok(java.util.Map.of("lignes", lignes));
    }

    /**
     * La garde des deux ECRITURES du retablissement. /ebanking/portefeuille/** n'exige aucun
     * jeton : elles portent donc leur propre cle. Sans cle configuree sur le serveur, la fonction
     * est eteinte et tout appel est refuse. Rend null quand l'appel est admis.
     */
    private ResponseEntity<java.util.Map<String, Object>> refusRetablissement(String cle, String codAgencia, Long numCredito) {
        if (cleRetablissement == null || cleRetablissement.isBlank()) {
            log.warn("[RETABLISSEMENT] Appel refuse pour {}/{} : fonction eteinte (aucune cle configuree)", codAgencia, numCredito);
            return ResponseEntity.status(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE)
                    .body(java.util.Map.of("message", "Retablissement eteint sur ce serveur"));
        }
        if (cle == null || !java.security.MessageDigest.isEqual(
                cle.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                cleRetablissement.getBytes(java.nio.charset.StandardCharsets.UTF_8))) {
            log.warn("[RETABLISSEMENT] Appel refuse pour {}/{} : cle absente ou fausse", codAgencia, numCredito);
            return ResponseEntity.status(org.springframework.http.HttpStatus.FORBIDDEN)
                    .body(java.util.Map.of("message", "Acces refuse"));
        }
        return null;
    }

    /**
     * Remet a son etat initial UN credit retabli par digi (ecriture dans PR.PR_CREDITOS,
     * PRODUCTION). SAF refuse si le credit, son echeancier ou ses recus ont change depuis.
     */
    @org.springframework.web.bind.annotation.PostMapping("/credits/{codAgencia}/{numCredito}/annuler-retablissement")
    public ResponseEntity<java.util.Map<String, Object>> annulerRetablissement(
            @PathVariable("codAgencia") String codAgencia,
            @PathVariable("numCredito") Long numCredito,
            @RequestParam("etatAvant") String etatAvant,
            @RequestParam("soldeAvant") java.math.BigDecimal soldeAvant,
            @RequestParam("soldeEcrit") java.math.BigDecimal soldeEcrit,
            @RequestParam("nbEcheances") int nbEcheances,
            @RequestParam("capitalOuvert") java.math.BigDecimal capitalOuvert,
            @RequestParam("resteTotal") java.math.BigDecimal resteTotal,
            @RequestParam("nbRecus") int nbRecus,
            @org.springframework.web.bind.annotation.RequestHeader(name = EN_TETE_CLE_RETABLISSEMENT, required = false) String cle) {
        ResponseEntity<java.util.Map<String, Object>> refus = refusRetablissement(cle, codAgencia, numCredito);
        if (refus != null) {
            return refus;
        }
        int lignes = repository.annulerRetablissement(codAgencia, numCredito, etatAvant, soldeAvant, soldeEcrit,
                nbEcheances, capitalOuvert, resteTotal, nbRecus);
        return ResponseEntity.ok(java.util.Map.of("lignes", lignes));
    }

    /** Comptes ouverts hors de l'agence du client : lecture de la PRODUCTION, forcee dans le depot. */
    @GetMapping("/comptes-hors-agence")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.CompteHorsAgenceDto>> getComptesHorsAgence() {
        return ResponseEntity.ok(repository.findComptesHorsAgence());
    }

    /** Date des donnees de la copie de sauvegarde ; la cle est absente si la base ne la laisse pas lire. */
    @GetMapping("/sauvegarde/date-copie")
    public ResponseEntity<java.util.Map<String, String>> getDateCopieSauvegarde() {
        java.time.LocalDateTime d = repository.dateCopieSauvegarde();
        return ResponseEntity.ok(d == null ? java.util.Map.of() : java.util.Map.of("dateCopie", d.toString()));
    }

    /** Personnes physiques creees depuis une date : lecture de la SAUVEGARDE, forcee dans le depot. */
    @GetMapping("/membres-anomalie")
    public ResponseEntity<io.digiservices.clients.portefeuille.MembresAnomalieReleveDto> getMembresAnomalie(
            @RequestParam("depuis") String depuis) {
        java.time.LocalDate jour;
        try {
            jour = java.time.LocalDate.parse(depuis);
        } catch (java.time.format.DateTimeParseException e) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(repository.findMembresAnomalie(jour));
    }

    /** Toutes les personnes physiques d'un point de service SAF, lues dans la SAUVEGARDE : photo du stock d'anomalies. */
    @GetMapping("/membres-anomalie/par-agence")
    public ResponseEntity<io.digiservices.clients.portefeuille.MembresAnomalieReleveDto> getMembresParAgence(
            @RequestParam("code") String code) {
        return ResponseEntity.ok(repository.findMembresParAgence(code));
    }

    /** Les fiches d'une liste de membres, lues dans la SAUVEGARDE : controle d'un lot de corrections a l'import. */
    @org.springframework.web.bind.annotation.PostMapping("/membres-anomalie/par-codes")
    public ResponseEntity<io.digiservices.clients.portefeuille.MembresAnomalieReleveDto> getMembresParCodes(
            @org.springframework.web.bind.annotation.RequestBody java.util.List<String> codes) {
        return ResponseEntity.ok(repository.findMembresParCodes(codes));
    }

    /** Les memes fiches, lues dans la PRODUCTION : verification a la demande depuis l'ecran de suivi. */
    @org.springframework.web.bind.annotation.PostMapping("/membres-anomalie/par-codes/production")
    public ResponseEntity<io.digiservices.clients.portefeuille.MembresAnomalieReleveDto> getMembresParCodesProduction(
            @org.springframework.web.bind.annotation.RequestBody java.util.List<String> codes) {
        return ResponseEntity.ok(repository.findMembresParCodesProduction(codes));
    }

    /** Un compte tel que SAF le porte a l'instant, pour la verification a l'unite ; 404 s'il a disparu. */
    @GetMapping("/comptes/{numCuenta}/hors-agence")
    public ResponseEntity<io.digiservices.clients.portefeuille.CompteHorsAgenceDto> getCompteHorsAgence(
            @PathVariable("numCuenta") String numCuenta) {
        return repository.findCompteHorsAgence(numCuenta)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Le dossier d'un credit mal adosse : le compte saisi tel qu'il est reellement, et les
     * comptes du client qui conviendraient. Lecture de la PRODUCTION, forcee dans le depot.
     */
    @GetMapping("/credits/{codAgencia}/{numCredito}/dossier-compte")
    public ResponseEntity<io.digiservices.clients.portefeuille.DossierCompteSafDto> getDossierCompte(
            @PathVariable("codAgencia") String codAgencia,
            @PathVariable("numCredito") Long numCredito) {
        return repository.findDossierCompte(codAgencia, numCredito)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** La filiere agricole de chaque credit vivant d'un point de service. */
    @GetMapping("/filieres")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.FiliereCreditDto>> getFilieres(
            @RequestParam("codAgencia") String codAgencia) {
        return ResponseEntity.ok(repository.findFilieresPointService(codAgencia));
    }

    /** Octrois d'une periode, par point de service : la production de credit de la semaine. */
    @GetMapping("/octrois")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.OctroiSemaineDto>> getOctrois(
            @RequestParam("debut") @org.springframework.format.annotation.DateTimeFormat(iso =
                    org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate debut,
            @RequestParam("fin") @org.springframework.format.annotation.DateTimeFormat(iso =
                    org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate fin) {
        if (debut == null || fin == null || !debut.isBefore(fin)) {
            return ResponseEntity.badRequest().build();
        }
        return ResponseEntity.ok(repository.findOctrois(debut, fin));
    }

    @GetMapping("/echeances-avenir")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.EcheanceAvenirDto>> getEcheancesAvenir(
            @RequestParam(name = "joursAvant", defaultValue = "3") int joursAvant) {
        if (joursAvant < 0 || joursAvant > 30) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "joursAvant doit etre entre 0 et 30");
        }
        return ResponseEntity.ok(repository.findEcheancesAvenir(joursAvant));
    }

    @GetMapping("/nouveaux-impayes")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.NouvelImpayeDto>> getNouveauxImpayes(
            @RequestParam(name = "depuisJours", defaultValue = "1") int depuisJours) {
        if (depuisJours < 1 || depuisJours > 31) {
            throw new BlogAPIException(HttpStatus.BAD_REQUEST, "depuisJours doit etre entre 1 et 31");
        }
        return ResponseEntity.ok(repository.findNouveauxImpayes(depuisJours));
    }

    /** Controles SAF du rapport mensuel des indicateurs, tout le reseau (V167). */
    @GetMapping("/controles-mensuels")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.ControleMensuelDto>> getControlesMensuels(
            @RequestParam("annee") int annee, @RequestParam("mois") int mois) {
        return ResponseEntity.ok(repository.controlesMensuels(annee, mois));
    }

    @GetMapping("/indicateurs-reseau")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.IndicateursAgenceDto>> getIndicateursReseau() {
        return ResponseEntity.ok(repository.indicateursReseau());
    }

    /** Idem par type de credit, credits en cours seulement (portefeuille a risque, lot 2). */
    @GetMapping("/indicateurs-reseau-produit")
    public ResponseEntity<List<io.digiservices.clients.portefeuille.IndicateursProduitAgenceDto>> getIndicateursReseauParProduit() {
        return ResponseEntity.ok(repository.indicateursReseauParProduit());
    }

    /**
     * Reconstitution du plan : le credit, son plan entier et ses remboursements. Lecture seule de
     * la PRODUCTION ; l'habilitation est portee par ecreditservice.
     */
    @GetMapping("/credits/{codAgencia}/{numCredito}/plan-reconstitution")
    public ResponseEntity<io.digiservices.clients.portefeuille.PlanCreditSafDto> getPlanCredit(
            @PathVariable("codAgencia") String codAgencia,
            @PathVariable("numCredito") Long numCredito) {
        return ResponseEntity.ok(repository.findPlanCredit(codAgencia, numCredito));
    }

    @GetMapping("/credits/{codAgencia}/{numCredito}/echeancier")
    public ResponseEntity<List<PortefeuilleEcheanceDto>> getEcheancier(
            @PathVariable("codAgencia") String codAgencia,
            @PathVariable("numCredito") Long numCredito) {
        return ResponseEntity.ok(repository.findEcheancier(codAgencia, numCredito));
    }
}
