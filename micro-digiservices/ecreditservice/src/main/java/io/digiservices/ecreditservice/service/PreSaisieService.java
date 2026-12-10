package io.digiservices.ecreditservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.digiservices.clients.EbankingClient;
import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.EvaluationRisqueDTO;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.CreditEtatDto;
import io.digiservices.clients.portefeuille.CreditSyntheseMembreDto;
import io.digiservices.clients.portefeuille.SyntheseCreditsMembreDto;
import io.digiservices.ecreditservice.dto.DemandeIndividuel;
import io.digiservices.ecreditservice.dto.PreSaisieDtos;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Bloc;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.ChampModifie;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Doublon;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Dossier;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Profil;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Reference;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Renouvellement;
import io.digiservices.ecreditservice.dto.VerificationMembreDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.AuditJournauxRepository;
import io.digiservices.ecreditservice.repository.DemandeIndRepository;
import io.digiservices.ecreditservice.repository.PreSaisieRepository;
import io.digiservices.ecreditservice.service.impl.DemandeIndServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Le dossier de pre-saisie d'une demande de credit : un seul appel du formulaire, six
 * lectures en parallele (membre SAF et fiche signaletique en production, credits SAF en
 * sauvegarde, comptes pour qui y a droit, demande de reference et anti-doublon dans digi),
 * et un verdict Nouveau / Renouvellement calcule ici et non plus dans le navigateur.
 *
 * <p>Chaque lecture tombe seule : SAF muet ne prive pas l'agent de la reprise de la
 * derniere demande, et digi ne bloque jamais sur un bloc manquant. A la creation, le meme
 * service refait le calcul du profil : la valeur envoyee par le navigateur n'est gardee que
 * quand SAF n'a pas pu repondre, et la demande le dit ({@code statut_credit_source}).</p>
 *
 * <p>Perimetre : les credits et les comptes d'un membre rattache a une agence SAF hors du
 * perimetre du demandeur ne sont pas rendus ; l'identite et le verdict le sont, car la
 * demande peut quand meme etre saisie. Les soldes ne sont rendus qu'aux roles qui y ont
 * deja droit ailleurs (DA, RA, DR, DG, SUPER_ADMIN, ou rubrique FICHE_RAPPROCHEMENT /
 * AUDIT_CLIENTELE), et chaque consultation est journalisee (audit_consultation).</p>
 */
@Service
@Slf4j
public class PreSaisieService {

    /** Temps laisse a chaque bloc ; au-dela, il est rendu INDISPONIBLE et les autres suivent leur cours. */
    private static final Duration DELAI_BLOC = Duration.ofSeconds(8);
    /** Les credits d'un membre ne changent pas entre le blur du champ et la soumission : une lecture suffit. */
    private static final Duration CACHE_CREDITS = Duration.ofMinutes(10);
    private static final Set<String> ROLES_SOLDES = Set.of("DA", "RA", "DR", "DG", "SUPER_ADMIN");

    private final MembreSafService membreSaf;
    private final EbankingPortefeuilleClient portefeuille;
    private final EbankingClient ebanking;
    private final UserClient userClient;
    private final HabilitationService habilitations;
    private final AuditJournauxRepository audit;
    private final PreSaisieRepository repository;
    private final DemandeIndRepository demandes;
    private final ObjectMapper mapper;
    private final ExecutorService executeur;
    private final Map<String, Entree> cacheCredits = new ConcurrentHashMap<>();

    public PreSaisieService(MembreSafService membreSaf, EbankingPortefeuilleClient portefeuille,
                            EbankingClient ebanking, UserClient userClient, HabilitationService habilitations,
                            AuditJournauxRepository audit, PreSaisieRepository repository,
                            DemandeIndRepository demandes, ObjectMapper mapper) {
        this.membreSaf = membreSaf;
        this.portefeuille = portefeuille;
        this.ebanking = ebanking;
        this.userClient = userClient;
        this.habilitations = habilitations;
        this.audit = audit;
        this.repository = repository;
        this.demandes = demandes;
        this.mapper = mapper;
        this.executeur = Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "pre-saisie");
            t.setDaemon(true);
            return t;
        });
    }

    private record Entree(Bloc<SyntheseCreditsMembreDto> bloc, LocalDateTime lu) {
        boolean perimee() {
            return lu.plus(CACHE_CREDITS).isBefore(LocalDateTime.now());
        }
    }

    // ------------------------------------------------------------------ assemblage

    /** Le membre titulaire d'un credit SAF (cle secondaire), vide si le credit n'existe pas dans l'agence. */
    public Optional<String> membreDuCredit(String codAgencia, Long numCredito) {
        if (codAgencia == null || codAgencia.isBlank() || numCredito == null) {
            return Optional.empty();
        }
        try {
            var membre = portefeuille.getMembreDuCredit(codAgencia.trim(), numCredito);
            return membre == null || membre.getCodCliente() == null ? Optional.empty()
                    : Optional.of(MembreSafService.normaliser(membre.getCodCliente()));
        } catch (feign.FeignException.NotFound e) {
            return Optional.empty();
        }
    }

    public Dossier assembler(String uuidDemandeur, String numeroBrut) {
        String numero = MembreSafService.normaliser(numeroBrut);
        User demandeur = utilisateur(uuidDemandeur);
        boolean soldesAutorises = soldesAutorises(uuidDemandeur, demandeur);

        CompletableFuture<VerificationMembreDto> fMembre = lancer(() -> membreSaf.verifier(numero));
        CompletableFuture<Bloc<SyntheseCreditsMembreDto>> fCredits = lancer(() -> credits(numero));
        CompletableFuture<Bloc<Reference>> fReference = lancer(() -> reference(numero));
        CompletableFuture<Bloc<Doublon>> fDoublon = lancer(() -> doublon(numero));
        CompletableFuture<Bloc<Map<String, Object>>> fFiche = lancer(() -> fiche(numero));
        CompletableFuture<Bloc<Map<String, Object>>> fComptes = soldesAutorises ? lancer(() -> comptes(numero)) : null;

        VerificationMembreDto membre = attendre(fMembre, () -> VerificationMembreDto.builder()
                .numero(numero).etat(VerificationMembreDto.SAF_INDISPONIBLE)
                .message("SAF ne répond pas : la saisie est acceptée sous réserve, le numéro sera revérifié.")
                .build());
        Bloc<SyntheseCreditsMembreDto> credits = attendre(fCredits,
                () -> Bloc.indisponible(PreSaisieDtos.SAUVEGARDE, "Crédits SAF non lus dans le délai"));
        Bloc<Reference> reference = attendre(fReference,
                () -> Bloc.indisponible(PreSaisieDtos.DIGI, "Demande précédente non lue dans le délai"));
        Bloc<Doublon> doublon = attendre(fDoublon,
                () -> Bloc.indisponible(PreSaisieDtos.DIGI, "Contrôle anti-doublon non effectué"));
        Bloc<Map<String, Object>> fiche = attendre(fFiche,
                () -> Bloc.indisponible(PreSaisieDtos.PRODUCTION, "Fiche signalétique non lue dans le délai"));
        Bloc<Map<String, Object>> comptes = fComptes == null
                ? Bloc.absent(PreSaisieDtos.PRODUCTION, "Soldes réservés aux directeurs d'agence, de délégation, à la direction et aux habilitations fiche / audit")
                : attendre(fComptes, () -> Bloc.indisponible(PreSaisieDtos.PRODUCTION, "Comptes non lus dans le délai"));

        Bloc<Profil> profil = profilDepuis(credits);
        boolean dansPerimetre = dansPerimetre(demandeur, membre.getCodAgencia());
        if (!dansPerimetre) {
            String motif = "Membre rattaché à l'agence SAF " + membre.getAgence() + " (" + membre.getCodAgencia()
                    + "), hors de votre périmètre : crédits et comptes non affichés";
            credits = Bloc.absent(PreSaisieDtos.SAUVEGARDE, motif);
            comptes = Bloc.absent(PreSaisieDtos.PRODUCTION, motif);
            if (profil.estOk() && profil.getDonnees() != null) {
                // Le verdict reste (la demande peut etre saisie) ; le detail du credit, non.
                profil.getDonnees().setCreditEnCours(null);
                profil.getDonnees().setDernierCreditSolde(null);
            }
        }

        journaliser(demandeur, numero, membre, credits, fiche, comptes, soldesAutorises, dansPerimetre);

        return Dossier.builder()
                .numeroMembre(numero)
                .membre(membre)
                .credits(credits)
                .profil(profil)
                .reference(reference)
                .doublon(doublon)
                .fiche(fiche)
                .comptes(comptes)
                .soldesAutorises(soldesAutorises)
                .dansPerimetre(dansPerimetre)
                .genereLe(LocalDateTime.now())
                .build();
    }

    private <T> CompletableFuture<T> lancer(Supplier<T> lecture) {
        return CompletableFuture.supplyAsync(lecture, executeur)
                .orTimeout(DELAI_BLOC.toMillis(), TimeUnit.MILLISECONDS);
    }

    private <T> T attendre(CompletableFuture<T> future, Supplier<T> repli) {
        try {
            return future.join();
        } catch (RuntimeException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            log.warn("[PRE-SAISIE] bloc indisponible : {}", cause.toString());
            return repli.get();
        }
    }

    // ------------------------------------------------------------------ demandeur, droits, perimetre

    private User utilisateur(String uuid) {
        if (uuid == null) {
            return null;
        }
        try {
            return userClient.getUserByUuid(uuid);
        } catch (Exception e) {
            log.warn("[PRE-SAISIE] demandeur {} non identifie : {}", uuid, e.getMessage());
            return null;
        }
    }

    private boolean soldesAutorises(String uuid, User user) {
        if (user == null) {
            return false;
        }
        String role = user.getRole() == null ? "" : user.getRole();
        if (ROLES_SOLDES.contains(role) || PerimetreSafService.serviceReseau(user.getService())) {
            return true;
        }
        try {
            return habilitations.peutUneDe(uuid, HabilitationService.FICHE_RAPPROCHEMENT, HabilitationService.AUDIT_CLIENTELE);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * L'agence SAF du membre est-elle dans le perimetre du demandeur ? Direction et services
     * reseau voient tout ; le DR sa delegation ; les autres leur agence. Un code SAF que digi
     * ne connait pas, ou un demandeur sans rattachement, ne restreignent pas : on ne prive
     * pas un agent sur un doute.
     */
    boolean dansPerimetre(User user, String codAgenciaSaf) {
        if (user == null || codAgenciaSaf == null || codAgenciaSaf.isBlank()) {
            return true;
        }
        String role = user.getRole() == null ? "" : user.getRole();
        if ("DG".equals(role) || "SUPER_ADMIN".equals(role) || PerimetreSafService.serviceReseau(user.getService())) {
            return true;
        }
        Optional<Map<String, Object>> rattachement = repository.rattachementDuPointSaf(codAgenciaSaf.trim(), user.getAgenceId());
        if (rattachement.isEmpty()) {
            return true;
        }
        Long agence = versLong(rattachement.get().get("agence_id"));
        Long delegation = versLong(rattachement.get().get("delegation_id"));
        if ("DR".equals(role)) {
            return user.getDelegationId() == null || delegation == null || user.getDelegationId().equals(delegation);
        }
        return user.getAgenceId() == null || agence == null || user.getAgenceId().equals(agence);
    }

    private static Long versLong(Object o) {
        return o instanceof Number n ? n.longValue() : null;
    }

    private void journaliser(User demandeur, String numero, VerificationMembreDto membre,
                             Bloc<?> credits, Bloc<?> fiche, Bloc<?> comptes,
                             boolean soldesAutorises, boolean dansPerimetre) {
        if (demandeur == null) {
            return;
        }
        try {
            String detail = "membre " + membre.getEtat()
                    + " ; crédits " + credits.getEtat()
                    + " ; fiche " + fiche.getEtat()
                    + " ; soldes " + (soldesAutorises ? comptes.getEtat() : "NON AUTORISÉS")
                    + (dansPerimetre ? "" : " ; HORS PÉRIMÈTRE");
            audit.tracerConsultation(demandeur.getUserId(), nom(demandeur), demandeur.getService(),
                    PreSaisieDtos.ECRAN_PRE_SAISIE, "Membre " + numero
                            + (membre.getNomClient() == null ? "" : " " + membre.getNomClient()), detail);
        } catch (Exception e) {
            log.warn("[PRE-SAISIE] consultation non journalisée ({}) : {}", numero, e.getMessage());
        }
    }

    private static String nom(User user) {
        String n = ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
        return n.isEmpty() ? user.getEmail() : n;
    }

    // ------------------------------------------------------------------ fiche signaletique et comptes (production)

    @SuppressWarnings("unchecked")
    Bloc<Map<String, Object>> fiche(String numero) {
        try {
            Map<String, Object> reponse = ebanking.getFicheSignaletique(numero);
            Map<String, Object> data = reponse == null ? null : (Map<String, Object>) reponse.get("data");
            if (data == null || Boolean.FALSE.equals(data.get("clientExists"))) {
                return Bloc.absent(PreSaisieDtos.PRODUCTION, "Aucune fiche signalétique dans SAF pour ce numéro");
            }
            return Bloc.ok(PreSaisieDtos.PRODUCTION, LocalDateTime.now(), data);
        } catch (feign.FeignException.NotFound e) {
            return Bloc.absent(PreSaisieDtos.PRODUCTION, "Aucune fiche signalétique dans SAF pour ce numéro");
        } catch (Exception e) {
            log.warn("[PRE-SAISIE] fiche signalétique du membre {} indisponible : {}", numero, e.getMessage());
            return Bloc.indisponible(PreSaisieDtos.PRODUCTION, "SAF indisponible : fiche signalétique non lue");
        }
    }

    @SuppressWarnings("unchecked")
    Bloc<Map<String, Object>> comptes(String numero) {
        try {
            ResponseEntity<?> reponse = ebanking.getFicheSignaletiqueWithSolde(numero);
            Object corps = reponse == null ? null : reponse.getBody();
            Map<String, Object> data = corps instanceof Map<?, ?> m ? (Map<String, Object>) m.get("data") : null;
            if (data == null) {
                return Bloc.absent(PreSaisieDtos.PRODUCTION, "Aucun compte rendu par SAF pour ce numéro");
            }
            Map<String, Object> reduit = new LinkedHashMap<>();
            for (String cle : List.of("comptes", "totalComptes", "comptesActifs", "comptesInactifs",
                    "totalSoldeDisponible", "totalSoldeDisponibleMiddleware", "ecartTotalDisponible",
                    "rapprochementGlobalOk", "rapprochementPartiel", "comptesAvecEcart", "sourceSoldes")) {
                if (data.containsKey(cle)) {
                    reduit.put(cle, data.get(cle));
                }
            }
            return Bloc.ok(PreSaisieDtos.PRODUCTION, LocalDateTime.now(), reduit);
        } catch (feign.FeignException.NotFound e) {
            return Bloc.absent(PreSaisieDtos.PRODUCTION, "Aucun compte rendu par SAF pour ce numéro");
        } catch (Exception e) {
            log.warn("[PRE-SAISIE] comptes du membre {} indisponibles : {}", numero, e.getMessage());
            return Bloc.indisponible(PreSaisieDtos.PRODUCTION, "SAF indisponible : comptes non lus");
        }
    }

    // ------------------------------------------------------------------ credits SAF et profil

    /**
     * Les credits du membre, lus dans la sauvegarde puis, pour le seul credit encore ouvert,
     * confirmes en production : c'est lui qui peut avoir ete solde ce matin.
     */
    Bloc<SyntheseCreditsMembreDto> credits(String numero) {
        Entree enCache = cacheCredits.get(numero);
        if (enCache != null && !enCache.perimee()) {
            return enCache.bloc();
        }
        Bloc<SyntheseCreditsMembreDto> bloc;
        try {
            SyntheseCreditsMembreDto synthese = portefeuille.getSyntheseCreditsMembre(numero);
            if (synthese == null) {
                bloc = Bloc.indisponible(PreSaisieDtos.SAUVEGARDE, "SAF n'a rien rendu");
            } else {
                confirmerEnProduction(synthese);
                bloc = Bloc.ok(PreSaisieDtos.SAUVEGARDE, synthese.getDateCopie(), synthese);
            }
        } catch (Exception e) {
            log.warn("[PRE-SAISIE] credits SAF du membre {} indisponibles : {}", numero, e.getMessage());
            bloc = Bloc.indisponible(PreSaisieDtos.SAUVEGARDE, "SAF indisponible : historique des crédits non lu");
        }
        if (bloc.estOk()) {
            cacheCredits.put(numero, new Entree(bloc, LocalDateTime.now()));
            if (cacheCredits.size() > 2000) {
                cacheCredits.entrySet().removeIf(e -> e.getValue().perimee());
            }
        }
        return bloc;
    }

    /**
     * Le credit que la sauvegarde dit ouvert est relu en production : s'il a ete solde depuis
     * la copie, la synthese est corrigee avant le calcul du profil. Une production muette
     * laisse la copie telle quelle ; le profil le dira.
     */
    private void confirmerEnProduction(SyntheseCreditsMembreDto synthese) {
        List<CreditSyntheseMembreDto> credits = synthese.getCredits() == null ? List.of() : synthese.getCredits();
        for (CreditSyntheseMembreDto c : credits) {
            if (c.isExcluDuRang() || c.isSolde()) {
                continue;
            }
            try {
                CreditEtatDto etat = portefeuille.getEtatCredit(c.getCodAgencia(), c.getNumCredito());
                if (etat != null) {
                    c.setMonSaldo(etat.getMonSaldo());
                    c.setIndEstado(etat.getIndEstado());
                    if (c.isSolde()) {
                        c.setDatPremImp(null);
                        c.setMonCapitalImpaye(null);
                        c.setMonInteretImpaye(null);
                    }
                    c.setConfirmeProduction(Boolean.TRUE);
                }
            } catch (Exception e) {
                log.info("[PRE-SAISIE] etat du credit {}/{} non confirme en production : {}",
                        c.getCodAgencia(), c.getNumCredito(), e.getMessage());
                c.setConfirmeProduction(Boolean.FALSE);
            }
        }
    }

    Bloc<Profil> profilDepuis(Bloc<SyntheseCreditsMembreDto> credits) {
        if (!credits.estOk() || credits.getDonnees() == null) {
            return Bloc.indisponible(PreSaisieDtos.SAUVEGARDE,
                    "Statut et rang non calculés : SAF indisponible, à renseigner par l'agent");
        }
        Profil profil = ProfilRenouvellement.calculer(credits.getDonnees().getCredits());
        profil.setCreditEnCoursConfirmeProduction(profil.getCreditEnCours() != null
                && Boolean.TRUE.equals(profil.getCreditEnCours().getConfirmeProduction()));
        return Bloc.ok(PreSaisieDtos.SAUVEGARDE, credits.getDateDonnee(), profil);
    }

    // ------------------------------------------------------------------ demande de reference

    Bloc<Reference> reference(String numero) {
        Optional<DemandeIndividuel> validee = repository.findDerniereValidee(numero);
        Optional<DemandeIndividuel> choisie = validee.isPresent() ? validee : repository.findDerniereVivante(numero);
        if (choisie.isEmpty()) {
            return Bloc.absent(PreSaisieDtos.DIGI, "Aucune demande antérieure dans digi pour ce membre");
        }
        DemandeIndividuel d = choisie.get();
        long ageMois = d.getCreatedAt() == null ? Long.MAX_VALUE
                : ChronoUnit.MONTHS.between(d.getCreatedAt().toLocalDate(), LocalDate.now());
        boolean estValidee = validee.isPresent();
        Reference ref = Reference.builder()
                .demande(d)
                .validee(estValidee)
                .ageMois(ageMois == Long.MAX_VALUE ? -1 : ageMois)
                .figeable(estValidee && ageMois <= PreSaisieDtos.AGE_MAX_MOIS_POUR_FIGER)
                .garanties(repository.findGaranties(d.getDemandeIndividuelId()))
                .build();
        return Bloc.ok(PreSaisieDtos.DIGI, d.getCreatedAt(), ref);
    }

    // ------------------------------------------------------------------ anti-doublon

    Bloc<Doublon> doublon(String numero) {
        Optional<DemandeIndividuel> enCours = demandes.findDemandeEnCours(numero);
        Doublon.DoublonBuilder b = Doublon.builder()
                .enCours(enCours.isPresent())
                .joursRefus(DemandeIndServiceImpl.JOURS_REFUS_DOUBLON);
        enCours.ifPresent(d -> b.bloquante(DemandeIndServiceImpl.doublonBloquant(d))
                .ageJours(d.getCreatedAt() == null ? null
                        : ChronoUnit.DAYS.between(d.getCreatedAt().toLocalDate(), LocalDate.now()))
                .demandeIndividuelId(d.getDemandeIndividuelId())
                .nom(d.getNom()).prenom(d.getPrenom())
                .montantDemande(d.getMontantDemande())
                .validationState(d.getValidationState())
                .createdAt(d.getCreatedAt()));
        return Bloc.ok(PreSaisieDtos.DIGI, LocalDateTime.now(), b.build());
    }

    // ------------------------------------------------------------------ a la creation

    /**
     * Fige le statut et le rang depuis SAF avant l'insertion. La valeur du navigateur n'est
     * gardee que si SAF ne repond pas, et la demande le portera ({@code SAISIE}).
     */
    public void figerProfil(DemandeIndividuel demande) {
        String numero = MembreSafService.normaliser(demande.getNumeroMembre());
        Bloc<SyntheseCreditsMembreDto> credits = numero.isEmpty()
                ? Bloc.indisponible(PreSaisieDtos.SAUVEGARDE, "numéro vide") : credits(numero);
        Bloc<Profil> profil = profilDepuis(credits);
        if (profil.estOk() && profil.getDonnees() != null) {
            Profil p = profil.getDonnees();
            demande.setStatutCredit(p.getStatutCredit());
            demande.setRangCredit(p.getRangCredit());
            demande.setStatutCreditSource(PreSaisieDtos.SOURCE_SAF);
            demande.setCreditSafEnCours(p.getCreditEnCours() == null ? null : creditEnCoursTrace(p));
            demande.setScoreConfianceSaisie(scoreTrace(credits.getDonnees().getEvaluationRisque()));
            return;
        }
        demande.setStatutCreditSource(PreSaisieDtos.SOURCE_SAISIE);
        if (!PreSaisieDtos.RENOUVELLEMENT.equals(demande.getStatutCredit())) {
            demande.setStatutCredit(PreSaisieDtos.NOUVEAU);
        }
        if (demande.getRangCredit() == null || demande.getRangCredit() < 1) {
            demande.setRangCredit(1);
        }
        demande.setCreditSafEnCours(null);
        demande.setScoreConfianceSaisie(null);
    }

    private static Map<String, Object> creditEnCoursTrace(Profil p) {
        CreditSyntheseMembreDto c = p.getCreditEnCours();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("codAgencia", c.getCodAgencia());
        m.put("numCredito", c.getNumCredito());
        m.put("produit", c.getDesTipCredito());
        m.put("monCredito", c.getMonCredito());
        m.put("monSaldo", c.getMonSaldo());
        m.put("situation", c.getSituation());
        m.put("joursRetard", c.getDatPremImp() == null ? 0
                : Math.max(0, ChronoUnit.DAYS.between(c.getDatPremImp(), LocalDate.now())));
        m.put("confirmeProduction", p.isCreditEnCoursConfirmeProduction());
        return m;
    }

    private static Map<String, Object> scoreTrace(EvaluationRisqueDTO score) {
        if (score == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("classe", score.getClasse());
        m.put("classeLibelle", score.getClasseLibelle());
        m.put("score", score.getScoreConfiance());
        m.put("nouveauMembre", score.getNouveauMembre());
        m.put("creditsAnalyses", score.getCreditsAnalyses());
        return m;
    }

    /**
     * Trace de la pre-saisie sur la demande creee. Une demande d'origine qui n'est pas celle
     * du meme membre est ignoree (et dite), jamais enregistree. Un deverrouillage de
     * l'identite est aussi journalise, avec son motif, pour l'audit.
     */
    public void tracer(String uuidDemandeur, Long demandeId, DemandeIndividuel demande) {
        if (demandeId == null) {
            return;
        }
        Long origine = demande.getDemandeOrigineId();
        if (origine != null) {
            String numeroOrigine = repository.numeroMembreDe(origine).orElse(null);
            String numero = MembreSafService.normaliser(demande.getNumeroMembre());
            if (numeroOrigine == null || !numero.equals(MembreSafService.normaliser(numeroOrigine))) {
                log.warn("[PRE-SAISIE] demande {} : origine {} refusee (membre {} ≠ {})",
                        demandeId, origine, numero, numeroOrigine);
                origine = null;
            }
        }
        String motif = blancANull(demande.getIdentiteDeverrouilleeMotif());
        boolean rienATracer = origine == null && demande.getOriginePrefill() == null
                && demande.getCreditSafEnCours() == null && demande.getScoreConfianceSaisie() == null
                && motif == null && demande.getStatutCreditSource() == null;
        if (rienATracer) {
            return;
        }
        try {
            repository.tracer(demandeId, origine,
                    json(demande.getOriginePrefill()), json(demande.getCreditSafEnCours()),
                    json(demande.getScoreConfianceSaisie()), motif, demande.getStatutCreditSource());
        } catch (Exception e) {
            // La demande est creee ; la trace manquante se voit dans le dossier, elle ne doit pas la faire echouer.
            log.error("[PRE-SAISIE] trace non enregistree sur la demande {} : {}", demandeId, e.getMessage());
        }
        if (motif != null) {
            User demandeur = utilisateur(uuidDemandeur);
            if (demandeur != null) {
                try {
                    audit.tracerConsultation(demandeur.getUserId(), nom(demandeur), demandeur.getService(),
                            PreSaisieDtos.ECRAN_IDENTITE_DEVERROUILLEE,
                            "Demande n° " + demandeId + " (origine n° " + origine + ", membre "
                                    + MembreSafService.normaliser(demande.getNumeroMembre()) + ")", motif);
                } catch (Exception e) {
                    log.warn("[PRE-SAISIE] deverrouillage non journalise (demande {}) : {}", demandeId, e.getMessage());
                }
            }
        }
    }

    // ------------------------------------------------------------------ lecture DA

    /** Les champs compares entre la demande d'origine et la nouvelle, avec leur libelle d'ecran. */
    private static final Map<String, String> CHAMPS_COMPARES = new LinkedHashMap<>();
    private static final Map<String, Function<DemandeIndividuel, Object>> LECTEURS = new LinkedHashMap<>();

    private static void champ(String nom, String libelle, Function<DemandeIndividuel, Object> lecteur) {
        CHAMPS_COMPARES.put(nom, libelle);
        LECTEURS.put(nom, lecteur);
    }

    static {
        champ("nom", "Nom", DemandeIndividuel::getNom);
        champ("prenom", "Prénom", DemandeIndividuel::getPrenom);
        champ("sernom", "Surnom", DemandeIndividuel::getSernom);
        champ("genre", "Sexe", DemandeIndividuel::getGenre);
        champ("dateNaissance", "Date de naissance", DemandeIndividuel::getDateNaissance);
        champ("lieuxNaissance", "Lieu de naissance", DemandeIndividuel::getLieuxNaissance);
        champ("nomPere", "Nom du père", DemandeIndividuel::getNomPere);
        champ("nomMere", "Nom de la mère", DemandeIndividuel::getNomMere);
        champ("natureClient", "Nature de la demande", DemandeIndividuel::getNatureClient);
        champ("categorie", "Catégorie", DemandeIndividuel::getCategorie);
        champ("nomPersonneMorale", "Entreprise", DemandeIndividuel::getNomPersonneMorale);
        champ("sigle", "Sigle", DemandeIndividuel::getSigle);
        champ("typePiece", "Nature de la pièce", DemandeIndividuel::getTypePiece);
        champ("numId", "Numéro de la pièce", DemandeIndividuel::getNumId);
        champ("situationMatrimoniale", "Situation de famille", DemandeIndividuel::getSituationMatrimoniale);
        champ("nomConjoint", "Conjoint", DemandeIndividuel::getNomConjoint);
        champ("nombrePersonneEnCharge", "Personnes à charge", DemandeIndividuel::getNombrePersonneEnCharge);
        champ("nombrePersonneScolarise", "Enfants à charge", DemandeIndividuel::getNombrePersonneScolarise);
        champ("addresseDomicileContact", "Adresse personnelle", DemandeIndividuel::getAddresseDomicileContact);
        champ("prefecture", "Préfecture", DemandeIndividuel::getPrefecture);
        champ("sousPrefecture", "Sous-préfecture", DemandeIndividuel::getSousPrefecture);
        champ("typePropriete", "Repère / habitation", DemandeIndividuel::getTypePropriete);
        champ("nombreAnneeHabitation", "Années à l'adresse", DemandeIndividuel::getNombreAnneeHabitation);
        champ("telephone", "Téléphone", DemandeIndividuel::getTelephone);
        champ("email", "Email", DemandeIndividuel::getEmail);
        champ("natureActivite", "Nature de l'activité", DemandeIndividuel::getNatureActivite);
        champ("typeActivite", "Type d'activité", DemandeIndividuel::getTypeActivite);
        champ("sousActivite", "Sous-activité", DemandeIndividuel::getSousActivite);
        champ("sousSousActivite", "Filière", DemandeIndividuel::getSousSousActivite);
        champ("descriptionActivite", "Description de l'activité", DemandeIndividuel::getDescriptionActivite);
        champ("adresseLieuActivite", "Adresse de l'activité", DemandeIndividuel::getAdresseLieuActivite);
        champ("lieuActivite", "Lieu de l'activité", DemandeIndividuel::getLieuActivite);
        champ("autreActivite", "Autres activités", DemandeIndividuel::getAutreActivite);
        champ("profession", "Profession", DemandeIndividuel::getProfession);
        champ("secteurActivite", "Secteur d'activité", DemandeIndividuel::getSecteurActivite);
        champ("nombreAnneeActivite", "Années d'activité", DemandeIndividuel::getNombreAnneeActivite);
        champ("montantDemande", "Montant demandé", DemandeIndividuel::getMontantDemande);
        champ("dureeDemande", "Durée (mois)", DemandeIndividuel::getDureeDemande);
        champ("tipCredito", "Type de crédit", DemandeIndividuel::getTipCredito);
        champ("objectCredit", "Objet du prêt", DemandeIndividuel::getObjectCredit);
    }

    /** Ce que le DA lit sur un dossier : d'ou vient la demande et ce qui a change depuis le dossier d'origine. */
    public Renouvellement renouvellement(Long demandeId) {
        DemandeIndividuel demande = repository.findParId(demandeId)
                .orElseThrow(() -> new ApiException("Demande " + demandeId + " introuvable"));
        Map<String, Object> traces = repository.lireTraces(demandeId);
        Map<String, String> originePrefill = lireJson(traces.get("origine"), new TypeReference<Map<String, String>>() {});
        Map<String, Object> creditEnCours = lireJson(traces.get("credit_en_cours"), new TypeReference<Map<String, Object>>() {});
        Map<String, Object> score = lireJson(traces.get("score"), new TypeReference<Map<String, Object>>() {});

        DemandeIndividuel origine = demande.getDemandeOrigineId() == null ? null
                : repository.findParId(demande.getDemandeOrigineId()).orElse(null);
        List<ChampModifie> modifies = new ArrayList<>();
        if (origine != null) {
            for (Map.Entry<String, String> e : CHAMPS_COMPARES.entrySet()) {
                Object avant = LECTEURS.get(e.getKey()).apply(origine);
                Object apres = LECTEURS.get(e.getKey()).apply(demande);
                if (!equivalents(avant, apres)) {
                    modifies.add(ChampModifie.builder()
                            .champ(e.getKey()).libelle(e.getValue()).avant(avant).apres(apres)
                            .origine(originePrefill == null ? null : originePrefill.get(e.getKey()))
                            .build());
                }
            }
        }
        int repris = originePrefill == null ? 0
                : (int) originePrefill.values().stream().filter(v -> !"SAISIE".equals(v)).count();
        return Renouvellement.builder()
                .demandeIndividuelId(demandeId)
                .statutCredit(demande.getStatutCredit())
                .rangCredit(demande.getRangCredit())
                .statutCreditSource(demande.getStatutCreditSource())
                .origine(origine)
                .champsModifies(modifies)
                .nbChampsRepris(repris)
                .originePrefill(originePrefill)
                .creditSafEnCours(creditEnCours)
                .scoreConfianceSaisie(score)
                .identiteDeverrouilleeMotif(demande.getIdentiteDeverrouilleeMotif())
                .build();
    }

    private static boolean equivalents(Object a, Object b) {
        String sa = a == null ? "" : String.valueOf(a).trim();
        String sb = b == null ? "" : String.valueOf(b).trim();
        if (a instanceof Number na && b instanceof Number nb) {
            return new java.math.BigDecimal(na.toString()).compareTo(new java.math.BigDecimal(nb.toString())) == 0;
        }
        return Objects.equals(sa, sb);
    }

    private <T> T lireJson(Object texte, TypeReference<T> type) {
        if (texte == null) {
            return null;
        }
        try {
            return mapper.readValue(texte.toString(), type);
        } catch (JsonProcessingException e) {
            log.warn("[PRE-SAISIE] trace JSON illisible : {}", e.getMessage());
            return null;
        }
    }

    private String json(Object o) {
        if (o == null) {
            return null;
        }
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            log.warn("[PRE-SAISIE] trace JSON illisible : {}", e.getMessage());
            return null;
        }
    }

    private static String blancANull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
