package io.digiservices.ecreditservice.ia;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.anthropic.models.beta.messages.StructuredMessage;
import com.anthropic.models.beta.messages.StructuredMessageCreateParams;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.dto.AnalyseFinanciereDto;
import io.digiservices.ecreditservice.dto.AnalyseSyntheseDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.service.AnalyseFinanciereService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Synthese IA du dossier de credit individuel (V241, chantier IA lot 1).
 *
 * <p>L'IA prepare, l'humain decide : la synthese releve les points forts, les vigilances, les
 * incoherences et les questions a poser ; elle ne propose jamais d'accorder ni de refuser.
 * Elle est generee en arriere-plan des que l'agent soumet son analyse (20 a 50 s), puis
 * relue par le DA sur la page « Resume de l'analyse ».
 *
 * <p>Confidentialite : le message envoye au modele ne contient aucune identite (voir
 * {@link DossierPourIa} et {@link IaSyntheseDossierRepository#profil}). Le contenu du dossier
 * n'est jamais ecrit dans les journaux.
 *
 * <p>Eteint par defaut : sans {@code ecredit.ia.synthese.actif=true} ET une cle, rien ne part.
 */
@Service
@Slf4j
public class IaSyntheseDossierService {

    static final String VERSION_PROMPT = "v2";
    private static final Set<String> ROLES_REGENERATION = Set.of("DA", "RA", "DR", "DE", "DG", "SUPER_ADMIN");

    private final IaSyntheseDossierRepository repository;
    private final AnalyseFinanciereService analyses;
    private final UserClient userClient;
    private final ObjectMapper mapper;

    private final boolean actif;
    private final String cleApi;
    private final String modele;
    private final String effort;
    private final BigDecimal tarifEntree;
    private final BigDecimal tarifSortie;
    private final String promptSysteme;

    private final ExecutorService executeur = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "ia-synthese-dossier");
        t.setDaemon(true);
        return t;
    });
    private volatile AnthropicClient client;

    /**
     * Roles a qui la synthese est cachee pour le moment (decision du 17/12/2026 : les directeurs
     * d'agence ne la voient pas encore). La synthese continue d'etre preparee a chaque soumission,
     * pour que les autres profils la relisent. Se regle par ECREDIT_IA_SYNTHESE_ROLES_MASQUES
     * (liste separee par des virgules, vide = personne) sans relivrer de code.
     */
    @Value("${ecredit.ia.synthese.roles-masques:DA,RA}")
    private String rolesMasques = "DA,RA";

    private boolean masqueePour(String uuid) {
        if (rolesMasques == null || rolesMasques.isBlank()) {
            return false;
        }
        User user;
        try {
            user = userClient.getUserByUuid(uuid);
        } catch (Exception e) {
            // Role illisible : on cache plutot que de montrer a quelqu'un qui ne devrait pas voir.
            return true;
        }
        if (user == null || user.getRole() == null) {
            return true;
        }
        for (String role : rolesMasques.split(",")) {
            if (role.trim().equalsIgnoreCase(user.getRole())) {
                return true;
            }
        }
        return false;
    }

    public IaSyntheseDossierService(IaSyntheseDossierRepository repository,
                                    AnalyseFinanciereService analyses,
                                    UserClient userClient,
                                    ObjectMapper mapper,
                                    @Value("${ecredit.ia.synthese.actif:false}") boolean actif,
                                    @Value("${ecredit.ia.anthropic.api-key:}") String cleApi,
                                    @Value("${ecredit.ia.synthese.modele:claude-opus-5-5}") String modele,
                                    @Value("${ecredit.ia.synthese.effort:low}") String effort,
                                    @Value("${ecredit.ia.synthese.tarif-entree-usd:4}") BigDecimal tarifEntree,
                                    @Value("${ecredit.ia.synthese.tarif-sortie-usd:20}") BigDecimal tarifSortie) {
        this.repository = repository;
        this.analyses = analyses;
        this.userClient = userClient;
        this.mapper = mapper;
        this.cleApi = cleApi == null ? "" : cleApi.strip();
        this.actif = actif && !this.cleApi.isEmpty();
        this.modele = modele;
        this.effort = effort;
        this.tarifEntree = tarifEntree;
        this.tarifSortie = tarifSortie;
        try {
            this.promptSysteme = new ClassPathResource("ia/synthese-dossier-" + VERSION_PROMPT + ".txt")
                    .getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Prompt de la synthese IA introuvable", e);
        }
        if (actif && this.cleApi.isEmpty()) {
            log.warn("[IA SYNTHESE] activee dans la configuration mais sans cle API : la synthese reste eteinte");
        }
        log.info("[IA SYNTHESE] {} (modele {}, effort {}, prompt {})",
                this.actif ? "active" : "eteinte", modele, effort, VERSION_PROMPT);
    }

    public boolean actif() {
        return actif;
    }

    /** Appele apres une soumission d'analyse REUSSIE et validee en base. Ne leve jamais. */
    public void apresSoumission(Long analyseId, String codUsuario) {
        if (!actif || analyseId == null) {
            return;
        }
        try {
            AnalyseFinanciereDto analyse = analyses.getAnalyseById(analyseId);
            if (analyse == null || analyse.getDemandeindividuelId() == null) {
                return;
            }
            Long demandeId = analyse.getDemandeindividuelId();
            if (repository.enCours(demandeId)) {
                return;
            }
            lancer(demandeId, "SOUMISSION", codUsuario == null ? "systeme" : codUsuario);
        } catch (Exception e) {
            // La synthese est un confort : elle ne doit jamais faire echouer la soumission de l'agent.
            log.warn("[IA SYNTHESE] declenchement impossible pour l'analyse {} : {}", analyseId, e.getMessage());
        }
    }

    /** Un decideur (DA, RA, DR, DE, DG) ou la DSIG redemande une synthese, par exemple apres une correction du dossier. */
    public Map<String, Object> regenerer(String uuid, Long demandeId) {
        User user = userClient.getUserByUuid(uuid);
        boolean autorise = user != null && (ROLES_REGENERATION.contains(user.getRole())
                // Le DE est un MANAGER rattache au service DE ; la DSIG un MANAGER rattache au service DSIG.
                || ("MANAGER".equals(user.getRole()) && user.getService() != null
                        && Set.of("DSIG", "DE").contains(user.getService().toUpperCase())));
        if (!autorise || masqueePour(uuid)) {
            throw new ApiException("La synthèse IA n'est pas ouverte à votre profil pour le moment");
        }
        if (!actif) {
            throw new ApiException("La synthèse IA n'est pas activée sur cet environnement");
        }
        if (repository.enCours(demandeId)) {
            throw new ApiException("Une synthèse est déjà en cours pour ce dossier : patientez une minute");
        }
        if (analyses.getSyntheseByDemande(demandeId) == null) {
            throw new ApiException("Ce dossier n'a pas encore d'analyse financière à synthétiser");
        }
        lancer(demandeId, "REGENERATION", user.getUsername());
        return derniere(uuid, demandeId);
    }

    /** L'etat a afficher : la fonction est-elle active, et la derniere synthese du dossier s'il y en a une. */
    public Map<String, Object> derniere(String uuid, Long demandeId) {
        Map<String, Object> r = new LinkedHashMap<>();
        if (masqueePour(uuid)) {
            // Meme reponse que si la fonction etait eteinte : l'ecran n'affiche alors rien.
            r.put("actif", false);
            r.put("synthese", null);
            return r;
        }
        r.put("actif", actif);
        Optional<Map<String, Object>> ligne = repository.derniere(demandeId);
        if (ligne.isEmpty()) {
            r.put("synthese", null);
            return r;
        }
        Map<String, Object> s = new LinkedHashMap<>(ligne.get());
        Object contenu = s.get("contenu");
        if (contenu != null) {
            try {
                s.put("contenu", mapper.readValue(String.valueOf(contenu), new TypeReference<Map<String, Object>>() { }));
            } catch (Exception e) {
                s.put("contenu", null);
            }
        }
        r.put("synthese", s);
        return r;
    }

    private void lancer(Long demandeId, String motif, String par) {
        long id = repository.ouvrir(demandeId, motif, par, VERSION_PROMPT, modele, effort);
        executeur.submit(() -> generer(id, demandeId));
    }

    private void generer(long syntheseId, Long demandeId) {
        long debut = System.currentTimeMillis();
        try {
            AnalyseSyntheseDto analyse = analyses.getSyntheseByDemande(demandeId);
            Optional<Map<String, Object>> profil = repository.profil(demandeId);
            if (analyse == null || profil.isEmpty()) {
                repository.echouer(syntheseId, "Aucune analyse financière à synthétiser pour ce dossier", null, null,
                        System.currentTimeMillis() - debut);
                return;
            }
            Map<String, Object> champs = mapper.convertValue(analyse, new TypeReference<Map<String, Object>>() { });
            String dossier = DossierPourIa.construire(demandeId, champs, profil.get(),
                    repository.garanties(demandeId), repository.cautions(demandeId));

            StructuredMessageCreateParams<SyntheseDossierIa> requete = MessageCreateParams.builder()
                    .model(modele)
                    .maxTokens(16000L)
                    .system(promptSysteme)
                    .outputConfig(SyntheseDossierIa.class, BetaOutputConfig.Effort.of(effort))
                    // Si le modele decline la demande, l'API la rejoue sur un modele de repli.
                    .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                    .fallbacksDefault()
                    .addUserMessage(dossier)
                    .build();

            StructuredMessage<SyntheseDossierIa> reponse = client().beta().messages().create(requete);
            long duree = System.currentTimeMillis() - debut;
            long entree = reponse.usage().inputTokens();
            long sortie = reponse.usage().outputTokens();

            BetaStopReason fin = reponse.stopReason().orElse(null);
            if (BetaStopReason.REFUSAL.equals(fin)) {
                repository.echouer(syntheseId, "Le modèle a décliné la demande", entree, sortie, duree);
                return;
            }
            if (BetaStopReason.MAX_TOKENS.equals(fin)) {
                repository.echouer(syntheseId, "Réponse coupée avant la fin (limite de longueur)", entree, sortie, duree);
                return;
            }
            SyntheseDossierIa synthese = reponse.content().stream()
                    .flatMap(bloc -> bloc.text().stream())
                    .map(texte -> texte.text())
                    .findFirst().orElse(null);
            if (synthese == null) {
                repository.echouer(syntheseId, "Réponse vide du modèle", entree, sortie, duree);
                return;
            }
            BigDecimal cout = tarifEntree.multiply(BigDecimal.valueOf(entree))
                    .add(tarifSortie.multiply(BigDecimal.valueOf(sortie)))
                    .divide(BigDecimal.valueOf(1_000_000), 4, RoundingMode.HALF_UP);
            repository.terminer(syntheseId, mapper.writeValueAsString(synthese), reponse.model().asString(),
                    entree, sortie, cout, duree);
            log.info("[IA SYNTHESE] dossier {} : prete en {} ms, {} jetons en entree, {} en sortie, {} USD",
                    demandeId, duree, entree, sortie, cout);
        } catch (AnthropicServiceException e) {
            log.warn("[IA SYNTHESE] dossier {} : erreur de l'API ({}) {}", demandeId, e.statusCode(), e.getMessage());
            repository.echouer(syntheseId, "Service d'IA indisponible (code " + e.statusCode() + ")", null, null,
                    System.currentTimeMillis() - debut);
        } catch (Exception e) {
            log.warn("[IA SYNTHESE] dossier {} : echec {}", demandeId, e.toString());
            repository.echouer(syntheseId, "Génération impossible : " + e.getClass().getSimpleName(), null, null,
                    System.currentTimeMillis() - debut);
        }
    }

    private AnthropicClient client() {
        AnthropicClient c = client;
        if (c == null) {
            synchronized (this) {
                c = client;
                if (c == null) {
                    c = AnthropicOkHttpClient.builder()
                            .apiKey(cleApi)
                            .timeout(Duration.ofMinutes(3))
                            .maxRetries(2)
                            .build();
                    client = c;
                }
            }
        }
        return c;
    }

    @PreDestroy
    void arreter() {
        executeur.shutdownNow();
    }
}
