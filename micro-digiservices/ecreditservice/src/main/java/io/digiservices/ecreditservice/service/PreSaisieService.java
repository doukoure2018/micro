package io.digiservices.ecreditservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.domain.EvaluationRisqueDTO;
import io.digiservices.clients.portefeuille.CreditEtatDto;
import io.digiservices.clients.portefeuille.CreditSyntheseMembreDto;
import io.digiservices.clients.portefeuille.SyntheseCreditsMembreDto;
import io.digiservices.ecreditservice.dto.DemandeIndividuel;
import io.digiservices.ecreditservice.dto.PreSaisieDtos;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Bloc;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Doublon;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Dossier;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Profil;
import io.digiservices.ecreditservice.dto.PreSaisieDtos.Reference;
import io.digiservices.ecreditservice.dto.VerificationMembreDto;
import io.digiservices.ecreditservice.repository.DemandeIndRepository;
import io.digiservices.ecreditservice.repository.PreSaisieRepository;
import io.digiservices.ecreditservice.service.impl.DemandeIndServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Le dossier de pre-saisie d'une demande de credit : un seul appel du formulaire, quatre
 * lectures en parallele (membre SAF en production, credits SAF en sauvegarde, demande de
 * reference et anti-doublon dans digi), et un verdict Nouveau / Renouvellement calcule ici
 * et non plus dans le navigateur.
 *
 * <p>Chaque lecture tombe seule : SAF muet ne prive pas l'agent de la reprise de la
 * derniere demande, et digi ne bloque jamais sur un bloc manquant. A la creation, le meme
 * service refait le calcul du profil : la valeur envoyee par le navigateur n'est gardee que
 * quand SAF n'a pas pu repondre, et la demande le dit ({@code statut_credit_source}).</p>
 */
@Service
@Slf4j
public class PreSaisieService {

    /** Temps laisse a chaque bloc ; au-dela, il est rendu INDISPONIBLE et les autres suivent leur cours. */
    private static final Duration DELAI_BLOC = Duration.ofSeconds(8);
    /** Les credits d'un membre ne changent pas entre le blur du champ et la soumission : une lecture suffit. */
    private static final Duration CACHE_CREDITS = Duration.ofMinutes(10);

    private final MembreSafService membreSaf;
    private final EbankingPortefeuilleClient portefeuille;
    private final PreSaisieRepository repository;
    private final DemandeIndRepository demandes;
    private final ObjectMapper mapper;
    private final ExecutorService executeur;
    private final Map<String, Entree> cacheCredits = new ConcurrentHashMap<>();

    public PreSaisieService(MembreSafService membreSaf, EbankingPortefeuilleClient portefeuille,
                            PreSaisieRepository repository, DemandeIndRepository demandes, ObjectMapper mapper) {
        this.membreSaf = membreSaf;
        this.portefeuille = portefeuille;
        this.repository = repository;
        this.demandes = demandes;
        this.mapper = mapper;
        this.executeur = Executors.newFixedThreadPool(6, r -> {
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

    public Dossier assembler(String numeroBrut) {
        String numero = MembreSafService.normaliser(numeroBrut);
        CompletableFuture<VerificationMembreDto> fMembre = lancer(() -> membreSaf.verifier(numero));
        CompletableFuture<Bloc<SyntheseCreditsMembreDto>> fCredits = lancer(() -> credits(numero));
        CompletableFuture<Bloc<Reference>> fReference = lancer(() -> reference(numero));
        CompletableFuture<Bloc<Doublon>> fDoublon = lancer(() -> doublon(numero));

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

        return Dossier.builder()
                .numeroMembre(numero)
                .membre(membre)
                .credits(credits)
                .profil(profilDepuis(credits))
                .reference(reference)
                .doublon(doublon)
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
     * du meme membre est ignoree (et dite), jamais enregistree.
     */
    public void tracer(Long demandeId, DemandeIndividuel demande) {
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
        boolean rienATracer = origine == null && demande.getOriginePrefill() == null
                && demande.getCreditSafEnCours() == null && demande.getScoreConfianceSaisie() == null
                && demande.getIdentiteDeverrouilleeMotif() == null && demande.getStatutCreditSource() == null;
        if (rienATracer) {
            return;
        }
        try {
            repository.tracer(demandeId, origine,
                    json(demande.getOriginePrefill()), json(demande.getCreditSafEnCours()),
                    json(demande.getScoreConfianceSaisie()),
                    blancANull(demande.getIdentiteDeverrouilleeMotif()), demande.getStatutCreditSource());
        } catch (Exception e) {
            // La demande est creee ; la trace manquante se voit dans le dossier, elle ne doit pas la faire echouer.
            log.error("[PRE-SAISIE] trace non enregistree sur la demande {} : {}", demandeId, e.getMessage());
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
