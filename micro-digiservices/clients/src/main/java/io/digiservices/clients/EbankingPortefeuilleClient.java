package io.digiservices.clients;

import io.digiservices.clients.agri.PageDto;
import io.digiservices.clients.portefeuille.AgenceSafDto;
import io.digiservices.clients.portefeuille.PortefeuilleCreditDto;
import io.digiservices.clients.portefeuille.PortefeuilleEcheanceDto;
import io.digiservices.clients.portefeuille.PortefeuilleIndicateursDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * Client Feign du module de suivi du portefeuille credits SAF
 * ({@code /ebanking/portefeuille/**}, lecture seule, datasource primary).
 */
@FeignClient(name = "EBANKING", contextId = "ebankingPortefeuilleClient")
public interface EbankingPortefeuilleClient {

    @GetMapping("/ebanking/portefeuille/agences")
    List<AgenceSafDto> getAgences();

    /** Sonde de sante des bases SAF (connexion directe courte, message SQL Server exact). */
    @GetMapping("/ebanking/portefeuille/sante")
    io.digiservices.clients.portefeuille.SanteSafDto getSanteSaf();

    @GetMapping("/ebanking/portefeuille/credits")
    PageDto<PortefeuilleCreditDto> getCredits(
            @RequestParam(value = "codAgencia") String codAgencia,
            @RequestParam(value = "statut", defaultValue = "actifs") String statut,
            @RequestParam(value = "tranche", required = false) String tranche,
            @RequestParam(value = "recherche", required = false) String recherche,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size);

    /** Tous les credits vivants d'un point de service, sans pagination (affectation aux agents, V159). */
    @GetMapping("/ebanking/portefeuille/credits-complets")
    List<PortefeuilleCreditDto> getTousCredits(@RequestParam(value = "codAgencia") String codAgencia);

    /**
     * Les credits SAF d'un paquet de membres (au plus 500 par appel : la liste voyage dans
     * l'adresse). Sert a la situation des credits octroyes par digi.
     */
    @GetMapping("/ebanking/portefeuille/credits-des-membres")
    List<io.digiservices.clients.portefeuille.CreditMembreSafDto> getCreditsDesMembres(
            @RequestParam(value = "membres") List<String> membres);

    /**
     * Les credits d'UN membre avec leur comportement de remboursement et le score de confiance,
     * lus dans la sauvegarde ; sert au dossier de pre-saisie d'une demande de credit.
     */
    @GetMapping("/ebanking/portefeuille/membres/{codCliente}/credits")
    io.digiservices.clients.portefeuille.SyntheseCreditsMembreDto getSyntheseCreditsMembre(
            @PathVariable("codCliente") String codCliente);

    /** Tout le reseau par agence SAF et par type de credit, credits en cours (portefeuille a risque, lot 2). */
    @GetMapping("/ebanking/portefeuille/indicateurs-reseau-produit")
    List<io.digiservices.clients.portefeuille.IndicateursProduitAgenceDto> getIndicateursReseauParProduit();

    @GetMapping("/ebanking/portefeuille/indicateurs")
    PortefeuilleIndicateursDto getIndicateurs(@RequestParam(value = "codAgencia") String codAgencia,
                                              @RequestParam(value = "statut", defaultValue = "actifs") String statut,
                                              @RequestParam(value = "tranche", required = false) String tranche,
                                              @RequestParam(value = "recherche", required = false) String recherche);

    // ==================== Alertes (phase 3) : balayages reseau ====================

    /**
     * Un client SAF par son numero de membre, lu dans la base de PRODUCTION. Reponse 404 si le
     * numero est inconnu : la verification a la saisie s'appuie sur cette distinction.
     */
    @GetMapping("/ebanking/portefeuille/membres/{codCliente}")
    io.digiservices.clients.portefeuille.MembreSafDto getMembre(@PathVariable("codCliente") String codCliente);

    /** Le membre titulaire d'un credit, lu dans la base de PRODUCTION ; 404 si le credit n'existe pas. */
    @GetMapping("/ebanking/portefeuille/credits/{codAgencia}/{numCredito}/membre")
    io.digiservices.clients.portefeuille.MembreSafDto getMembreDuCredit(@PathVariable("codAgencia") String codAgencia,
                                                                       @PathVariable("numCredito") Long numCredito);

    /** L'etat d'un credit a l'instant, lu dans la base de PRODUCTION ; 404 si le credit n'existe pas. */
    @GetMapping("/ebanking/portefeuille/credits/{codAgencia}/{numCredito}/etat")
    io.digiservices.clients.portefeuille.CreditEtatDto getEtatCredit(@PathVariable("codAgencia") String codAgencia,
                                                                     @PathVariable("numCredito") Long numCredito);

    @GetMapping("/ebanking/portefeuille/credits-negatifs")
    List<io.digiservices.clients.portefeuille.CreditNegatifDto> getCreditsNegatifs();

    @GetMapping("/ebanking/portefeuille/comptes-mal-adosses")
    List<io.digiservices.clients.portefeuille.CompteMalAdosseDto> getComptesMalAdosses();

    /**
     * Credits clotures par SAF avec un reste du sur le plan (PRODUCTION forcee dans le depot).
     * La date de depart et le seuil sont des reglages d'ecreditservice, transmis a chaque appel :
     * la regle n'a qu'un endroit ou se regler.
     */
    @GetMapping("/ebanking/portefeuille/credits-clotures-reste-du")
    List<io.digiservices.clients.portefeuille.CreditClotureResteDuDto> getCreditsCloturesResteDu(
            @RequestParam("dateDebut") String dateDebut, @RequestParam("seuil") java.math.BigDecimal seuil);

    /**
     * Credits vivants (etat D) qui portent un solde sans echeance a appeler (PRODUCTION forcee
     * dans le depot). Le seuil est un reglage d'ecreditservice, transmis a chaque appel.
     */
    @GetMapping("/ebanking/portefeuille/credits-sans-echeancier")
    List<io.digiservices.clients.portefeuille.CreditClotureResteDuDto> getCreditsSansEcheancier(
            @RequestParam("seuil") java.math.BigDecimal seuil);

    /**
     * Credits clos dont le capital decaisse n'a pas ete encaisse en totalite, ni d'apres les
     * recus ni d'apres les mouvements (PRODUCTION forcee dans le depot). Les deux dates et le
     * seuil sont des reglages d'ecreditservice, transmis a chaque appel.
     *
     * @param dateDebut      les clotures a partir de cette date (aaaa-mm-jj)
     * @param ouvertureDebut les credits ouverts a partir de cette date (aaaa-mm-jj)
     */
    @GetMapping("/ebanking/portefeuille/credits-clos-capital-non-encaisse")
    List<io.digiservices.clients.portefeuille.CreditClotureResteDuDto> getCreditsCapitalNonEncaisse(
            @RequestParam("dateDebut") String dateDebut,
            @RequestParam("ouvertureDebut") String ouvertureDebut,
            @RequestParam("seuil") java.math.BigDecimal seuil);

    /**
     * Reconstitution du plan, lot 2 : ecrit le plan dans PR.PR_PLAN_PAGOS (PRODUCTION), ou le remet
     * a son etat initial. Eteint sans la cle. Un refus ({@code ecrit = false}) n'a rien modifie.
     */
    @org.springframework.web.bind.annotation.PostMapping("/ebanking/portefeuille/credits/{codAgencia}/{numCredito}/reconstituer-plan")
    io.digiservices.clients.portefeuille.PlanCreditEcritureResultat ecrirePlanCredit(
            @org.springframework.web.bind.annotation.PathVariable("codAgencia") String codAgencia,
            @org.springframework.web.bind.annotation.PathVariable("numCredito") Long numCredito,
            @org.springframework.web.bind.annotation.RequestBody io.digiservices.clients.portefeuille.PlanCreditEcritureDto ecriture,
            @org.springframework.web.bind.annotation.RequestHeader("X-Reconstitution-Cle") String cle);

    /** Le compte SAF de digi peut-il modifier, ajouter et supprimer dans PR.PR_PLAN_PAGOS ? */
    @GetMapping("/ebanking/portefeuille/capacites/reconstitution-plan")
    java.util.Map<String, Object> getCapaciteReconstitutionPlan();

    /** Reconstitution du plan : le credit, son plan entier et ses remboursements (lecture seule). */
    @GetMapping("/ebanking/portefeuille/credits/{codAgencia}/{numCredito}/plan-reconstitution")
    io.digiservices.clients.portefeuille.PlanCreditSafDto getPlanCredit(
            @org.springframework.web.bind.annotation.PathVariable("codAgencia") String codAgencia,
            @org.springframework.web.bind.annotation.PathVariable("numCredito") Long numCredito);

    /** Le dossier SAF d'un credit cloture avec reste du ; 404 si le credit n'existe pas. */
    @GetMapping("/ebanking/portefeuille/credits/{codAgencia}/{numCredito}/dossier-cloture")
    io.digiservices.clients.portefeuille.DossierCreditClotureSafDto getDossierCreditCloture(
            @org.springframework.web.bind.annotation.PathVariable("codAgencia") String codAgencia,
            @org.springframework.web.bind.annotation.PathVariable("numCredito") Long numCredito);

    /** Retablissement d'un credit cloture : {@code ecriture} = droit de modifier PR.PR_CREDITOS (absent si illisible). */
    @GetMapping("/ebanking/portefeuille/capacites/retablissement-credit")
    java.util.Map<String, Object> getCapaciteRetablissementCredit();

    /** ECRITURE SAF : retablit un credit cloture (solde = capital ouvert, etat D) ; {@code lignes} = 1 si ecrit. */
    @org.springframework.web.bind.annotation.PostMapping("/ebanking/portefeuille/credits/{codAgencia}/{numCredito}/retablir")
    java.util.Map<String, Object> retablirCreditCloture(
            @org.springframework.web.bind.annotation.PathVariable("codAgencia") String codAgencia,
            @org.springframework.web.bind.annotation.PathVariable("numCredito") Long numCredito,
            @RequestParam("capitalAttendu") java.math.BigDecimal capitalAttendu,
            @org.springframework.web.bind.annotation.RequestHeader("X-Retablissement-Cle") String cle);

    /** ECRITURE SAF : remet un credit retabli a son etat initial ; {@code lignes} = 1 si ecrit, 0 si SAF refuse. */
    @org.springframework.web.bind.annotation.PostMapping("/ebanking/portefeuille/credits/{codAgencia}/{numCredito}/annuler-retablissement")
    java.util.Map<String, Object> annulerRetablissement(
            @org.springframework.web.bind.annotation.PathVariable("codAgencia") String codAgencia,
            @org.springframework.web.bind.annotation.PathVariable("numCredito") Long numCredito,
            @RequestParam("etatAvant") String etatAvant,
            @RequestParam("soldeAvant") java.math.BigDecimal soldeAvant,
            @RequestParam("soldeEcrit") java.math.BigDecimal soldeEcrit,
            @RequestParam("nbEcheances") int nbEcheances,
            @RequestParam("capitalOuvert") java.math.BigDecimal capitalOuvert,
            @RequestParam("resteTotal") java.math.BigDecimal resteTotal,
            @RequestParam("nbRecus") int nbRecus,
            @org.springframework.web.bind.annotation.RequestHeader("X-Retablissement-Cle") String cle);

    /** Comptes ouverts dans une agence differente de celle du client (PRODUCTION forcee dans le depot). */
    @GetMapping("/ebanking/portefeuille/comptes-hors-agence")
    List<io.digiservices.clients.portefeuille.CompteHorsAgenceDto> getComptesHorsAgence();

    /** Date des donnees de la copie de SAUVEGARDE (instant ou la sauvegarde a ete prise) ; vide si illisible. */
    @GetMapping("/ebanking/portefeuille/sauvegarde/date-copie")
    java.util.Map<String, String> getDateCopieSauvegarde();

    /** Personnes physiques creees depuis {@code depuis} (AAAA-MM-JJ), lues dans la SAUVEGARDE, champs bruts. */
    @GetMapping("/ebanking/portefeuille/membres-anomalie")
    io.digiservices.clients.portefeuille.MembresAnomalieReleveDto getMembresAnomalie(
            @RequestParam(value = "depuis") String depuis);

    /**
     * TOUTES les personnes physiques d'un point de service SAF (code agence SAF), lues dans la
     * SAUVEGARDE, memes champs que le releve : la photo quotidienne du stock d'anomalies par
     * agence (score des directeurs d'agence, 11/12/2026). Un point de service a la fois, pour
     * rester sous les delais JDBC (60 s) et HTTP (120 s).
     */
    @GetMapping("/ebanking/portefeuille/membres-anomalie/par-agence")
    io.digiservices.clients.portefeuille.MembresAnomalieReleveDto getMembresAnomalieParAgence(
            @RequestParam(value = "code") String code);

    /** Les fiches de ces membres, lues dans la SAUVEGARDE, memes champs que le releve quotidien. */
    @org.springframework.web.bind.annotation.PostMapping("/ebanking/portefeuille/membres-anomalie/par-codes")
    io.digiservices.clients.portefeuille.MembresAnomalieReleveDto getMembresParCodes(
            @org.springframework.web.bind.annotation.RequestBody java.util.List<String> codes);

    /** Les fiches de ces membres, lues dans la PRODUCTION (verification a la demande) ; dateCopie = instant de lecture. */
    @org.springframework.web.bind.annotation.PostMapping("/ebanking/portefeuille/membres-anomalie/par-codes/production")
    io.digiservices.clients.portefeuille.MembresAnomalieReleveDto getMembresParCodesProduction(
            @org.springframework.web.bind.annotation.RequestBody java.util.List<String> codes);

    /** UN compte, tel que SAF le porte a l'instant (PRODUCTION forcee) ; 404 s'il n'existe plus. */
    @GetMapping("/ebanking/portefeuille/comptes/{numCuenta}/hors-agence")
    io.digiservices.clients.portefeuille.CompteHorsAgenceDto getCompteHorsAgence(
            @org.springframework.web.bind.annotation.PathVariable("numCuenta") String numCuenta);

    @GetMapping("/ebanking/portefeuille/credits/{codAgencia}/{numCredito}/dossier-compte")
    io.digiservices.clients.portefeuille.DossierCompteSafDto getDossierCompte(
            @org.springframework.web.bind.annotation.PathVariable("codAgencia") String codAgencia,
            @org.springframework.web.bind.annotation.PathVariable("numCredito") Long numCredito);

    @GetMapping("/ebanking/portefeuille/filieres")
    List<io.digiservices.clients.portefeuille.FiliereCreditDto> getFilieres(
            @RequestParam(value = "codAgencia") String codAgencia);

    @GetMapping("/ebanking/portefeuille/octrois")
    List<io.digiservices.clients.portefeuille.OctroiSemaineDto> getOctrois(
            @org.springframework.web.bind.annotation.RequestParam("debut") String debut,
            @org.springframework.web.bind.annotation.RequestParam("fin") String fin);

    @GetMapping("/ebanking/portefeuille/echeances-avenir")
    List<io.digiservices.clients.portefeuille.EcheanceAvenirDto> getEcheancesAvenir(
            @RequestParam(value = "joursAvant", defaultValue = "3") int joursAvant);

    @GetMapping("/ebanking/portefeuille/nouveaux-impayes")
    List<io.digiservices.clients.portefeuille.NouvelImpayeDto> getNouveauxImpayes(
            @RequestParam(value = "depuisJours", defaultValue = "1") int depuisJours);

    @GetMapping("/ebanking/portefeuille/indicateurs-reseau")
    List<io.digiservices.clients.portefeuille.IndicateursAgenceDto> getIndicateursReseau();

    /** Controles SAF du rapport mensuel des indicateurs (V167), tout le reseau, pour un mois. */
    @GetMapping("/ebanking/portefeuille/controles-mensuels")
    List<io.digiservices.clients.portefeuille.ControleMensuelDto> getControlesMensuels(
            @RequestParam(value = "annee") int annee, @RequestParam(value = "mois") int mois);

    // ==================== TT1 (lot 1) : echeances de la periode ====================

    /** Echeances tombant entre du et au (ISO yyyy-MM-dd) sur une liste de codes agence SAF. */
    @GetMapping("/ebanking/portefeuille/echeances-periode")
    io.digiservices.clients.agri.PageDto<io.digiservices.clients.portefeuille.EcheancePeriodeDto> getEcheancesPeriode(
            @RequestParam(value = "codes") List<String> codes,
            @RequestParam(value = "du") String du,
            @RequestParam(value = "au") String au,
            @RequestParam(value = "etat", defaultValue = "toutes") String etat,
            @RequestParam(value = "recherche", required = false) String recherche,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "50") int size);

    /** Synthese TT1 par code agence SAF (une ligne par point de service, niveau PS). */
    @GetMapping("/ebanking/portefeuille/echeances-periode/synthese")
    List<io.digiservices.clients.portefeuille.EcheancesSyntheseDto> getEcheancesPeriodeSynthese(
            @RequestParam(value = "codes") List<String> codes,
            @RequestParam(value = "du") String du,
            @RequestParam(value = "au") String au,
            @RequestParam(value = "etat", defaultValue = "toutes") String etat,
            @RequestParam(value = "recherche", required = false) String recherche);

    @GetMapping("/ebanking/portefeuille/echeances-periode/indicateurs")
    io.digiservices.clients.portefeuille.EcheancesIndicateursDto getEcheancesPeriodeIndicateurs(
            @RequestParam(value = "codes") List<String> codes,
            @RequestParam(value = "du") String du,
            @RequestParam(value = "au") String au,
            @RequestParam(value = "etat", defaultValue = "toutes") String etat,
            @RequestParam(value = "recherche", required = false) String recherche);

    @GetMapping("/ebanking/portefeuille/credits/{codAgencia}/{numCredito}/echeancier")
    List<PortefeuilleEcheanceDto> getEcheancier(@PathVariable("codAgencia") String codAgencia,
                                                @PathVariable("numCredito") Long numCredito);
}
